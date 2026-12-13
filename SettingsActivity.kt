package com.sticky.ai

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {
    private val p get() = PetCore.prefs
    private lateinit var nameEt: EditText
    private lateinit var urlEt: EditText
    private lateinit var modelEt: EditText
    private lateinit var keyEt: EditText
    private lateinit var providerSp: Spinner
    private var providerInit = true

    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(if (ok) "Micrófono permitido" else "Micrófono denegado")
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(if (ok) "Notificaciones permitidas" else "Notificaciones denegadas")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PetCore.init(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        val sv = ScrollView(this).apply { setBackgroundColor(C.BG); addView(col) }
        setContentView(sv)

        col.addView(label("Ajustes", 22f, C.TEXT, true))

        // --- Nombre
        section(col, "Nombre")
        nameEt = field("Nombre de tu mascota", PetCore.memory.petName)
        col.addView(nameEt)

        // --- Personalidad
        section(col, "Personalidad")
        val pc = card(); col.addView(pc, lp(MATCH, WRAP))
        seekRow(pc, "Energético", p.energetic, 100) { p.energetic = it }
        seekRow(pc, "Charlatán", p.talkative, 100) { p.talkative = it }
        seekRow(pc, "Curioso", p.curious, 100) { p.curious = it }

        // --- Comportamiento
        section(col, "Comportamiento")
        val bc = card(); col.addView(bc, lp(MATCH, WRAP))
        bc.addView(switchRow("Modo autónomo", p.autonomous) { p.autonomous = it })
        bc.addView(switchRow("Mostrar pensamientos (globos)", p.thoughtsEnabled) { p.thoughtsEnabled = it })
        seekRow(bc, "Frecuencia de conversaciones (0 = nunca)", p.chatFreq, 100) { p.chatFreq = it }

        // --- Voz
        section(col, "Voz")
        val vc = card(); col.addView(vc, lp(MATCH, WRAP))
        vc.addView(switchRow("Hablar en voz alta al responderme", p.speakReplies) { p.speakReplies = it })
        vc.addView(switchRow("Hablar en voz alta de forma espontánea", p.speakSpontaneous) { p.speakSpontaneous = it })
        vc.addView(switchRow("Escucha continua (muestra indicador rojo)", p.continuousListen) { p.continuousListen = it })
        seekRow(vc, "Tono (50–200 %)", p.pitch, 200) { p.pitch = it.coerceAtLeast(50); PetCore.voice.applySettings() }
        seekRow(vc, "Velocidad (50–200 %)", p.rate, 200) { p.rate = it.coerceAtLeast(50); PetCore.voice.applySettings() }
        vc.addView(pill("🔊 Elegir voz") { pickVoice() }, lp(WRAP, WRAP, top = 8))
        vc.addView(pill("▶ Probar voz") {
            PetCore.voice.speak("Hola, soy ${PetCore.memory.petName}. ¿Qué tal te suena mi voz?")
        }, lp(WRAP, WRAP, top = 6))

        // --- IA
        section(col, "Inteligencia artificial (opcional)")
        val ac = card(); col.addView(ac, lp(MATCH, WRAP))
        ac.addView(label("Sin API key, la mascota vive igual pero responde con reglas simples. Para analizar la pantalla, elegí un modelo que acepte imágenes (visión); ese análisis consume API y puede tener costo.", 12f, C.MUTED))
        providerSp = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Compatible con OpenAI (OpenAI, OpenRouter, Groq…)", "Anthropic (Claude)"))
            setSelection(if (p.provider == "anthropic") 1 else 0)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(a: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (providerInit) { providerInit = false; return }
                    val prov = if (pos == 1) "anthropic" else "openai"
                    val d = Prefs.defaultsFor(prov)
                    urlEt.setText(d.first); modelEt.setText(d.second)
                    p.provider = prov
                }
                override fun onNothingSelected(a: AdapterView<*>?) {}
            }
        }
        ac.addView(providerSp, lp(MATCH, WRAP, top = 6))
        urlEt = field("URL base (https)", p.baseUrl); ac.addView(urlEt, lp(MATCH, WRAP, top = 6))
        modelEt = field("Modelo", p.model); ac.addView(modelEt, lp(MATCH, WRAP, top = 6))
        keyEt = field(if (p.apiKey.isNotBlank()) "API key guardada (escribe para reemplazar)" else "API key", "")
        keyEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ac.addView(keyEt, lp(MATCH, WRAP, top = 6))
        if (!p.secureAvailable) ac.addView(label("⚠ Este celular no permite el almacenamiento cifrado: la clave no se guardará.", 12f, C.DANGER))
        ac.addView(pill("💾 Guardar y probar conexión", C.ACCENT) { saveAi(test = true) }.apply { setTextColor(C.BG) }, lp(WRAP, WRAP, top = 8))
        ac.addView(pill("🗑 Borrar API key") {
            AlertDialog.Builder(this)
                .setTitle("¿Borrar la API key?")
                .setMessage("Sticky dejará de conectarse al proveedor de IA hasta que guardes otra clave. La memoria local no se borra.")
                .setPositiveButton("Borrar") { _, _ ->
                    p.apiKey = ""
                    keyEt.setText("")
                    toast("API key eliminada del almacenamiento de Sticky")
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }, lp(WRAP, WRAP, top = 6))
        ac.addView(label("La API key se guarda cifrada cuando Android lo permite. Los recuerdos y conversaciones se guardan localmente en el almacenamiento privado de la app; podés reiniciarlos desde Memoria.", 11f, C.MUTED), lp(MATCH, WRAP, top = 8))

        // --- Permisos
        section(col, "Permisos")
        val pm = card(); col.addView(pm, lp(MATCH, WRAP))
        pm.addView(pill("🪟 Mostrar sobre otras apps") {
            if (Settings.canDrawOverlays(this)) toast("Ya está concedido")
            else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        pm.addView(pill("🎤 Micrófono") { micPerm.launch(Manifest.permission.RECORD_AUDIO) }, lp(WRAP, WRAP, top = 6))
        pm.addView(pill("🔔 Notificaciones") {
            if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            else toast("En esta versión de Android las notificaciones no requieren permiso adicional")
        }, lp(WRAP, WRAP, top = 6))

        // --- Memoria
        section(col, "Memoria")
        col.addView(pill("🗑 Reiniciar memoria", C.DANGER) {
            AlertDialog.Builder(this)
                .setTitle("¿Reiniciar memoria?")
                .setMessage("Olvidará tu nombre, gustos, conversaciones y su propio nombre. No se puede deshacer.")
                .setPositiveButton("Reiniciar") { _, _ ->
                    PetCore.resetMemory(); nameEt.setText(PetCore.memory.petName); toast("Memoria reiniciada")
                }
                .setNegativeButton("Cancelar", null).show()
        })
    }

    override fun onPause() {
        saveName()
        saveAi(test = false)
        PetCore.save()
        super.onPause()
    }

    private fun saveName() {
        val n = nameEt.text.toString().trim().take(20)
        if (n.isNotEmpty() && n != PetCore.memory.petName) { PetCore.memory.petName = n; PetCore.memory.save() }
    }

    private fun saveAi(test: Boolean) {
        p.provider = if (providerSp.selectedItemPosition == 1) "anthropic" else "openai"
        p.baseUrl = urlEt.text.toString().trim()
        p.model = modelEt.text.toString().trim()
        val k = keyEt.text.toString().trim()
        if (k.isNotEmpty()) { p.apiKey = k; keyEt.setText("") }
        if (!test) return
        if (!PetCore.ai.configured) { toast("Falta la API key, la URL o el modelo"); return }
        toast("Probando conexión…")
        PetCore.ai.chat("Responde solo con la palabra OK.", listOf("user" to "ping")) { r ->
            r.onSuccess { toast("✅ Conectado: ${it.take(40)}") }
            r.onFailure { toast("❌ ${it.message}") }
        }
    }

    private fun pickVoice() {
        val vs = PetCore.voice.voices()
        if (vs.isEmpty()) { toast("No encontré voces instaladas (revisa «Texto a voz» en Ajustes de Android)"); return }
        AlertDialog.Builder(this).setTitle("Elegir voz")
            .setItems(vs.map { "${it.name} (${it.locale})" }.toTypedArray()) { _, i ->
                p.voiceName = vs[i].name
                PetCore.voice.applySettings()
                PetCore.voice.speak("Así sueno ahora.")
            }.show()
    }

    private fun section(col: LinearLayout, title: String) {
        col.addView(label(title, 16f, C.ACCENT, true), lp(MATCH, WRAP, top = 18))
    }

    private fun field(hint: String, value: String): EditText = EditText(this).apply {
        this.hint = hint; setText(value); setHintTextColor(C.MUTED); setTextColor(C.TEXT); textSize = 14f
        background = rounded(C.CARD, 12)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setSingleLine(true)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
