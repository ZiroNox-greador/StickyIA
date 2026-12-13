package com.sticky.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Memoria persistente en un archivo JSON local (filesDir/memory.json). */
class Memory(private val file: File) {
    var petName = "Sticky"
    var userName: String? = null
    var interactions = 0
    var born = System.currentTimeMillis()
    var lastSeen = 0L
    var needsJson: JSONObject? = null
    val facts = mutableListOf<String>()      // gustos y preferencias del usuario
    val episodes = mutableListOf<String>()   // experiencias compartidas
    val chat = mutableListOf<Pair<String, String>>() // ("user"|"pet", texto)

    @Synchronized
    fun load() {
        if (!file.exists()) return
        try {
            val j = JSONObject(file.readText())
            petName = j.optString("petName", "Sticky")
            userName = if (j.has("userName") && !j.isNull("userName")) j.getString("userName") else null
            interactions = j.optInt("interactions", 0)
            born = j.optLong("born", born)
            lastSeen = j.optLong("lastSeen", 0L)
            needsJson = j.optJSONObject("needs")
            facts.clear(); j.optJSONArray("facts")?.let { a -> for (i in 0 until a.length()) facts.add(a.getString(i)) }
            episodes.clear(); j.optJSONArray("episodes")?.let { a -> for (i in 0 until a.length()) episodes.add(a.getString(i)) }
            chat.clear()
            j.optJSONArray("chat")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    chat.add(o.getString("r") to o.getString("t"))
                }
            }
        } catch (e: Exception) { /* archivo corrupto: se empieza de cero */ }
    }

    @Synchronized
    fun save() {
        try {
            val j = JSONObject()
            j.put("petName", petName)
            j.put("userName", userName ?: JSONObject.NULL)
            j.put("interactions", interactions)
            j.put("born", born)
            j.put("lastSeen", lastSeen)
            needsJson?.let { j.put("needs", it) }
            j.put("facts", JSONArray(facts))
            j.put("episodes", JSONArray(episodes))
            val ca = JSONArray()
            chat.forEach { ca.put(JSONObject().put("r", it.first).put("t", it.second)) }
            j.put("chat", ca)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(j.toString())
            if (!tmp.renameTo(file)) { file.writeText(j.toString()); tmp.delete() }
        } catch (e: Exception) { /* sin espacio u otro error: se reintenta luego */ }
    }

    @Synchronized
    fun addFact(f: String) {
        val t = f.trim()
        if (t.isEmpty() || t.length > 80) return
        if (facts.any { it.equals(t, ignoreCase = true) }) return
        facts.add(t)
        if (facts.size > 60) facts.removeAt(0)
    }

    @Synchronized
    fun addEpisode(e: String) {
        val t = e.trim()
        if (t.isEmpty()) return
        val d = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault()).format(java.util.Date())
        episodes.add("$d: $t")
        if (episodes.size > 30) episodes.removeAt(0)
    }

    @Synchronized
    fun addChat(role: String, text: String) {
        chat.add(role to text.take(400))
        while (chat.size > 40) chat.removeAt(0)
    }

    @Synchronized
    fun recentChat(n: Int): List<Pair<String, String>> = chat.takeLast(n).toList()

    @Synchronized
    fun reset() {
        petName = "Sticky"; userName = null; interactions = 0
        born = System.currentTimeMillis(); needsJson = null
        facts.clear(); episodes.clear(); chat.clear()
        file.delete()
    }
}
