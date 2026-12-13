package com.sticky.ai

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Servicio en primer plano que dibuja a la mascota en una ventana TYPE_APPLICATION_OVERLAY.
 * Solo dibuja su propia ventana pequeña: no lee ni controla otras apps.
 */
class OverlayService : Service() {
    companion object {
        @Volatile var running = false
        private const val CH = "sticky_overlay"
        private const val ID = 7
        const val A_STOP = "com.sticky.ai.STOP"
        const val A_HIDE = "com.sticky.ai.HIDE"
        const val A_SHOW = "com.sticky.ai.SHOW"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, OverlayService::class.java))
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var root: FrameLayout? = null
    private var stick: StickView? = null
    private var controls: LinearLayout? = null
    private val h = Handler(Looper.getMainLooper())
    private var fall: ValueAnimator? = null
    private var hidden = false
    private var winW = 0; private var winH = 0
    private var screenW = 0; private var screenH = 0
    private var extra = 0
    private var receiversOn = false

    private val showRun = Runnable { show() }
    private val hideControlsRun = Runnable { controls?.visibility = View.GONE }
    private val listenObs: (Boolean) -> Unit = {
        h.post {
            // En Android 14+ el tipo microphone solo se declara mientras la escucha está activa.
            goForeground(buildNotification())
            updateNotif()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PetCore.init(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val ch = NotificationChannel(CH, "Mascota flotante", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(buildNotification())
        when (intent?.action) {
            A_STOP -> { PetCore.prefs.overlayOn = false; stopSelf(); return START_NOT_STICKY }
            A_HIDE -> hide(5)
            A_SHOW -> show()
        }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (root == null) createOverlay()
        running = true
        return START_NOT_STICKY
    }

    private fun goForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (PetCore.listening) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(ID, n, type)
        } else startForeground(ID, n)
    }

    // ------------------------------------------------------------------ ventana
    private fun screenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }

    private fun groundY(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val nav = if (id > 0) (resources.getDimensionPixelSize(id) * 0.6f).toInt() else 0
        return screenH - winH - nav
    }

    private fun createOverlay() {
        val (sw, sh) = screenSize()
        screenW = sw; screenH = sh
        winW = dp(170); winH = dp(230); extra = dp(30)
        lp = WindowManager.LayoutParams(
            winW, winH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = groundY() }

        val st = StickView(this, true)
        st.frameCallback = { syncX() }
        stick = st
        val fl = FrameLayout(this)
        fl.addView(st, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val ctl = buildControls()
        ctl.visibility = View.GONE
        controls = ctl
        fl.addView(ctl, FrameLayout.LayoutParams(dp(40), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))
        fl.setOnTouchListener(touch)
        root = fl
        wm.addView(fl, lp)

        PetCore.hideRequest = { h.post { hide(5) } }
        PetCore.listeningObservers.add(listenObs)
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_BATTERY_LOW)
        }
        ContextCompat.registerReceiver(this, rcv, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiversOn = true
    }

    private fun syncX() {
        if (PetCore.dragging) return
        val range = screenW - winW + 2 * extra
        val x = (-extra + PetCore.posX * range).roundToInt()
        if (x != lp.x) { lp.x = x; safeUpdate() }
    }

    private fun safeUpdate() { try { root?.let { wm.updateViewLayout(it, lp) } } catch (e: Exception) { } }

    private var downRawX = 0f; private var downRawY = 0f
    private var startX = 0; private var startY = 0
    private var moved = false
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop }

    private val touch = View.OnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX; downRawY = e.rawY; startX = lp.x; startY = lp.y; moved = false
                fall?.cancel()
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downRawX; val dy = e.rawY - downRawY
                if (!moved && hypot(dx, dy) > slop) { moved = true; PetCore.onDragStart() }
                if (moved) {
                    val nx = (startX + dx).roundToInt()
                    lp.x = nx.coerceIn(-extra, screenW - winW + extra)
                    lp.y = (startY + dy).roundToInt().coerceIn(0, groundY())
                    val range = (screenW - winW + 2 * extra).coerceAtLeast(1)
                    val np = ((lp.x + extra).toFloat() / range).coerceIn(0f, 1f)
                    if (np != PetCore.posX) PetCore.facing = if (np > PetCore.posX) 1 else -1
                    PetCore.posX = np
                    safeUpdate()
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (moved) { PetCore.onDragEnd(); startFall() }
                else { v.performClick(); PetCore.poke(); showControls() }
                true
            }
            else -> false
        }
    }

    private fun startFall() {
        fall?.cancel()
        val to = groundY()
        if (lp.y >= to) { lp.y = to; safeUpdate(); return }
        fall = ValueAnimator.ofInt(lp.y, to).apply {
            duration = 450
            interpolator = AccelerateInterpolator()
            addUpdateListener { lp.y = it.animatedValue as Int; safeUpdate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { PetCore.onLanded() }
            })
            start()
        }
    }

    // ------------------------------------------------------------------ controles
    private fun buildControls(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun btn(label: String, action: () -> Unit): TextView = TextView(this).apply {
            text = label; textSize = 16f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xE6FFFFFF.toInt()) }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { topMargin = dp(4) }
            setOnClickListener { action(); showControls() }
        }
        col.addView(btn("🎤") { micTap() })
        col.addView(btn("🙈") { hide(5) })
        col.addView(btn("✖") { PetCore.prefs.overlayOn = false; stopSelf() })
        return col
    }

    private fun showControls() {
        controls?.visibility = View.VISIBLE
        h.removeCallbacks(hideControlsRun)
        h.postDelayed(hideControlsRun, 4000)
    }

    private fun micTap() {
        if (PetCore.hasMic()) PetCore.toggleListening()
        else startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("ask_mic", true))
    }

    private fun hide(minutes: Int) {
        hidden = true
        root?.visibility = View.GONE
        h.removeCallbacks(showRun)
        h.postDelayed(showRun, minutes * 60_000L)
        updateNotif()
    }

    private fun show() {
        hidden = false
        h.removeCallbacks(showRun)
        root?.visibility = View.VISIBLE
        stick?.invalidate()
        updateNotif()
    }

    // ------------------------------------------------------------------ eventos del sistema
    private val rcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { PetCore.paused = true; PetCore.save() }
                Intent.ACTION_USER_PRESENT -> { PetCore.paused = false; stick?.invalidate(); PetCore.onUnlock() }
                Intent.ACTION_SCREEN_ON -> {
                    val km = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
                    if (!km.isKeyguardLocked) { PetCore.paused = false; stick?.invalidate() }
                }
                Intent.ACTION_POWER_CONNECTED -> PetCore.onDeviceEvent("power")
                Intent.ACTION_BATTERY_LOW -> PetCore.onDeviceEvent("lowbat")
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) {
            val (sw, sh) = screenSize()
            screenW = sw; screenH = sh
            lp.y = groundY()
            safeUpdate()
        }
    }

    // ------------------------------------------------------------------ notificación
    private fun buildNotification(): Notification {
        fun svc(a: String, req: Int) = PendingIntent.getService(
            this, req, Intent(this, OverlayService::class.java).setAction(a),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = (if (hidden) "Sticky está escondido" else "Sticky anda por tu pantalla") +
            (if (PetCore.listening) " · 🎙 escuchando" else "")
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(PetCore.memory.petName)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, if (hidden) "Mostrar" else "Esconder", svc(if (hidden) A_SHOW else A_HIDE, 1))
            .addAction(0, "Cerrar", svc(A_STOP, 2))
            .build()
    }

    private fun updateNotif() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ID, buildNotification())
    }

    override fun onDestroy() {
        running = false
        fall?.cancel()
        h.removeCallbacksAndMessages(null)
        if (receiversOn) { try { unregisterReceiver(rcv) } catch (e: Exception) { }; receiversOn = false }
        PetCore.listeningObservers.remove(listenObs)
        PetCore.hideRequest = null
        PetCore.paused = false
        if (PetCore.listening) PetCore.voice.stopListening()
        PetCore.save()
        root?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        root = null
        super.onDestroy()
    }
}
