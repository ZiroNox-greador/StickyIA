package com.sticky.ai

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Calendar

/** Estado persistente de la casa: decoración, inventario y recompensas diarias. */
class RoomState(context: Context) {
    private val p = context.getSharedPreferences("sticky_room", Context.MODE_PRIVATE)
    private val day: String get() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    var stars: Int
        get() = p.getInt("stars", 12)
        private set(v) { p.edit().putInt("stars", v.coerceAtLeast(0)).apply() }
    var wallpaper: Int
        get() = p.getInt("wallpaper", 0)
        private set(v) { p.edit().putInt("wallpaper", v.coerceIn(0, WALLPAPERS.lastIndex)).apply() }
    var plant: Boolean
        get() = p.getBoolean("plant", true)
        private set(v) { p.edit().putBoolean("plant", v).apply() }
    var poster: Boolean
        get() = p.getBoolean("poster", false)
        private set(v) { p.edit().putBoolean("poster", v).apply() }
    var lamp: Boolean
        get() = p.getBoolean("lamp", true)
        private set(v) { p.edit().putBoolean("lamp", v).apply() }

    /** Cada actividad da una recompensa por día. El regalo diario se cobra una vez. */
    fun claimDailyGift(): Int {
        if (p.getString("gift_day", "") == day) return 0
        p.edit().putString("gift_day", day).apply()
        stars += DAILY_GIFT
        return DAILY_GIFT
    }

    fun completeActivity(action: String): Int {
        val key = "activity_${action}_day"
        if (p.getString(key, "") == day) return 0
        p.edit().putString(key, day).apply()
        val reward = if (action == "play") 2 else 1
        stars += reward
        return reward
    }

    fun buyWallpaper(index: Int): Boolean {
        if (index !in WALLPAPERS.indices || index == wallpaper) return false
        if (index == 0) { wallpaper = 0; return true }
        if (stars < WALLPAPER_COST) return false
        stars -= WALLPAPER_COST
        wallpaper = index
        return true
    }
    fun togglePlant(): Boolean {
        if (!plant && stars < 3) return false
        if (!plant) stars -= 3
        plant = !plant
        return true
    }
    fun togglePoster(): Boolean {
        if (!poster && stars < 2) return false
        if (!poster) stars -= 2
        poster = !poster
        return true
    }
    fun toggleLamp(): Boolean {
        if (!lamp && stars < 2) return false
        if (!lamp) stars -= 2
        lamp = !lamp
        return true
    }

    fun timeLabel(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (h) {
            in 6..10 -> "Mañana"
            in 11..17 -> "Tarde"
            in 18..21 -> "Atardecer"
            else -> "Noche"
        }
    }
    fun greeting(): String = when (timeLabel()) {
        "Mañana" -> "Buen día"
        "Tarde" -> "Buenas"
        "Atardecer" -> "Se está haciendo de noche"
        else -> "Buenas noches"
    }
    fun dailyProgress(): String {
        val done = listOf("rest", "play", "chat").count { p.getString("activity_${it}_day", "") == day }
        return "Actividades de hoy: $done/3 · Regalo diario ${if (p.getString("gift_day", "") == day) "cobrado" else "disponible"}"
    }

    companion object {
        const val WALLPAPER_COST = 5
        const val DAILY_GIFT = 3
        val WALLPAPERS = listOf("Azul original", "Verde tranquilo", "Violeta nocturno", "Arena cálida")
    }
}
