package com.sticky.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Base64
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream

/** Captura puntual iniciada por el usuario. No mantiene una grabación continua. */
class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_RESULT = "com.sticky.ai.SCREEN_CAPTURE_RESULT"
        const val EXTRA_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        const val EXTRA_IMAGE = "jpeg_base64"
        const val EXTRA_ERROR = "error"
        private const val CHANNEL = "sticky_screen_capture"
    }
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(com.sticky.ai.R.drawable.ic_stat)
            .setContentTitle("Sticky está mirando tu pantalla")
            .setContentText("Captura única solicitada por vos")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(21, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(21, notification)

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = readProjectionIntent(intent)
        if (data == null) { finishWithError("No llegó el permiso de captura."); return START_NOT_STICKY }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    cleanup()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }, main)
            captureOnce()
        } catch (e: Exception) { finishWithError("No pude iniciar la captura: ${e.message ?: "error"}") }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun readProjectionIntent(intent: Intent?): Intent? = if (Build.VERSION.SDK_INT >= 33)
        intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java) else intent?.getParcelableExtra(EXTRA_DATA)

    private fun captureOnce() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            DisplayMetrics().apply { widthPixels = b.width(); heightPixels = b.height(); densityDpi = resources.displayMetrics.densityDpi }
        } else DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }
        val width = metrics.widthPixels.coerceAtMost(1440)
        val scale = width.toFloat() / metrics.widthPixels
        val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
        val density = metrics.densityDpi
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        display = projection?.createVirtualDisplay("StickyOneShot", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader?.surface, null, main)
        main.postDelayed({ readImage(width, height) }, 3500)
    }

    private fun readImage(width: Int, height: Int) {
        try {
            val image = reader?.acquireLatestImage() ?: run { finishWithError("No pude obtener la imagen de pantalla."); return }
            image.use {
                val plane = it.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val full = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(full, 0, 0, width, height)
                val scaled = Bitmap.createScaledBitmap(cropped, (width * 0.75f).toInt().coerceAtLeast(1), (height * 0.75f).toInt().coerceAtLeast(1), true)
                val bytes = ByteArrayOutputStream().use { out -> scaled.compress(Bitmap.CompressFormat.JPEG, 58, out); out.toByteArray() }
                full.recycle(); cropped.recycle(); scaled.recycle()
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                sendBroadcast(Intent(ACTION_RESULT).setPackage(packageName).putExtra(EXTRA_IMAGE, encoded))
            }
        } catch (e: Exception) { finishWithError("Falló la captura: ${e.message ?: "error"}") }
        stopProjection()
    }

    private fun finishWithError(message: String) {
        sendBroadcast(Intent(ACTION_RESULT).setPackage(packageName).putExtra(EXTRA_ERROR, message))
        stopProjection()
    }

    private fun stopProjection() {
        try { projection?.stop() } catch (_: Exception) { }
        cleanup()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun cleanup() {
        try { display?.release() } catch (_: Exception) { }
        try { reader?.close() } catch (_: Exception) { }
        display = null; reader = null; projection = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Captura puntual de pantalla", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }
}
