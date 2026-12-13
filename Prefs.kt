package com.sticky.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Ajustes. La API key vive en EncryptedSharedPreferences (clave en Android Keystore). */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("sticky_settings", Context.MODE_PRIVATE)
    private val secure: SharedPreferences? = try {
        val mk = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "sticky_secure", mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) { null }

    val secureAvailable: Boolean get() = secure != null

    private fun getB(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun setB(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()
    private fun getI(k: String, d: Int) = p.getInt(k, d)
    private fun setI(k: String, v: Int) = p.edit().putInt(k, v).apply()
    private fun getS(k: String, d: String) = p.getString(k, d) ?: d
    private fun setS(k: String, v: String) = p.edit().putString(k, v).apply()

    var autonomous: Boolean get() = getB("autonomous", true); set(v) = setB("autonomous", v)
    var thoughtsEnabled: Boolean get() = getB("thoughts", true); set(v) = setB("thoughts", v)
    var speakReplies: Boolean get() = getB("speakReplies", true); set(v) = setB("speakReplies", v)
    var speakSpontaneous: Boolean get() = getB("speakSpont", false); set(v) = setB("speakSpont", v)
    var continuousListen: Boolean get() = getB("contListen", false); set(v) = setB("contListen", v)
    var overlayOn: Boolean get() = getB("overlayOn", false); set(v) = setB("overlayOn", v)

    // Personalidad (0..100)
    var energetic: Int get() = getI("p_energetic", 50); set(v) = setI("p_energetic", v)
    var talkative: Int get() = getI("p_talkative", 50); set(v) = setI("p_talkative", v)
    var curious: Int get() = getI("p_curious", 50); set(v) = setI("p_curious", v)
    /** 0 = nunca inicia conversaciones, 100 = muy seguido. */
    var chatFreq: Int get() = getI("chatFreq", 40); set(v) = setI("chatFreq", v)

    // Voz (porcentajes)
    var voiceName: String get() = getS("voiceName", ""); set(v) = setS("voiceName", v)
    var pitch: Int get() = getI("pitch", 100); set(v) = setI("pitch", v)
    var rate: Int get() = getI("rate", 100); set(v) = setI("rate", v)

    // IA
    var provider: String get() = getS("provider", "openai"); set(v) = setS("provider", v)
    var baseUrl: String get() = getS("baseUrl", defaultsFor("openai").first); set(v) = setS("baseUrl", v)
    var model: String get() = getS("model", defaultsFor("openai").second); set(v) = setS("model", v)
    var apiKey: String
        get() = secure?.getString("apiKey", "") ?: ""
        set(v) { secure?.edit()?.putString("apiKey", v)?.apply() }

    companion object {
        fun defaultsFor(provider: String): Pair<String, String> =
            if (provider == "anthropic") "https://api.anthropic.com" to "claude-haiku-4-5-20251001"
            else "https://api.openai.com/v1" to "gpt-4o-mini"
    }
}
