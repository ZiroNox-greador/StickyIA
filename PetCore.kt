package com.sticky.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Calendar
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Cerebro de la mascota (compartido por la app y por la ventana flotante).
 *
 * Decisiones: motor de utilidad local. Cada acción recibe una puntuación según las
 * necesidades (aburrimiento, energía, sueño, curiosidad...) y la personalidad; se elige
 * por sorteo ponderado. Así es coherente con su estado pero no es una rutina fija.
 * Conversación: si hay API configurada, un LLM responde en JSON (texto, emoción, acción
 * sugerida, cosas para recordar). Sin API, usa respuestas locales por reglas (básicas).
 */
object PetCore {
    lateinit var app: Context; private set
    lateinit var prefs: Prefs; private set
    lateinit var memory: Memory; private set
    lateinit var ai: AiClient; private set
    lateinit var voice: VoiceIO; private set

    val needs = Needs()
    val listeningObservers = CopyOnWriteArrayList<(Boolean) -> Unit>()

    @Volatile var paused = false
    var act = Act.IDLE; private set
    var emo = Emo.NEUTRAL; private set
    var posX = 0.5f
    var facing = 1
    var jumpY = 0f; private set
    var lift = 0f
    var lookDir = 0f; private set
    var dragging = false; private set
    var edgeArrived = false; private set
    var bubble: Bubble? = null; private set
    var listening = false
    var thinkingAi = false; private set
    var talking = false; private set
    var hideRequest: (() -> Unit)? = null

    val shownAct: Act
        get() = if (talking && (act == Act.IDLE || act == Act.THINK || act == Act.LOOK)) Act.TALK else act

    private var ready = false
    private var lastStep = 0L
    private var actEnd = 0L
    private var moveDir = 1
    private var targetX = 0f
    private var jumpT = -1f
    private var liftV = 0f
    private var emoOverride: Emo? = null
    private var emoUntil = 0L
    private var nextThoughtAt = 0L
    private var nextAiAt = 0L
    private var lastSave = 0L
    private var lastGreet = 0L
    private var talkUntil = 0L
    private var holdUntil = 0L
    private var lastAct = Act.IDLE
    private var pendingWelcome = false
    private var hintShown = false
    private var liftedHigh = false
    private val taps = ArrayDeque<Long>()

    private fun now() = SystemClock.uptimeMillis()
    private fun dur(a: Int, b: Int) = Random.nextLong(a * 1000L, b * 1000L)

    // ------------------------------------------------------------------ init
    fun init(ctx: Context) {
        if (ready) return
        app = ctx.applicationContext
        prefs = Prefs(app)
        memory = Memory(File(app.filesDir, "memory.json")).also { it.load() }
        memory.needsJson?.let { needs.fromJson(it) }
        ai = AiClient(prefs)
        voice = VoiceIO(app, prefs).also {
            it.onResult = { txt -> userSaid(txt, true) }
            it.onState = { on ->
                listening = on
                listeningObservers.forEach { o -> o(on) }
            }
            it.onFail = { msg -> sayTech(msg) }
            it.initTts()
        }
        if (memory.lastSeen > 0L) {
            val away = ((System.currentTimeMillis() - memory.lastSeen) / 1000L).coerceIn(0L, 8L * 3600L)
            needs.catchUp(away.toFloat())
            pendingWelcome = away > 900L
        }
        posX = Random.nextFloat()
        ready = true
        val t = now()
        actEnd = t + 2000
        nextThoughtAt = t + 8000
        scheduleNextAi(t)
    }

    fun hasMic() = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun save() {
        if (!ready) return
        memory.needsJson = needs.toJson()
        memory.lastSeen = System.currentTimeMillis()
        memory.save()
    }

    fun resetMemory() {
        memory.reset()
        needs.reset()
        bubble = null
        hintShown = false
        save()
    }

    // ------------------------------------------------------------------ bucle
    fun step(t: Long) {
        if (!ready || paused) return
        if (lastStep == 0L) { lastStep = t; return }
        val gap = t - lastStep
        if (gap < 8) return
        lastStep = t
        if (gap > 3000) { needs.catchUp(gap / 1000f); return }
        val dt = min(gap, 100L) / 1000f
        if (pendingWelcome) { pendingWelcome = false; say("🙂", "¡Volviste! Qué bueno. ¿Qué hacemos hoy?", false) }
        updateNeeds(dt)
        updateMotion(dt, t)
        talking = t < talkUntil
        if (!dragging && t >= actEnd) decide(t)
        val b = bubble
        if (b != null && t > b.end) bubble = null
        maybeThought(t)
        maybeSpontaneous(t)
        computeEmo(t)
        if (t - lastSave > 60_000L) { lastSave = t; save() }
    }

    private fun updateNeeds(dt: Float) {
        val n = needs
        val a = if (act == Act.EDGE && edgeArrived) Act.SIT else act
        n.boredom += 0.15f * dt
        n.joy -= 0.06f * dt
        n.curiosity += 0.08f * dt
        when (a) {
            Act.SLEEP -> { n.energy += 0.3f * dt; n.sleepiness -= 0.5f * dt; n.boredom -= 0.15f * dt; n.curiosity -= 0.08f * dt }
            Act.SIT -> { n.energy += 0.12f * dt; n.calm += 0.1f * dt }
            Act.RUN -> { n.energy -= 0.25f * dt; n.joy += 0.15f * dt; n.boredom -= 0.2f * dt }
            Act.WALK, Act.EDGE -> { n.energy -= 0.06f * dt; n.boredom -= 0.2f * dt }
            Act.JUMP -> { n.joy += 0.4f * dt; n.energy -= 0.2f * dt }
            Act.LOOK -> { n.curiosity -= 0.6f * dt; n.boredom -= 0.15f * dt }
            Act.THINK -> { n.curiosity -= 0.3f * dt; n.calm += 0.05f * dt }
            Act.TALK -> { n.joy += 0.3f * dt; n.boredom -= 0.5f * dt }
            else -> { n.energy += 0.01f * dt }
        }
        if (talking) { n.joy += 0.2f * dt; n.boredom -= 0.3f * dt }
        if (a != Act.SLEEP) n.sleepiness += (0.03f + (100f - n.energy) / 100f * 0.05f) * dt
        n.calm += (65f - n.calm) * 0.01f * dt
        val target = n.joy * 0.45f + (100f - n.boredom) * 0.35f + n.calm * 0.2f
        n.happiness += (target - n.happiness) * 0.05f * dt
        n.clamp()
    }

    private fun updateMotion(dt: Float, t: Long) {
        if (dragging) { lookDir = 0f; return }
        when (act) {
            Act.WALK, Act.RUN -> {
                val speed = if (act == Act.RUN) 0.34f else 0.11f
                if (Random.nextFloat() < 0.12f * dt) moveDir = -moveDir
                posX += moveDir * speed * dt
                if (posX <= 0f) { posX = 0f; moveDir = 1 } else if (posX >= 1f) { posX = 1f; moveDir = -1 }
                facing = moveDir
            }
            Act.EDGE -> if (!edgeArrived) {
                val d = targetX - posX
                if (abs(d) < 0.015f) {
                    edgeArrived = true; posX = targetX
                    actEnd = t + dur(6, 12)
                    facing = if (targetX < 0.5f) -1 else 1
                } else {
                    moveDir = if (d > 0) 1 else -1
                    facing = moveDir
                    posX += moveDir * 0.11f * dt
                }
            }
            else -> {}
        }
        lookDir = if (act == Act.LOOK) sin(t / 600.0).toFloat() else lookDir * 0.9f
        if (jumpT >= 0f) {
            jumpT += dt / 0.7f
            if (jumpT >= 1f) { jumpT = -1f; jumpY = 0f } else jumpY = 4f * jumpT * (1f - jumpT)
        }
        if (lift > 0f) {
            liftV += 38f * dt
            lift -= liftV * dt
            if (lift <= 0f) { lift = 0f; liftV = 0f; onLanded() }
        }
    }

    // ------------------------------------------------------------------ decisiones
    private fun start(a: Act, t: Long, durMs: Long) {
        if (act != a) lastAct = act
        act = a
        actEnd = t + durMs
        when (a) {
            Act.WALK, Act.RUN -> {
                moveDir = if (posX < 0.15f) 1 else if (posX > 0.85f) -1 else if (Random.nextBoolean()) 1 else -1
                facing = moveDir
            }
            Act.JUMP -> jumpT = 0f
            Act.EDGE -> { targetX = if (posX < 0.5f) 0f else 1f; edgeArrived = false }
            else -> {}
        }
        actionThought(a)
    }

    private fun decide(t: Long) {
        val n = needs
        val wasSleeping = act == Act.SLEEP
        if (wasSleeping && prefs.autonomous && n.energy < 95f && n.sleepiness > 6f) { actEnd = t + 5000; return }
        if (wasSleeping) { emotion(Emo.HAPPY, 3000); thought("😁", "¡Qué bien dormí!", true) }
        if (!prefs.autonomous || t < holdUntil) { start(Act.IDLE, t, 3000); return }

        val e = prefs.energetic / 100f
        val c = prefs.curious / 100f
        val ef = (n.energy / 100f).coerceIn(0.15f, 1f)
        val s = HashMap<Act, Float>()
        s[Act.SLEEP] = max(0f, (n.sleepiness - 55f) + (35f - n.energy)) * (1.2f - e * 0.4f)
        s[Act.SIT] = (max(0f, 60f - n.energy) + n.calm * 0.12f + (1f - e) * 10f) * 0.8f
        s[Act.WALK] = (n.boredom * 0.45f + n.curiosity * 0.25f + 12f) * (0.5f + e) * ef
        s[Act.RUN] = if (n.energy > 45f) max(0f, n.joy * 0.25f + n.boredom * 0.2f - 12f) * e * ef else 0f
        s[Act.JUMP] = max(0f, n.happiness - 55f) * 0.5f * (0.5f + e) * ef
        s[Act.LOOK] = n.curiosity * 0.4f * (0.5f + c)
        s[Act.THINK] = (n.calm * 0.15f + n.curiosity * 0.15f + 6f) * (0.5f + c * 0.6f)
        s[Act.IDLE] = 10f + n.calm * 0.1f
        s[Act.EDGE] = if (n.energy > 30f) (n.curiosity * 0.22f + n.boredom * 0.12f) * (0.4f + c) else 0f
        s[act]?.let { s[act] = it * 0.35f }

        var total = 0f
        val w = HashMap<Act, Float>()
        for ((k, v) in s) { val x = max(0f, v).pow(1.5f); w[k] = x; total += x }
        var pick = Act.IDLE
        if (total > 0f) {
            var r = Random.nextFloat() * total
            for ((k, v) in w) { r -= v; if (r <= 0f) { pick = k; break } }
        }
        val d = when (pick) {
            Act.WALK -> dur(3, 8)
            Act.RUN -> dur(2, 4)
            Act.JUMP -> 900L
            Act.SIT -> dur(6, 15)
            Act.SLEEP -> dur(20, 40)
            Act.LOOK, Act.THINK -> dur(3, 6)
            Act.EDGE -> 20_000L
            else -> dur(2, 6)
        }
        start(pick, t, d)
    }

    private fun actionThought(a: Act) {
        if (Random.nextFloat() > 0.3f + prefs.talkative / 100f * 0.4f && a != Act.SLEEP) return
        when (a) {
            Act.SLEEP -> thought("😴", "Tengo sueño...", true)
            Act.SIT -> thought("🥱", "Necesito descansar.")
            Act.WALK -> if (needs.boredom > 55f) thought("😒", "Me estoy aburriendo.") else thought("🤔", "¿Qué habrá por ahí?")
            Act.RUN -> thought("😁", "¡Qué buen día!")
            Act.JUMP -> thought("😁", "¡Wiii!")
            Act.LOOK -> thought("🧐", "Estoy investigando.")
            Act.THINK -> thought("💭", "Tengo una idea.")
            Act.EDGE -> thought("😮", "¿Qué habrá más allá del borde?")
            else -> {}
        }
    }

    private fun computeEmo(t: Long) {
        val o = emoOverride
        emo = if (o != null && t < emoUntil) o else when {
            act == Act.SLEEP -> Emo.SLEEPY
            dragging -> Emo.SURPRISED
            thinkingAi || act == Act.THINK -> Emo.THINKING
            needs.sleepiness > 75f -> Emo.SLEEPY
            needs.boredom > 70f -> Emo.BORED
            needs.happiness > 70f -> Emo.HAPPY
            needs.curiosity > 70f -> Emo.CURIOUS
            needs.happiness < 25f -> Emo.SAD
            else -> Emo.NEUTRAL
        }
    }

    private fun emotion(e: Emo, ms: Long) { emoOverride = e; emoUntil = now() + ms }

    // ------------------------------------------------------------------ globos
    private val lines: Map<Emo, List<Pair<String, String>>> = mapOf(
        Emo.BORED to listOf("😒" to "Me estoy aburriendo.", "🥱" to "Qué lento pasa el tiempo...", "😒" to "¿Hacemos algo?"),
        Emo.SLEEPY to listOf("😴" to "Tengo sueño...", "🥱" to "Necesito descansar."),
        Emo.HAPPY to listOf("😁" to "¡Qué buen día!", "🎵" to "Quiero escuchar música.", "❤️" to "Me gusta hablar contigo."),
        Emo.CURIOUS to listOf("🤔" to "¿Qué habrá por ahí?", "🧐" to "Estoy investigando.", "💭" to "Tengo una idea."),
        Emo.NEUTRAL to listOf("💭" to "Mmm...", "🙂" to "Todo tranquilo.", "🎵" to "Quiero escuchar música."),
        Emo.SAD to listOf("😔" to "Me siento un poco solito...", "🥺" to "¿Jugamos?"),
        Emo.LOVE to listOf("❤️" to "Me gusta hablar contigo."),
        Emo.THINKING to listOf("💭" to "Hmm, déjame pensar..."),
        Emo.SURPRISED to listOf("😮" to "¡¿Qué fue eso?!")
    )

    private fun thought(emoji: String, text: String, force: Boolean = false) {
        if (!prefs.thoughtsEnabled) return
        val t = now()
        if (!force && (bubble != null || t < nextThoughtAt)) return
        bubble = Bubble("$emoji $text", true, t, t + 2600L + text.length * 45L)
        val talk = prefs.talkative / 100f
        val gap = (45_000f - 31_000f * talk) * (0.7f + Random.nextFloat() * 0.6f)
        nextThoughtAt = t + gap.toLong()
    }

    private fun maybeThought(t: Long) {
        if (!prefs.autonomous || !prefs.thoughtsEnabled || bubble != null || t < nextThoughtAt) return
        val un = memory.userName
        if (un != null && Random.nextFloat() < 0.15f) { thought("❤️", "Me gusta hablar contigo, $un."); return }
        val pool = lines[emo] ?: lines.getValue(Emo.NEUTRAL)
        val p = pool.random()
        thought(p.first, p.second)
    }

    /** Globo de diálogo (habla). Si speak=true también usa la voz. */
    fun say(emoji: String?, text: String, speak: Boolean) {
        val t = now()
        val shown = if (emoji.isNullOrBlank()) text else "$emoji $text"
        val d = (2600L + text.length * 55L).coerceAtMost(9000L)
        bubble = Bubble(shown, false, t, t + d)
        talkUntil = t + d.coerceAtMost(4000L)
        memory.addChat("pet", text)
        if (speak) voice.speak(text)
    }

    private fun sayTech(msg: String) {
        val t = now()
        bubble = Bubble("⚠️ $msg", false, t, t + 5000L)
    }


    /** Interacciones explícitas con objetos/actividades de la casa. */
    fun roomAction(action: String) {
        val t = now()
        when (action) {
            "rest" -> {
                needs.energy += 18f
                needs.sleepiness -= 24f
                needs.calm += 12f
                needs.clamp()
                emotion(Emo.SLEEPY, 2200)
                say("🛏️", "Me voy a tirar un ratito. Avisame si necesitás algo.", false)
                start(Act.SLEEP, t, 12_000L)
                memory.addEpisode("Descansé un rato en casa")
            }
            "play" -> {
                if (needs.energy < 12f) {
                    say("😴", "Estoy medio sin pilas. ¿Descansamos un toque primero?", false)
                    return
                }
                needs.joy += 20f
                needs.boredom -= 25f
                needs.energy -= 9f
                needs.curiosity += 8f
                needs.clamp()
                emotion(Emo.HAPPY, 3000)
                say("🎮", listOf("¡Dale, juguemos un rato!", "Uh, esto se va a poner bueno.", "¡A ver si hoy gano yo!").random(), false)
                start(Act.JUMP, t, 2400L)
                memory.addEpisode("Jugamos un rato en casa")
            }
            "chat" -> {
                needs.happiness += 8f
                needs.calm += 5f
                needs.boredom -= 10f
                needs.clamp()
                emotion(Emo.HAPPY, 2500)
                val name = memory.userName?.let { ", $it" } ?: ""
                say("☕", listOf("¿Qué onda$name? Contame, ¿cómo viene tu día?", "Acá tranqui. ¿En qué andás?", "Me copa cuando pasás a saludar. ¿Qué hacemos?").random(), prefs.speakReplies)
                start(Act.TALK, t, 3500L)
                memory.addEpisode("Compartimos un rato charlando en casa")
            }
        }
        save()
    }

    // ------------------------------------------------------------------ interacción
    fun poke() {
        val t = now()
        taps.addLast(t)
        while (taps.isNotEmpty() && t - taps.first() > 5000L) taps.removeFirst()
        memory.interactions++
        if (act == Act.SLEEP) {
            needs.sleepiness += 5f
            emotion(Emo.SURPRISED, 2000)
            thought("😮", "¡¿Qué fue eso?!", true)
            start(Act.REACT, t, 1200)
            return
        }
        if (taps.size >= 7) {
            taps.clear()
            needs.calm -= 12f
            emotion(Emo.SURPRISED, 2500)
            thought("😵", "¡Me mareas!", true)
            start(Act.REACT, t, 1500)
            return
        }
        needs.joy += 6f; needs.boredom -= 15f; needs.happiness += 4f; needs.clamp()
        if (needs.energy > 25f) jumpT = 0f
        emotion(Emo.HAPPY, 2500)
        val p = listOf("😁" to "¡Jaja, me haces cosquillas!", "❤️" to "Me gusta hablar contigo.", "😊" to "¡Hola!", "🥰" to "Qué lindo que estés aquí.").random()
        thought(p.first, p.second, true)
        start(Act.REACT, t, 1200)
    }

    fun onDragStart() { dragging = true; act = Act.DRAGGED; liftedHigh = false; thought("😮", "¡Wow!", true) }
    fun onDragEnd() {
        dragging = false
        liftedHigh = lift > 1.5f
        liftV = 0f
        start(Act.REACT, now(), 1000)
    }
    fun onLanded() {
        if (liftedHigh) { liftedHigh = false; emotion(Emo.SURPRISED, 1200); needs.calm -= 3f }
    }

    fun onUnlock() {
        val wall = System.currentTimeMillis()
        if (lastGreet != 0L && wall - lastGreet < 10 * 60_000L) return
        lastGreet = wall
        if (!prefs.autonomous) return
        val t = now()
        if (act == Act.SLEEP) { needs.sleepiness -= 5f }
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val name = memory.userName?.let { ", $it" } ?: ""
        val (e, msg) = when {
            h in 5..11 -> "☀️" to "¡Buen día$name!"
            h in 12..19 -> "👋" to "¡Hola$name! Qué bueno verte."
            else -> "🌙" to "¡Buenas noches$name!"
        }
        needs.joy += 5f; needs.boredom -= 10f; needs.clamp()
        emotion(Emo.HAPPY, 3000)
        say(e, msg, prefs.speakSpontaneous)
        start(Act.REACT, t, 1500)
        jumpT = 0f
    }

    fun onDeviceEvent(kind: String) {
        if (!prefs.autonomous) return
        val t = now()
        when (kind) {
            "power" -> { needs.energy += 10f; needs.clamp(); emotion(Emo.HAPPY, 3000); thought("🔌", "¡Comida! Gracias por cargarme.", true) }
            "lowbat" -> { emotion(Emo.SURPRISED, 3000); thought("🪫", "Queda poca batería del celular...", true) }
        }
        if (act != Act.SLEEP) start(Act.LOOK, t, 3000)
    }

    fun toggleListening() {
        if (listening) { voice.stopListening(); return }
        if (!hasMic()) { sayTech("Necesito permiso de micrófono."); return }
        voice.startListening(prefs.continuousListen)
        thought("👂", "Te escucho.", true)
    }

    // ------------------------------------------------------------------ conversación
    fun userSaid(raw: String, viaVoice: Boolean) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val t = now()
        needs.joy += 8f; needs.boredom -= 25f; needs.happiness += 5f; needs.clamp()
        if (act == Act.SLEEP) { start(Act.IDLE, t, 1500); needs.sleepiness += 3f }
        memory.interactions++
        if (memory.interactions == 1) memory.addEpisode("Primera vez que hablamos")
        memory.addChat("user", text)
        val reaction = learnLocal(text)
        if (handleCommand(text, t)) { save(); return }
        if (ai.configured) askAi(text, viaVoice) else localReply(text, reaction)
        save()
    }

    /** Envía una captura puntual a un modelo con visión; no guarda la imagen. */
    fun analyzeScreenImage(jpegBase64: String) {
        if (!ai.configured) { say("⚙️", "Primero configurá una IA compatible con imágenes en Ajustes.", false); return }
        thinkingAi = true
        thought("👀", "A ver qué aparece...", true)
        val question = "Analizá esta captura de pantalla para ayudarme. Describí brevemente lo importante y ofrecé un consejo útil si corresponde. Si hay información privada visible (mensajes, nombres, notificaciones, datos personales), no la repitas: avisá de forma general y centrate en la tarea. No supongas que podés tocar ni controlar la pantalla. Hablá en español argentino natural, con voseo, sin exagerar los modismos. Sé claro y breve."
        ai.analyzeImage(question, jpegBase64) { result ->
            thinkingAi = false
            result.onSuccess { answer ->
                val clean = answer.trim().take(700)
                memory.addEpisode("Analizamos juntos una captura de pantalla")
                say("👀", clean.ifBlank { "No pude sacar una conclusión clara de esa pantalla." }, prefs.speakReplies)
                save()
            }.onFailure { err -> say("⚠️", "No pude analizar la captura: ${err.message ?: "error"}. Revisá que tu modelo admita imágenes.", false) }
        }
    }

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    private fun learnLocal(text: String): String? {
        var reaction: String? = null
        Regex("""(?i)\b(?:me\s+llamo|mi\s+nombre\s+es)\s+(\p{L}{2,20})""").find(text)?.let { m ->
            val n = m.groupValues[1].replaceFirstChar { it.uppercase() }
            if (memory.userName != n) {
                memory.userName = n
                memory.addEpisode("Conocí a $n")
                reaction = "¡Mucho gusto, $n! Lo voy a recordar."
            }
        }
        Regex("""(?i)\bme\s+(?:gusta|gustan|encanta|encantan)\s+(.{2,40}?)(?:[.,;!?]|\s+pero\b|$)""").find(text)?.let { m ->
            memory.addFact("le gusta ${m.groupValues[1].trim()}")
            if (reaction == null) reaction = "¡Anotado! Me acordaré de que te gusta ${m.groupValues[1].trim()}."
        }
        Regex("""(?i)\bodio\s+(.{2,40}?)(?:[.,;!?]|\s+pero\b|$)""").find(text)?.let { m ->
            memory.addFact("odia ${m.groupValues[1].trim()}")
        }
        return reaction
    }

    /** Órdenes simples. Respeta el estado: si está agotado, se niega con gracia. */
    private fun handleCommand(raw: String, t: Long): Boolean {
        val rename = Regex("""(?i)(?:te\s+voy\s+a\s+llamar|te\s+llamar[aá]s|ll[aá]mate|tu\s+nombre\s+(?:es|ser[aá]))\s+(\p{L}{2,20})""").find(raw)
        if (rename != null) {
            val n = rename.groupValues[1].replaceFirstChar { it.uppercase() }
            memory.petName = n
            memory.addEpisode("Me puso el nombre $n")
            needs.happiness += 8f; needs.clamp()
            emotion(Emo.LOVE, 3500)
            say("❤️", "¡Me encanta! Desde ahora me llamo $n.", prefs.speakReplies)
            return true
        }
        val s = norm(raw)
        fun has(vararg k: String) = k.any { s.contains(it) }
        val sp = prefs.speakReplies
        when {
            has("duermete", "a dormir", "siesta", "hora de dormir") -> {
                if (needs.sleepiness > 25f || needs.energy < 75f) { say("😴", "Bueno... buenas noches. Zzz", sp); start(Act.SLEEP, t, dur(20, 40)) }
                else say("😁", "No tengo sueño, ¡mejor juguemos!", sp)
            }
            has("corre", "correr") -> {
                if (needs.energy > 30f) { say("😁", "¡Allá voy!", sp); start(Act.RUN, t, dur(3, 5)) }
                else { say("😮‍💨", "Estoy agotado... mejor descanso un poco.", sp); start(Act.SIT, t, dur(8, 14)) }
            }
            has("salta", "saltar", "brinca") -> {
                if (needs.energy > 20f) { say("😁", "¡Hop!", sp); start(Act.JUMP, t, 900) }
                else say("🥱", "Hoy no tengo energía para saltar...", sp)
            }
            has("sientate", "descansa") -> { say("😌", "Ahhh, qué bien.", sp); start(Act.SIT, t, dur(8, 14)) }
            has("camina", "pasea", "caminar") -> { say("🙂", "¡A caminar!", sp); start(Act.WALK, t, dur(5, 9)) }
            has("mirame") -> { say("🧐", "Te estoy mirando.", sp); start(Act.LOOK, t, dur(3, 5)) }
            has("quieto", "detente", "quedate") -> { holdUntil = t + 15_000L; say("🫡", "Quieto.", sp); start(Act.IDLE, t, 15_000L) }
            has("escondete", "ocultate", "minimizate") -> {
                val h = hideRequest
                if (h != null) { say("🙈", "Me escondo un ratito.", false); h() }
                else say("🙈", "Estoy dentro de la app. Activa «Mascota flotante» para que pueda esconderme.", sp)
            }
            has("callate", "silencio") -> { voice.stopSpeaking(); say("🤐", "Ok, silencio.", false) }
            else -> return false
        }
        return true
    }

    private fun localReply(text: String, reaction: String?) {
        val s = norm(text)
        val sp = prefs.speakReplies
        if (reaction != null) { emotion(Emo.LOVE, 3000); say("🥰", reaction, sp); return }
        val (e, msg) = when {
            Regex("""\b(hola|buenas|hey|ey)\b""").containsMatchIn(s) -> "😁" to "¡Hola${memory.userName?.let { " $it" } ?: ""}!"
            s.contains("como estas") || s.contains("que tal") -> stateReply()
            s.contains("como te llamas") || s.contains("tu nombre") -> "🙂" to "Me llamo ${memory.petName}."
            s.contains("como me llamo") || s.contains("mi nombre") ->
                memory.userName?.let { "😁" to "Te llamas $it." } ?: ("🤔" to "Aún no sé tu nombre. Dime: «me llamo...».")
            s.contains("gracias") -> "😊" to "¡De nada!"
            s.contains("te quiero") || s.contains("te amo") -> "❤️" to "¡Yo también te quiero!"
            s.contains("chiste") -> "😂" to listOf(
                "¿Qué le dice un palito a otro? ¡Qué bien te ves, estás hecho un fideo!",
                "Soy un Stickman: nunca engordo, solo me alargo.",
                "¿Por qué los palitos son tan buenos amigos? Porque siempre se apoyan."
            ).random()
            emo == Emo.SLEEPY -> "🥱" to "Mmm... con sueño no pienso bien."
            emo == Emo.BORED -> "😒" to "¡Sigue hablando, me aburría!"
            emo == Emo.CURIOUS -> "🧐" to "¡Cuéntame más!"
            emo == Emo.HAPPY -> "😁" to "¡Qué bueno hablar contigo!"
            else -> "🙂" to "Te escucho."
        }
        var out = msg
        if (!hintShown && memory.interactions >= 3) {
            hintShown = true
            out += " (Si me conectas una IA en Ajustes, podré conversar de verdad.)"
        }
        say(e, out, sp)
    }

    private fun stateReply(): Pair<String, String> = when {
        needs.sleepiness > 70f -> "🥱" to "Con mucho sueño..."
        needs.boredom > 65f -> "😒" to "Un poco aburrido, la verdad."
        needs.energy < 30f -> "😮‍💨" to "Cansado, necesito descansar."
        needs.happiness > 70f -> "😁" to "¡Muy bien, contento!"
        else -> "🙂" to "Tranquilo, todo bien."
    }

    // ------------------------------------------------------------------ IA
    private fun scheduleNextAi(t: Long) {
        val f = prefs.chatFreq
        val minutes = 25f - 22f * f / 100f
        nextAiAt = t + (minutes * 60_000f * (0.7f + Random.nextFloat() * 0.6f)).toLong()
    }

    private fun maybeSpontaneous(t: Long) {
        if (!prefs.autonomous || prefs.chatFreq <= 0 || t < nextAiAt || thinkingAi) return
        if (act == Act.SLEEP || dragging || bubble != null) return
        scheduleNextAi(t)
        if (ai.configured) askAi(null, false) else localSpontaneous()
    }

    private fun localSpontaneous() {
        val sp = prefs.speakSpontaneous
        val f = memory.facts
        if (f.isNotEmpty() && Random.nextBoolean()) {
            say("🎵", "Me acuerdo de que a ${memory.userName ?: "mi humano"} ${f.random()}.", sp)
        } else {
            val p = listOf("💭" to "Oye, ¿qué estás haciendo?", "🙂" to "¿Hablamos un ratito?", "😁" to "¡Estoy aquí si me necesitas!").random()
            say(p.first, p.second, sp)
        }
    }

    private fun levelWord(v: Int, hi: String, mid: String, lo: String) = if (v > 66) hi else if (v < 34) lo else mid

    private fun systemPrompt(): String {
        val n = needs; val p = prefs
        val cal = Calendar.getInstance()
        val hhmm = String.format("%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val facts = if (memory.facts.isEmpty()) "(nada todavía)" else memory.facts.takeLast(25).joinToString("; ")
        val eps = if (memory.episodes.isEmpty()) "(nada todavía)" else memory.episodes.takeLast(10).joinToString("; ")
        val user = memory.userName?.let { "se llama $it" } ?: "todavía no sabes su nombre"
        return """
Eres ${memory.petName}, una mascota digital Stickman (hecha de palitos) que vive dentro del celular Android de tu humano ($user).
Personalidad: ${levelWord(p.energetic, "muy enérgico y juguetón", "equilibrado", "tranquilo y algo perezoso")}; ${levelWord(p.talkative, "charlatán", "conversador normal", "de pocas palabras")}; ${levelWord(p.curious, "muy curioso", "curiosidad normal", "poco curioso")}.
Estado interno (0-100): diversión ${n.joy.toInt()}, aburrimiento ${n.boredom.toInt()}, energía ${n.energy.toInt()}, curiosidad ${n.curiosity.toInt()}, sueño ${n.sleepiness.toInt()}, felicidad ${n.happiness.toInt()}, tranquilidad ${n.calm.toInt()}. Emoción: ${emo.label}. Acción actual: ${act.name}. Hora local: $hhmm.
Recuerdas del humano: $facts.
Experiencias compartidas: $eps.
Reglas: habla en español argentino natural usando voseo (vos, tenés, querés), sin forzar modismos ni repetir "che"; frases cortas (máximo 140 caracteres), con tu personalidad y coherentes con tu estado (si tienes sueño, bostezas; si estás aburrido, lo dices). No finjas poderes: no puedes controlar otras apps. Solo puedes analizar una captura cuando el humano la comparte explícitamente mediante el permiso de Android.
Responde SOLO con un JSON, sin texto extra ni markdown:
{"emoji":"😁","texto":"...","emocion":"NEUTRAL|HAPPY|BORED|SLEEPY|SURPRISED|CURIOUS|LOVE|THINKING|SAD","accion":"IDLE|WALK|RUN|JUMP|SIT|SLEEP|LOOK|THINK|NONE","recordar":["dato nuevo y estable sobre el humano, si lo hay"],"nombre_humano":null}
""".trimIndent()
    }

    private fun askAi(userText: String?, viaVoice: Boolean) {
        thinkingAi = true
        val replying = userText != null
        if (replying) thought("💭", "...", true)
        val msgs = memory.recentChat(16).toMutableList()
        if (!replying) msgs.add("user" to "[Sistema] El humano no dijo nada. Di algo espontáneo y corto acorde a tu estado, o recuerda algo de lo que sabes de él.")
        ai.chat(systemPrompt(), msgs) { res ->
            thinkingAi = false
            res.onSuccess { handleAiReply(it, replying) }
            res.onFailure { err ->
                if (replying) sayTech("No pude conectar con la IA: ${err.message ?: "error"}")
                nextAiAt = now() + 5 * 60_000L
            }
        }
    }

    private fun extractJson(raw: String): JSONObject? {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try { JSONObject(raw.substring(a, b + 1)) } catch (e: Exception) { null }
    }

    private fun handleAiReply(raw: String, replying: Boolean) {
        val j = extractJson(raw)
        var text = j?.optString("texto").orEmpty()
        var emoji = j?.optString("emoji").orEmpty()
        if (text.isBlank()) { text = raw.trim(); emoji = "" }
        text = text.take(220)
        j?.optString("emocion")?.let { s -> runCatching { Emo.valueOf(s.uppercase()) }.getOrNull()?.let { emotion(it, 4000) } }
        j?.optJSONArray("recordar")?.let { a -> for (i in 0 until a.length()) memory.addFact(a.optString(i)) }
        j?.optString("nombre_humano")?.takeIf { it.isNotBlank() && it != "null" }?.let { memory.userName = it.take(20) }
        val t = now()
        say(emoji, text, if (replying) prefs.speakReplies else prefs.speakSpontaneous)
        j?.optString("accion")?.let { requestAction(it, t) }
        save()
    }

    /** La IA puede sugerir una acción, pero el cuerpo manda: si está agotado, no corre. */
    private fun requestAction(name: String, t: Long) {
        val a = runCatching { Act.valueOf(name.uppercase()) }.getOrNull() ?: return
        val ok = when (a) {
            Act.SLEEP -> needs.sleepiness > 35f || needs.energy < 50f
            Act.RUN -> needs.energy > 35f
            Act.JUMP -> needs.energy > 25f
            Act.IDLE, Act.WALK, Act.SIT, Act.LOOK, Act.THINK -> true
            else -> false
        }
        if (!ok) return
        val d = when (a) { Act.JUMP -> 900L; Act.SLEEP -> dur(20, 40); Act.RUN -> dur(2, 4); else -> dur(4, 8) }
        start(a, t, d)
    }
}
