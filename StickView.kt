package com.sticky.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Dibuja al Stickman (todo con líneas y círculos) y sus globos. Sirve tanto dentro de la app
 * (overlay=false: camina por todo el ancho) como en la ventana flotante (overlay=true:
 * se dibuja centrado y es la ventana la que se mueve por la pantalla).
 */
class StickView(ctx: Context, private val overlay: Boolean = false) : View(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * dens

    private var strokeColor = if (overlay) 0xFF111827.toInt() else 0xFFF9FAFB.toInt()
    private var headFill = if (overlay) Color.WHITE else 0xFF1F2937.toInt()
    var frameCallback: (() -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val groundP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0x33FFFFFF; strokeWidth = dp(2f); strokeCap = Paint.Cap.ROUND
    }
    private val bubbleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val bubbleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF111827.toInt(); strokeWidth = dp(1.5f)
    }
    private val textP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111827.toInt(); textSize = dp(if (overlay) 13f else 15f)
    }

    private var t = 0f
    private var last = 0L
    private var blinkAt = 0L
    private var blinkEnd = 0L
    private var cacheText = ""
    private var cacheW = -1
    private var cacheLayout: StaticLayout? = null

    private var u = 10f
    private var groundY = 0f
    private var cxPet = 0f
    private var margin = 0f
    private var anchorX = 0f
    private var anchorTop = 0f

    // pose
    private var lF1 = 0f; private var lF2 = 0f; private var lB1 = 0f; private var lB2 = 0f
    private var aF1 = 0f; private var aF2 = 0f; private var aB1 = 0f; private var aB2 = 0f
    private var lean = 0f; private var tilt = 0f; private var bob = 0f

    private val segs = FloatArray(4 * 12)
    private var nSeg = 0

    // touch (solo dentro de la app)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f; private var downY = 0f
    private var grabbed = false; private var dragMoved = false

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        PetCore.step(now)
        if (PetCore.paused) { last = 0L; return }
        metrics()
        frameCallback?.invoke()
        val dtS = if (last == 0L) 0f else min(100L, now - last) / 1000f
        last = now
        t += dtS
        render(c, now)
        val a = PetCore.shownAct
        val slow = (a == Act.SLEEP || a == Act.SIT || a == Act.IDLE || a == Act.THINK || a == Act.LOOK) &&
            PetCore.bubble == null && !PetCore.listening
        postInvalidateDelayed(if (slow) 66L else 33L)
    }

    private fun metrics() {
        u = if (overlay) dp(9f) else min(dp(16f), height / 9.5f)
        groundY = height - (if (overlay) dp(6f) else dp(16f))
        margin = if (overlay) 0f else 2.4f * u + dp(6f)
        cxPet = if (overlay) width / 2f else margin + PetCore.posX * (width - 2 * margin)
    }

    // ------------------------------------------------------------------ pose
    private fun computePose(act: Act) {
        lF1 = 0f; lF2 = 0f; lB1 = 0f; lB2 = 0f; aF1 = 0f; aF2 = 0f; aB1 = 0f; aB2 = 0f
        lean = 0f; tilt = 0f; bob = 0f
        val e = if (act == Act.EDGE) (if (PetCore.edgeArrived) Act.SIT else Act.WALK) else act
        when (e) {
            Act.WALK -> {
                val p = t * 8f
                lF1 = 0.55f * sin(p); lF2 = -0.7f * max(0f, cos(p))
                lB1 = -0.55f * sin(p); lB2 = -0.7f * max(0f, -cos(p))
                aF1 = -0.5f * sin(p); aF2 = 0.4f; aB1 = 0.5f * sin(p); aB2 = 0.4f
                lean = 0.05f; bob = abs(cos(p)) * 0.1f
            }
            Act.RUN -> {
                val p = t * 13f
                lF1 = 0.95f * sin(p); lF2 = -1.2f * max(0f, cos(p))
                lB1 = -0.95f * sin(p); lB2 = -1.2f * max(0f, -cos(p))
                aF1 = -0.9f * sin(p); aF2 = 1.3f; aB1 = 0.9f * sin(p); aB2 = 1.3f
                lean = 0.3f; bob = abs(cos(p)) * 0.25f
            }
            Act.JUMP -> {
                val tuck = PetCore.jumpY > 0.35f
                lF1 = if (tuck) 0.8f else 0.15f; lF2 = if (tuck) -1.1f else 0f
                lB1 = if (tuck) 0.4f else -0.15f; lB2 = if (tuck) -1.0f else 0f
                aF1 = 2.6f; aF2 = 0.2f; aB1 = -2.6f; aB2 = -0.2f
            }
            Act.SIT -> {
                val br = sin(t * 2f) * 0.03f
                lF1 = 1.5f; lF2 = -1.5f; lB1 = 1.2f; lB2 = -1.3f
                aF1 = 0.5f; aF2 = 0.9f; aB1 = -0.2f; aB2 = 0.4f
                lean = 0.08f + br
            }
            Act.SLEEP -> {
                lF1 = 0.05f; lB1 = -0.05f; aF1 = 0.1f; aB1 = -0.1f
                bob = sin(t * 1.5f) * 0.03f
            }
            Act.LOOK -> {
                lF1 = 0.06f; lB1 = -0.06f
                aF1 = 2.3f; aF2 = 1.2f; aB1 = -0.25f; aB2 = -0.1f
                tilt = 0.1f
            }
            Act.THINK -> {
                lF1 = 0.06f; lB1 = -0.06f
                aF1 = 2.1f; aF2 = 2.0f; aB1 = -0.25f; aB2 = -0.1f
                tilt = 0.25f; lean = sin(t * 1.2f) * 0.03f
            }
            Act.TALK -> {
                lF1 = 0.06f; lB1 = -0.06f
                aF1 = 1.2f + 0.5f * sin(t * 9f); aF2 = 0.8f
                aB1 = -0.3f - 0.2f * sin(t * 7f); aB2 = 0.3f
                bob = abs(sin(t * 9f)) * 0.05f
            }
            Act.REACT -> {
                lF1 = 0.3f; lB1 = -0.3f
                aF1 = 2.5f; aF2 = 0.2f; aB1 = -2.5f; aB2 = -0.2f
                bob = abs(sin(t * 20f)) * 0.1f
            }
            Act.DRAGGED -> {
                val w = sin(t * 6f)
                lF1 = 0.25f * w; lF2 = 0.3f; lB1 = -0.25f * w; lB2 = 0.3f
                aF1 = 2.9f + 0.15f * sin(t * 10f); aB1 = -2.9f - 0.15f * sin(t * 10f)
            }
            else -> {
                val br = sin(t * 2f) * 0.04f
                lF1 = 0.06f; lB1 = -0.06f
                aF1 = 0.25f + br; aF2 = 0.15f; aB1 = -0.25f - br; aB2 = -0.1f
            }
        }
    }

    // ------------------------------------------------------------------ dibujo
    private fun render(c: Canvas, now: Long) {
        if (!overlay) c.drawLine(dp(12f), groundY + dp(4f), width - dp(12f), groundY + dp(4f), groundP)
        val act = PetCore.shownAct
        val f = PetCore.facing.toFloat()
        computePose(act)
        if (act == Act.SLEEP) {
            c.save()
            c.translate(cxPet - f * 3.4f * u, groundY - 1.05f * u)
            c.rotate(90f * f)
            drawBody(c, 0f, 0f, f, PetCore.emo, act, now)
            c.restore()
            anchorX = cxPet + f * 3.4f * u
            anchorTop = groundY - 2.2f * u
        } else {
            drawBody(c, cxPet, groundY, f, PetCore.emo, act, now)
        }
        drawBubble(c, now, f)
        if (PetCore.listening) {
            fillP.color = Color.RED
            fillP.alpha = (140 + 100 * sin(t * 5f)).toInt().coerceIn(0, 255)
            c.drawCircle(dp(14f), dp(14f), dp(5f), fillP)
        }
    }

    private fun addSeg(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (nSeg >= 12) return
        val i = nSeg * 4
        segs[i] = x1; segs[i + 1] = y1; segs[i + 2] = x2; segs[i + 3] = y2
        nSeg++
    }

    private fun limb(px: Float, py: Float, a1: Float, a2: Float, l1: Float, l2: Float, f: Float) {
        val ex = px + sin(a1) * f * l1
        val ey = py + cos(a1) * l1
        val a = a1 + a2
        addSeg(px, py, ex, ey)
        addSeg(ex, ey, ex + sin(a) * f * l2, ey + cos(a) * l2)
    }

    private fun drawBody(c: Canvas, cx: Float, ground: Float, f: Float, emo: Emo, act: Act, now: Long) {
        val leg = 1.25f * u
        val arm = 1.0f * u
        val torso = 2.4f * u
        val headR = u
        val lowest = max(leg * cos(lF1) + leg * cos(lF1 + lF2), leg * cos(lB1) + leg * cos(lB1 + lB2))
        val hipX = cx
        val hipY = ground - lowest - (PetCore.lift + PetCore.jumpY * 2.6f) * u - bob * u
        val nx = hipX + sin(lean) * f * torso
        val ny = hipY - cos(lean) * torso
        val shx = hipX + (nx - hipX) * 0.9f
        val shy = hipY + (ny - hipY) * 0.9f

        nSeg = 0
        addSeg(hipX, hipY, nx, ny)
        limb(hipX, hipY, lF1, lF2, leg, leg, f)
        limb(hipX, hipY, lB1, lB2, leg, leg, f)
        limb(shx, shy, aB1, aB2, arm, arm, f)
        limb(shx, shy, aF1, aF2, arm, arm, f)

        val sw = u * 0.34f
        if (overlay) {
            line.color = Color.WHITE; line.strokeWidth = sw + dp(3.5f)
            for (i in 0 until nSeg) c.drawLine(segs[i * 4], segs[i * 4 + 1], segs[i * 4 + 2], segs[i * 4 + 3], line)
        }
        line.color = strokeColor; line.strokeWidth = sw
        for (i in 0 until nSeg) c.drawLine(segs[i * 4], segs[i * 4 + 1], segs[i * 4 + 2], segs[i * 4 + 3], line)

        val ang = lean + tilt
        val hcx = nx + sin(ang) * f * headR * 1.1f
        val hcy = ny - cos(ang) * headR * 1.1f
        fillP.color = headFill; fillP.alpha = 255
        c.drawCircle(hcx, hcy, headR, fillP)
        if (overlay) {
            line.color = Color.WHITE; line.strokeWidth = sw + dp(3.5f)
            c.drawCircle(hcx, hcy, headR, line)
        }
        line.color = strokeColor; line.strokeWidth = sw
        c.drawCircle(hcx, hcy, headR, line)
        drawFace(c, hcx, hcy, f, emo, act, now)
        anchorX = hcx
        anchorTop = hcy - headR
    }

    private fun drawFace(c: Canvas, hx: Float, hy: Float, f: Float, emo: Emo, act: Act, now: Long) {
        val fw = u * 0.15f
        line.color = strokeColor; line.strokeWidth = fw
        fillP.color = strokeColor; fillP.alpha = 255
        if (now >= blinkAt) { blinkEnd = now + 130; blinkAt = now + Random.nextLong(2500, 5500) }
        val blink = now < blinkEnd
        val asleep = act == Act.SLEEP
        val ey = hy - 0.12f * u
        val look = PetCore.lookDir * 0.1f * u + f * 0.04f * u
        val up = if (emo == Emo.THINKING) -0.09f * u else 0f
        val rect = RectF()
        for (side in intArrayOf(-1, 1)) {
            val ex = hx + f * 0.2f * u + side * 0.36f * u
            when {
                asleep -> { rect.set(ex - 0.2f * u, ey - 0.1f * u, ex + 0.2f * u, ey + 0.1f * u); c.drawArc(rect, 0f, 180f, false, line) }
                blink -> c.drawLine(ex - 0.18f * u, ey, ex + 0.18f * u, ey, line)
                emo == Emo.HAPPY || emo == Emo.LOVE -> { rect.set(ex - 0.2f * u, ey - 0.12f * u, ex + 0.2f * u, ey + 0.2f * u); c.drawArc(rect, 190f, 160f, false, line) }
                emo == Emo.SURPRISED -> {
                    line.style = Paint.Style.STROKE
                    c.drawCircle(ex, ey, 0.17f * u, line)
                    c.drawCircle(ex + look, ey, 0.05f * u, fillP)
                }
                emo == Emo.SLEEPY -> c.drawLine(ex - 0.18f * u, ey + 0.02f * u, ex + 0.18f * u, ey + 0.02f * u, line)
                emo == Emo.BORED -> {
                    c.drawCircle(ex + look, ey + 0.04f * u, 0.1f * u, fillP)
                    c.drawLine(ex - 0.2f * u, ey - 0.05f * u, ex + 0.2f * u, ey - 0.05f * u, line)
                }
                else -> c.drawCircle(ex + look, ey + up, 0.11f * u, fillP)
            }
            if (emo == Emo.CURIOUS && side == 1) {
                c.drawLine(ex - 0.16f * u, ey - 0.33f * u, ex + 0.16f * u, ey - 0.42f * u, line)
            }
            if (emo == Emo.SAD) {
                val s = side.toFloat()
                c.drawLine(ex - s * 0.18f * u, ey - 0.25f * u, ex + s * 0.18f * u, ey - 0.38f * u, line)
            }
            if (emo == Emo.LOVE || emo == Emo.HAPPY) {
                fillP.color = 0x88FF6B8A.toInt()
                c.drawCircle(ex, ey + 0.38f * u, 0.14f * u, fillP)
                fillP.color = strokeColor; fillP.alpha = 255
            }
        }
        val mx = hx + f * 0.2f * u
        val my = hy + 0.42f * u
        when {
            act == Act.TALK -> {
                val o = abs(sin(t * 14f))
                rect.set(mx - 0.17f * u, my - 0.05f * u, mx + 0.17f * u, my + 0.05f * u + 0.22f * u * o)
                c.drawOval(rect, fillP)
            }
            emo == Emo.SURPRISED -> c.drawCircle(mx, my + 0.05f * u, 0.16f * u, line)
            emo == Emo.HAPPY || emo == Emo.LOVE -> { rect.set(mx - 0.3f * u, my - 0.2f * u, mx + 0.3f * u, my + 0.2f * u); c.drawArc(rect, 20f, 140f, false, line) }
            emo == Emo.SAD -> { rect.set(mx - 0.22f * u, my, mx + 0.22f * u, my + 0.3f * u); c.drawArc(rect, 200f, 140f, false, line) }
            emo == Emo.BORED -> c.drawLine(mx - 0.2f * u, my, mx + 0.2f * u, my + 0.04f * u, line)
            emo == Emo.SLEEPY -> c.drawCircle(mx, my + 0.05f * u, 0.08f * u + (if (asleep) 0f else 0.04f * u), line)
            emo == Emo.THINKING -> c.drawLine(mx - 0.1f * u, my + 0.03f * u, mx + 0.22f * u, my - 0.02f * u, line)
            else -> { rect.set(mx - 0.2f * u, my - 0.08f * u, mx + 0.2f * u, my + 0.12f * u); c.drawArc(rect, 20f, 140f, false, line) }
        }
    }

    private fun drawBubble(c: Canvas, now: Long, f: Float) {
        val b = PetCore.bubble ?: return
        val maxW = if (overlay) dp(150f) else min(width * 0.8f, dp(260f))
        val pad = dp(8f)
        val innerW = (maxW - 2 * pad).toInt()
        if (b.text != cacheText || innerW != cacheW) {
            cacheText = b.text; cacheW = innerW
            cacheLayout = StaticLayout.Builder.obtain(b.text, 0, b.text.length, textP, innerW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        }
        val lay = cacheLayout ?: return
        var tw = 0f
        for (i in 0 until lay.lineCount) tw = max(tw, lay.getLineWidth(i))
        val w = tw + 2 * pad
        val h = lay.height + 2 * pad
        val a = min(((now - b.start) / 250f).coerceIn(0f, 1f), ((b.end - now) / 400f).coerceIn(0f, 1f))
        val alpha = (a * 255).toInt()
        bubbleFill.alpha = alpha; bubbleStroke.alpha = alpha; textP.alpha = alpha

        val m = dp(4f)
        val bottom = anchorTop - dp(16f)
        val top = max(m, bottom - h)
        val left = (anchorX - w / 2).coerceIn(m, max(m, width - w - m))
        val r = RectF(left, top, left + w, top + h)
        c.drawRoundRect(r, dp(12f), dp(12f), bubbleFill)
        c.drawRoundRect(r, dp(12f), dp(12f), bubbleStroke)
        if (b.thought) {
            c.drawCircle(anchorX, anchorTop - dp(5f), dp(2.5f), bubbleFill)
            c.drawCircle(anchorX, anchorTop - dp(5f), dp(2.5f), bubbleStroke)
            c.drawCircle(anchorX + f * dp(3f), anchorTop - dp(11f), dp(4f), bubbleFill)
            c.drawCircle(anchorX + f * dp(3f), anchorTop - dp(11f), dp(4f), bubbleStroke)
        } else {
            val p = Path()
            p.moveTo(anchorX - dp(5f), r.bottom - dp(1f))
            p.lineTo(anchorX + dp(5f), r.bottom - dp(1f))
            p.lineTo(anchorX, anchorTop - dp(3f))
            p.close()
            c.drawPath(p, bubbleFill)
            c.drawLine(anchorX - dp(5f), r.bottom, anchorX, anchorTop - dp(3f), bubbleStroke)
            c.drawLine(anchorX + dp(5f), r.bottom, anchorX, anchorTop - dp(3f), bubbleStroke)
        }
        c.save()
        c.translate(left + pad, top + pad)
        lay.draw(c)
        c.restore()
    }

    // ------------------------------------------------------------------ táctil (en la app)
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (overlay) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = abs(e.x - cxPet) < 2.6f * u && e.y > groundY - 9f * u && e.y < groundY + dp(10f)
                if (!hit) return false
                grabbed = true; dragMoved = false; downX = e.x; downY = e.y
                return true
            }
            MotionEvent.ACTION_MOVE -> if (grabbed) {
                if (!dragMoved && hypot(e.x - downX, e.y - downY) > slop) { dragMoved = true; PetCore.onDragStart() }
                if (dragMoved) {
                    val nx = ((e.x - margin) / (width - 2 * margin)).coerceIn(0f, 1f)
                    if (abs(nx - PetCore.posX) > 0.002f) PetCore.facing = if (nx > PetCore.posX) 1 else -1
                    PetCore.posX = nx
                    PetCore.lift = ((groundY - e.y) / u - 4f).coerceIn(0f, 6f)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (grabbed) {
                grabbed = false
                if (dragMoved) PetCore.onDragEnd() else { performClick(); PetCore.poke() }
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
