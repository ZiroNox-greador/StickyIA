package com.sticky.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.min

/** Fondo ilustrado de la habitación de Sticky. No contiene imágenes externas. */
class RoomBackdrop(context: Context) : Drawable() {
    var roomState: RoomState? = null
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun color(hex: Long) = (0xFF000000L or hex).toInt()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())

        // La casa cambia de ambiente según la hora local.
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val night = hour >= 21 || hour < 6
        val palette: Long = when (roomState?.wallpaper ?: 0) {
            1 -> if (night) 0x203A39 else 0x496B5D
            2 -> if (night) 0x302B49 else 0x65577F
            3 -> if (night) 0x493A31 else 0x8B7257
            else -> if (night) 0x26364A else 0x536A80
        }
        // Pared, zócalo y piso con una pequeña variación de tonos.
        paint.color = color(palette)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = color(if (night) 0x29394A else 0x60788B)
        canvas.drawRect(0f, h * .76f, w, h, paint)
        paint.color = color(if (night) 0x182536 else 0x40586A)
        canvas.drawRect(0f, h * .745f, w, h * .765f, paint)
        paint.color = color(0x526174)
        paint.strokeWidth = 1.5f * density
        for (i in 1..5) canvas.drawLine(w * i / 6f, h * .77f, w * i / 6f, h, paint)

        // Ventana.
        val win = RectF(w * .08f, h * .10f, w * .37f, h * .43f)
        paint.color = color(0x172B43)
        canvas.drawRoundRect(win, 10f * density, 10f * density, paint)
        val inner = RectF(win.left + 5f * density, win.top + 5f * density, win.right - 5f * density, win.bottom - 5f * density)
        paint.color = color(if (night) 0x273B60 else 0x8AB8D8)
        canvas.drawRoundRect(inner, 6f * density, 6f * density, paint)
        if (night) {
            paint.color = color(0xF3E6B0)
            canvas.drawCircle(inner.right - 14f*density, inner.top + 13f*density, 5f*density, paint)
            paint.color = color(0xDCE7F5)
            for (i in 0..3) canvas.drawCircle(inner.left + (12f + i*13f)*density, inner.top + (10f + (i%2)*12f)*density, 1.5f*density, paint)
        }
        paint.color = color(0xD9EAF5)
        paint.strokeWidth = 3f * density
        canvas.drawLine(inner.centerX(), inner.top, inner.centerX(), inner.bottom, paint)
        canvas.drawLine(inner.left, inner.centerY(), inner.right, inner.centerY(), paint)

        // Cama.
        val bed = RectF(w * .57f, h * .60f, w * .91f, h * .79f)
        paint.color = color(0x263247)
        canvas.drawRoundRect(bed, 9f * density, 9f * density, paint)
        paint.color = color(0xB7C9D9)
        canvas.drawRoundRect(RectF(bed.left + 5f*density, bed.top + 5f*density, bed.right - 5f*density, bed.bottom - 5f*density), 7f*density, 7f*density, paint)
        paint.color = color(0x647D99)
        canvas.drawRoundRect(RectF(bed.left + 8f*density, bed.top + 8f*density, bed.left + bed.width()*.34f, bed.bottom - 8f*density), 5f*density, 5f*density, paint)

        // Alfombra bajo la cama.
        paint.color = color(if (night) 0x39465C else 0x9A9E9B)
        canvas.drawRoundRect(RectF(w*.52f, h*.73f, w*.96f, h*.91f), 12f*density, 12f*density, paint)
        paint.color = color(if (night) 0x56627A else 0xC2B9A5)
        canvas.drawRoundRect(RectF(w*.55f, h*.75f, w*.93f, h*.88f), 9f*density, 9f*density, paint)

        // Escritorio y objetos.
        val desk = RectF(w * .10f, h * .65f, w * .43f, h * .70f)
        paint.color = color(0x8A6548)
        canvas.drawRoundRect(desk, 4f*density, 4f*density, paint)
        paint.color = color(0x62452F)
        canvas.drawRect(desk.left + 8f*density, desk.bottom, desk.left + 14f*density, h*.77f, paint)
        canvas.drawRect(desk.right - 14f*density, desk.bottom, desk.right - 8f*density, h*.77f, paint)
        // Cuaderno y taza sobre el escritorio.
        paint.color = color(0xE7E1D1)
        canvas.drawRoundRect(RectF(w*.15f, h*.61f, w*.25f, h*.645f), 2f*density, 2f*density, paint)
        paint.color = color(0x5A7895)
        canvas.drawLine(w*.17f, h*.62f, w*.23f, h*.62f, paint)
        paint.color = color(0xD5A95D)
        canvas.drawRoundRect(RectF(w*.34f, h*.61f, w*.39f, h*.65f), 4f*density, 4f*density, paint)

        // Planta y lámpara equipables desde el inventario.
        if (roomState?.plant != false) {
            paint.color = color(0xA66C4A)
            canvas.drawRoundRect(RectF(w*.82f, h*.48f, w*.91f, h*.59f), 4f*density, 4f*density, paint)
            paint.color = color(0x77B58A)
            canvas.drawOval(RectF(w*.79f, h*.39f, w*.86f, h*.53f), paint)
            canvas.drawOval(RectF(w*.85f, h*.35f, w*.94f, h*.52f), paint)
        }
        if (roomState?.poster == true) {
            paint.color = color(0xF0D8A8)
            canvas.drawRoundRect(RectF(w*.46f, h*.27f, w*.63f, h*.46f), 3f*density, 3f*density, paint)
            paint.color = color(0x8A6548)
            canvas.drawRect(w*.48f, h*.29f, w*.61f, h*.44f, paint)
            paint.color = color(0xF0D8A8)
            canvas.drawCircle(w*.545f, h*.36f, 5f*density, paint)
        }
        if (roomState?.lamp != false) {
            // Lámpara de escritorio con pantalla y luz suave.
            paint.color = color(if (night) 0x665A3B else 0x665A3B)
            canvas.drawCircle(w*.28f, h*.60f, 18f*density, paint)
            paint.color = color(0xD5A95D)
            canvas.drawRect(w*.276f, h*.59f, w*.284f, h*.65f, paint)
            paint.color = color(if (night) 0xFFE5A4 else 0xE7C77D)
            val shade = android.graphics.Path().apply {
                moveTo(w*.245f, h*.585f); lineTo(w*.315f, h*.585f)
                lineTo(w*.30f, h*.55f); lineTo(w*.26f, h*.55f); close()
            }
            canvas.drawPath(shade, paint)
        }

        // Repisa pequeña con libros.
        paint.color = color(0x8A6548)
        canvas.drawRoundRect(RectF(w*.43f, h*.49f, w*.67f, h*.515f), 2f*density, 2f*density, paint)
        val bookColors = longArrayOf(0xC87962, 0xD9C58B, 0x7895A8)
        for (i in 0..2) {
            paint.color = color(bookColors[i])
            canvas.drawRoundRect(RectF(w*(.46f+i*.065f), h*.445f, w*(.505f+i*.065f), h*.49f), 2f*density, 2f*density, paint)
        }

        // Guirnalda discreta.
        paint.color = color(0xF4D58D)
        val r = 2.5f*density
        for (i in 0..5) canvas.drawCircle(w*(.48f + i*.075f), h*.12f + (i%2)*4f*density, r, paint)

        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
}
