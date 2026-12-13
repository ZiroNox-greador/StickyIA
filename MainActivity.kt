package com.sticky.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.media.projection.MediaProjectionManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var stick: StickView
    private lateinit var emoTv: TextView
    private lateinit var needsTv: TextView
    private lateinit var energyBar: ProgressBar
    private lateinit var micBtn: android.widget.Button
    private lateinit var micStatus: TextView
    private lateinit var input: EditText
    private lateinit var floatSw: SwitchCompat
    private lateinit var autoSw: SwitchCompat
    private lateinit var roomInfo: TextView
    private lateinit var roomBackdrop: RoomBackdrop
    private lateinit var roomState: RoomState
    private var syncing = false
    private val ui = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 700) }
    }
    private val listenObs: (Boolean) -> Unit = { runOnUiThread { refreshMic() } }

    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            // Reinicia el servicio flotante para que declare el tipo "micrófono"
            if (OverlayService.running) OverlayService.start(this)
            PetCore.toggleListening()
        } else Toast.makeText(this, "Sin permiso de micrófono no puedo escucharte.", Toast.LENGTH_LONG).show()
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val screenConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val service = Intent(this, ScreenCaptureService::class.java)
                .putExtra(ScreenCaptureService.EXTRA_CODE, result.resultCode)
                .putExtra(ScreenCaptureService.EXTRA_DATA, result.data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            Toast.makeText(this, "Captura iniciada. Cambiá a la app que querés analizar; la captura será en unos segundos.", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(this, "No compartiste la pantalla. No se capturó nada.", Toast.LENGTH_SHORT).show()
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            val error = intent?.getStringExtra(ScreenCaptureService.EXTRA_ERROR)
            val image = intent?.getStringExtra(ScreenCaptureService.EXTRA_IMAGE)
            if (!error.isNullOrBlank()) Toast.makeText(this@MainActivity, error, Toast.LENGTH_LONG).show()
            else if (!image.isNullOrBlank()) PetCore.analyzeScreenImage(image)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PetCore.init(this)
        roomState = RoomState(this)
        buildUi()
        androidx.core.content.ContextCompat.registerReceiver(this, screenReceiver,
            IntentFilter(ScreenCaptureService.ACTION_RESULT), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        if (PetCore.prefs.overlayOn && Settings.canDrawOverlays(this) && !OverlayService.running) OverlayService.start(this)
        if (intent.getBooleanExtra("ask_mic", false)) askMic()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("ask_mic", false)) askMic()
    }

    override fun onResume() {
        super.onResume()
        PetCore.paused = false
        stick.invalidate()
        PetCore.listeningObservers.add(listenObs)
        syncSwitches()
        refresh(); refreshMic()
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        PetCore.listeningObservers.remove(listenObs)
        PetCore.save()
        super.onPause()
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        super.onDestroy()
    }

    private fun buildUi() {
        val pad = dp(14)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            setPadding(pad, pad, pad, pad)
        }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("Sticky AI", 22f, C.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(pill("⚙ Ajustes") { startActivity(Intent(this, SettingsActivity::class.java)) })
        root.addView(top, lp(MATCH, WRAP))

        val status = card()
        emoTv = label("", 18f, C.TEXT, true)
        status.addView(emoTv)
        val eRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        eRow.addView(label("🔋 Energía  ", 13f, C.MUTED))
        energyBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        eRow.addView(energyBar, LinearLayout.LayoutParams(0, WRAP, 1f))
        status.addView(eRow, lp(MATCH, WRAP, top = 4))
        needsTv = label("", 12f, C.MUTED)
        status.addView(needsTv, lp(MATCH, WRAP, top = 4))
        root.addView(status, lp(MATCH, WRAP, top = 10))

        val homeTitle = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label("🏠 Mi casa", 17f, C.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(label("Está en casa cuando no lo llevás", 11f, C.MUTED))
        }
        root.addView(homeTitle, lp(MATCH, WRAP, top = 10))

        stick = StickView(this)
        roomBackdrop = RoomBackdrop(this).apply { roomState = this@MainActivity.roomState }
        stick.background = roomBackdrop
        // Alto fijo para que la habitación conserve su tamaño dentro del ScrollView.
        root.addView(stick, lp(MATCH, dp(250), top = 6))

        roomInfo = label("", 11f, C.MUTED)
        root.addView(roomInfo, lp(MATCH, WRAP, top = 4))

        val roomActions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        roomActions.addView(pill("🛏 Descansar") {
            PetCore.roomAction("rest"); rewardActivity("rest"); refreshRoom()
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        roomActions.addView(pill("🎮 Jugar") {
            val before = PetCore.needs.energy
            PetCore.roomAction("play")
            if (before >= 12f) rewardActivity("play") else refreshRoom()
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(5) })
        roomActions.addView(pill("☕ Charlar") {
            PetCore.roomAction("chat"); rewardActivity("chat"); refreshRoom()
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(5) })
        root.addView(roomActions, lp(MATCH, WRAP, top = 7))

        root.addView(pill("🎁 Regalo diario", C.ACCENT) {
            val earned = roomState.claimDailyGift()
            if (earned > 0) Toast.makeText(this, "¡Tomá! +$earned estrellitas para tu casa.", Toast.LENGTH_LONG).show()
            else Toast.makeText(this, "El regalo de hoy ya está cobrado. Volvé mañana.", Toast.LENGTH_SHORT).show()
            refreshRoom()
        }, lp(MATCH, WRAP, top = 6))

        val roomTools = LinearLayout(this).apply { gravity = Gravity.CENTER }
        roomTools.addView(pill("🪴 Inventario") { showInventory() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        roomTools.addView(pill("🎨 Decorar") { showDecor() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(6) })
        root.addView(roomTools, lp(MATCH, WRAP, top = 6))

        micStatus = label("", 13f, C.DANGER, true)
        root.addView(micStatus, lp(MATCH, WRAP, top = 6))

        autoSw = switchRow("Modo autónomo (decide solo qué hacer)", PetCore.prefs.autonomous) {
            if (!syncing) PetCore.prefs.autonomous = it
        }
        root.addView(autoSw)
        floatSw = switchRow("Mascota flotante sobre otras apps", PetCore.prefs.overlayOn) { on ->
            if (!syncing) if (on) enableOverlay() else disableOverlay()
        }
        root.addView(floatSw)

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "Dile algo a ${PetCore.memory.petName}…"
            setHintTextColor(C.MUTED); setTextColor(C.TEXT); textSize = 15f
            background = rounded(C.CARD, 22)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxLines = 2
            imeOptions = EditorInfo.IME_ACTION_SEND
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(pill("💬 Hablar", C.ACCENT) { sendText() }.apply { setTextColor(C.BG) },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        micBtn = pill("🎤") { onMicTap() }
        bar.addView(micBtn, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        root.addView(bar, lp(MATCH, WRAP, top = 8))
        root.addView(pill("👁 Analizar mi pantalla", C.CARD) { requestScreenAnalysis() }, lp(MATCH, WRAP, top = 7))
        root.addView(label("La captura es puntual: Android te pide permiso y podés cancelar. La imagen se envía al proveedor de IA configurado.", 11f, C.MUTED), lp(MATCH, WRAP, top = 4))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(C.BG)
            addView(root, ScrollView.LayoutParams(MATCH, WRAP))
        }
        setContentView(scroll)
    }

    private fun requestScreenAnalysis() {
        if (!PetCore.ai.configured) {
            AlertDialog.Builder(this).setTitle("Falta configurar la IA")
                .setMessage("Para analizar imágenes necesitás configurar una API y un modelo que admita visión en Ajustes. La captura no se hará hasta que esté listo.")
                .setPositiveButton("Abrir ajustes") { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton("Cancelar", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Compartir pantalla con Sticky")
            .setMessage("Android va a mostrar su propio permiso de captura. Si aceptás, cambiá rápidamente a la aplicación que querés mostrar. Sticky tomará una sola captura unos segundos después y la enviará al proveedor de IA que configuraste. Evitá mostrar contraseñas o información privada.")
            .setPositiveButton("Continuar") { _, _ ->
                val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenConsent.launch(manager.createScreenCaptureIntent())
            }
            .setNegativeButton("Ahora no", null).show()
    }

    private fun sendText() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
        PetCore.userSaid(t, false)
    }

    private fun onMicTap() {
        if (PetCore.listening) { PetCore.toggleListening(); return }
        askMic()
    }

    private fun askMic() {
        if (PetCore.hasMic()) PetCore.toggleListening()
        else AlertDialog.Builder(this)
            .setTitle("Permiso de micrófono")
            .setMessage("Solo escucho cuando tú pulsas el botón 🎤 (verás un indicador rojo mientras escucho). El reconocimiento lo hace el servicio de voz de tu celular.")
            .setPositiveButton("Continuar") { _, _ -> micPerm.launch(Manifest.permission.RECORD_AUDIO) }
            .setNegativeButton("Ahora no", null).show()
    }

    private fun refreshMic() {
        val on = PetCore.listening
        micBtn.background = rounded(if (on) C.DANGER else C.CARD, 22)
        micBtn.text = if (on) "⏹" else "🎤"
        micStatus.text = if (on) "🔴 Escuchando… (toca ⏹ para parar)" else ""
    }

    private fun refresh() {
        val n = PetCore.needs
        emoTv.text = "${PetCore.emo.emoji} ${PetCore.emo.label} · ${PetCore.memory.petName}"
        energyBar.progress = n.energy.toInt()
        needsTv.text = "Diversión ${n.joy.toInt()} · Aburrimiento ${n.boredom.toInt()} · Curiosidad ${n.curiosity.toInt()}\n" +
            "Sueño ${n.sleepiness.toInt()} · Felicidad ${n.happiness.toInt()} · Tranquilidad ${n.calm.toInt()}"
        refreshRoom()
    }

    private fun rewardActivity(action: String) {
        val earned = roomState.completeActivity(action)
        if (earned > 0) Toast.makeText(this, "¡Buena! Ganaste $earned ⭐ por compartir ese rato.", Toast.LENGTH_SHORT).show()
        else Toast.makeText(this, "Esa actividad ya dio su recompensa de hoy.", Toast.LENGTH_SHORT).show()
    }

    private fun refreshRoom() {
        if (!::roomInfo.isInitialized) return
        val n = PetCore.needs
        val routine = when {
            n.sleepiness > 72f || n.energy < 22f -> "Rutina: parece que necesita descansar."
            n.boredom > 70f -> "Rutina: está buscando algo entretenido."
            n.curiosity > 75f -> "Rutina: anda con ganas de explorar."
            else -> "Rutina: está tranqui en su casa."
        }
        roomInfo.text = "${roomState.greeting()} · ${roomState.timeLabel()} · ⭐ ${roomState.stars} estrellitas\n$routine\n${roomState.dailyProgress()}"
        roomBackdrop.invalidateSelf()
    }

    private fun showInventory() {
        val items = arrayOf(
            "🪴 Planta ${if (roomState.plant) "— colocada" else "— guardada"}",
            "🖼 Cuadro ${if (roomState.poster) "— colocado" else "— guardado"}",
            "💡 Lámpara ${if (roomState.lamp) "— colocada" else "— guardada"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Inventario de Sticky · ${roomState.stars} ⭐")
            .setItems(items) { _, which ->
                val ok = when (which) {
                    0 -> roomState.togglePlant()
                    1 -> roomState.togglePoster()
                    else -> roomState.toggleLamp()
                }
                if (!ok) Toast.makeText(this, "Te faltan estrellitas. Podés conseguirlas con el regalo diario y las actividades.", Toast.LENGTH_LONG).show()
                refreshRoom()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showDecor() {
        val choices = RoomState.WALLPAPERS.mapIndexed { i, name ->
            if (i == roomState.wallpaper) "$name — equipado" else if (i == 0) "$name — gratis" else "$name — ${RoomState.WALLPAPER_COST} ⭐"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pintar la habitación · ${roomState.stars} ⭐")
            .setItems(choices) { _, which ->
                if (which == roomState.wallpaper) {
                    Toast.makeText(this, "Ese diseño ya está puesto.", Toast.LENGTH_SHORT).show()
                } else if (!roomState.buyWallpaper(which)) {
                    Toast.makeText(this, "No alcanza todavía. Hacé actividades para ganar estrellitas.", Toast.LENGTH_LONG).show()
                }
                refreshRoom()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun syncSwitches() {
        syncing = true
        autoSw.isChecked = PetCore.prefs.autonomous
        floatSw.isChecked = PetCore.prefs.overlayOn && OverlayService.running
        syncing = false
    }

    private fun enableOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            syncing = true; floatSw.isChecked = false; syncing = false
            AlertDialog.Builder(this)
                .setTitle("Permiso para mostrarme sobre otras apps")
                .setMessage("Android pide que actives «Mostrar sobre otras apps» para Sticky AI. Solo dibujo a la mascota; no puedo ver ni controlar el contenido de otras apps.")
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancelar", null).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        PetCore.prefs.overlayOn = true
        OverlayService.start(this)
        Toast.makeText(this, "Sticky anda ahora sobre tus apps. Toca la mascota para ver controles.", Toast.LENGTH_LONG).show()
    }

    private fun disableOverlay() {
        PetCore.prefs.overlayOn = false
        OverlayService.stop(this)
    }
}
