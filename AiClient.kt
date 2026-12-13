package com.sticky.ai

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Cliente de IA configurable. Soporta:
 *  - "openai": cualquier API compatible con /chat/completions (OpenAI, OpenRouter, Groq, etc.)
 *  - "anthropic": API de mensajes de Anthropic (Claude)
 * La clave nunca está en el código: se lee de Prefs (almacenamiento cifrado).
 */
class AiClient(private val prefs: Prefs) {
    private val ex = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    val configured: Boolean
        get() = prefs.apiKey.isNotBlank() && prefs.model.isNotBlank() && prefs.baseUrl.isNotBlank()

    /** msgs: pares ("user"|"pet", texto). El callback vuelve en el hilo principal. */
    fun chat(system: String, msgs: List<Pair<String, String>>, cb: (Result<String>) -> Unit) {
        val m = normalize(msgs)
        val provider = prefs.provider
        val base = prefs.baseUrl.trim().trimEnd('/')
        val model = prefs.model.trim()
        val key = prefs.apiKey
        ex.execute {
            val r = runCatching {
                if (!base.startsWith("https://")) throw IOException("La URL debe empezar con https://")
                if (provider == "anthropic") callAnthropic(base, model, key, system, m)
                else callOpenAi(base, model, key, system, m)
            }
            main.post { cb(r) }
        }
    }


    /** Analiza una captura puntual de pantalla. La imagen se envía solo después del permiso de Android. */
    fun analyzeImage(question: String, jpegBase64: String, cb: (Result<String>) -> Unit) {
        val provider = prefs.provider
        val base = prefs.baseUrl.trim().trimEnd('/')
        val model = prefs.model.trim()
        val key = prefs.apiKey
        ex.execute {
            val r = runCatching {
                if (!base.startsWith("https://")) throw IOException("La URL debe empezar con https://")
                if (provider == "anthropic") callAnthropicImage(base, model, key, question, jpegBase64)
                else callOpenAiImage(base, model, key, question, jpegBase64)
            }
            main.post { cb(r) }
        }
    }

    private fun callOpenAiImage(base: String, model: String, key: String, question: String, image: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", question))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image")))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject().put("model", model).put("messages", messages)
            .put("temperature", 0.5).put("max_tokens", 450)
        val res = post("$base/chat/completions", mapOf("Authorization" to "Bearer $key"), body.toString())
        return JSONObject(res).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
    }

    private fun callAnthropicImage(base: String, model: String, key: String, question: String, image: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", image)))
            .put(JSONObject().put("type", "text").put("text", question))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject().put("model", model).put("max_tokens", 450)
            .put("system", "Eres Sticky, un compañero argentino amable y directo. Habla con voseo natural, sin exagerar los modismos. No inventes detalles que no se vean.")
            .put("messages", messages)
        val res = post("$base/v1/messages", mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString())
        val blocks = JSONObject(res).getJSONArray("content")
        val out = StringBuilder()
        for (i in 0 until blocks.length()) if (blocks.getJSONObject(i).optString("type") == "text") out.append(blocks.getJSONObject(i).optString("text"))
        return out.toString()
    }

    private fun normalize(msgs: List<Pair<String, String>>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for ((r, t) in msgs) {
            val role = if (r == "user") "user" else "assistant"
            if (out.isEmpty() && role == "assistant") continue
            if (out.isNotEmpty() && out.last().first == role) {
                out[out.size - 1] = role to (out.last().second + "\n" + t)
            } else out.add(role to t)
        }
        if (out.isEmpty()) out.add("user" to "hola")
        return out
    }

    private fun callOpenAi(base: String, model: String, key: String, system: String, m: List<Pair<String, String>>): String {
        val arr = JSONArray()
        arr.put(JSONObject().put("role", "system").put("content", system))
        m.forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
        val body = JSONObject().put("model", model).put("messages", arr)
            .put("temperature", 0.9).put("max_tokens", 300)
        val res = post("$base/chat/completions", mapOf("Authorization" to "Bearer $key"), body.toString())
        return JSONObject(res).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    }

    private fun callAnthropic(base: String, model: String, key: String, system: String, m: List<Pair<String, String>>): String {
        val arr = JSONArray()
        m.forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
        val body = JSONObject().put("model", model).put("max_tokens", 300)
            .put("system", system).put("messages", arr)
        val res = post(
            "$base/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
            body.toString()
        )
        val content = JSONObject(res).getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        return sb.toString()
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException(describe(code, text))
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun describe(code: Int, text: String): String {
        val detail = try {
            val e = JSONObject(text).opt("error")
            when (e) {
                is JSONObject -> e.optString("message")
                is String -> e
                else -> ""
            }
        } catch (ex: Exception) { "" }
        val hint = when (code) {
            401, 403 -> " (revisa tu API key)"
            404 -> " (revisa la URL o el modelo)"
            429 -> " (límite de uso alcanzado)"
            else -> ""
        }
        return "HTTP $code$hint ${detail.take(120)}".trim()
    }
}
