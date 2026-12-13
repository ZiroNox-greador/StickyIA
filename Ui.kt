package com.sticky.ai

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import kotlin.math.roundToInt

object C {
    val BG = Color.parseColor("#111827")
    val CARD = Color.parseColor("#1F2937")
    val TEXT = Color.parseColor("#F9FAFB")
    val MUTED = Color.parseColor("#9CA3AF")
    val ACCENT = Color.parseColor("#38BDF8")
    val DANGER = Color.parseColor("#EF4444")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

fun Context.rounded(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

fun Context.label(text: String, sizeSp: Float = 14f, color: Int = C.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text; textSize = sizeSp; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

fun Context.pill(text: String, bg: Int = C.CARD, onClick: () -> Unit): Button =
    Button(this).apply {
        this.text = text; isAllCaps = false; setTextColor(C.TEXT); textSize = 14f
        background = rounded(bg, 22)
        minHeight = 0; minimumHeight = dp(44); minWidth = 0; minimumWidth = dp(44)
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
    }

fun Context.switchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit): SwitchCompat =
    SwitchCompat(this).apply {
        this.text = text; setTextColor(C.TEXT); textSize = 14f; isChecked = checked
        setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

fun Context.seekRow(parent: LinearLayout, title: String, value: Int, max: Int, onChange: (Int) -> Unit) {
    val tv = label("$title: $value", 13f, C.MUTED)
    val sb = SeekBar(this).apply {
        this.max = max; progress = value
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                tv.text = "$title: $p"
                if (fromUser) onChange(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }
    parent.addView(tv)
    parent.addView(sb)
}

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(C.CARD, 16)
    setPadding(dp(14), dp(12), dp(14), dp(12))
}

fun Context.lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
@Suppress("unused") val CENTER = Gravity.CENTER
