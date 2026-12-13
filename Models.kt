package com.sticky.ai

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

enum class Act { IDLE, WALK, RUN, JUMP, SIT, SLEEP, LOOK, THINK, TALK, REACT, DRAGGED, EDGE }

enum class Emo(val emoji: String, val label: String) {
    NEUTRAL("🙂", "Tranquilo"), HAPPY("😁", "Contento"), BORED("😒", "Aburrido"),
    SLEEPY("🥱", "Con sueño"), SURPRISED("😮", "Sorprendido"), CURIOUS("🧐", "Curioso"),
    LOVE("🥰", "Cariñoso"), THINKING("🤔", "Pensando"), SAD("😔", "Triste")
}

class Bubble(val text: String, val thought: Boolean, val start: Long, val end: Long)

/** Necesidades internas (0..100). Cambian con el tiempo y con las interacciones. */
class Needs {
    var joy = 60f          // diversión
    var boredom = 20f      // aburrimiento
    var energy = 85f
    var curiosity = 50f
    var sleepiness = 15f   // sueño
    var happiness = 65f    // felicidad
    var calm = 65f         // tranquilidad

    private fun c(v: Float) = min(100f, max(0f, v))

    fun clamp() {
        joy = c(joy); boredom = c(boredom); energy = c(energy); curiosity = c(curiosity)
        sleepiness = c(sleepiness); happiness = c(happiness); calm = c(calm)
    }

    /** Aplica el paso del tiempo cuando la mascota no estuvo visible. */
    fun catchUp(sec: Float) {
        energy += sec * 0.02f
        sleepiness -= sec * 0.02f
        boredom += min(60f, sec * 0.01f)
        joy -= min(30f, sec * 0.005f)
        curiosity += min(30f, sec * 0.005f)
        clamp()
    }

    fun reset() {
        joy = 60f; boredom = 20f; energy = 85f; curiosity = 50f
        sleepiness = 15f; happiness = 65f; calm = 65f
    }

    fun toJson() = JSONObject().apply {
        put("joy", joy.toDouble()); put("boredom", boredom.toDouble()); put("energy", energy.toDouble())
        put("curiosity", curiosity.toDouble()); put("sleepiness", sleepiness.toDouble())
        put("happiness", happiness.toDouble()); put("calm", calm.toDouble())
    }

    fun fromJson(j: JSONObject) {
        joy = j.optDouble("joy", joy.toDouble()).toFloat()
        boredom = j.optDouble("boredom", boredom.toDouble()).toFloat()
        energy = j.optDouble("energy", energy.toDouble()).toFloat()
        curiosity = j.optDouble("curiosity", curiosity.toDouble()).toFloat()
        sleepiness = j.optDouble("sleepiness", sleepiness.toDouble()).toFloat()
        happiness = j.optDouble("happiness", happiness.toDouble()).toFloat()
        calm = j.optDouble("calm", calm.toDouble()).toFloat()
        clamp()
    }
}
