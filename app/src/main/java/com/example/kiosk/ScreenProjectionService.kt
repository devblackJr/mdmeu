package com.example.kiosk

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.core.CommandAndOfflineStore
import com.example.core.EncryptedVault
import com.example.core.MdmSyncEngine
import com.example.core.MdmeuStore
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Translucent Activity that requests MediaProjection consent when triggered by a remote
 * screenshot command without active AccessibilityService capture.
 */
class ScreenProjectionActivity : ComponentActivity() {

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val commandId = intent?.getStringExtra(EXTRA_COMMAND_ID).orEmpty()
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, ScreenProjectionService::class.java).apply {
                putExtra(ScreenProjectionService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenProjectionService.EXTRA_RESULT_DATA, result.data)
                putExtra(EXTRA_COMMAND_ID, commandId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svcIntent)
            } else {
                startService(svcIntent)
            }
        } else {
            val record = EncryptedVault(this).readEnrollment()
            if (record != null && commandId.isNotBlank()) {
                Executors.newSingleThreadExecutor().execute {
                    CommandAndOfflineStore.markCommandState(applicationContext, commandId, "failed")
                    MdmSyncEngine(applicationContext).postCommandStatus(
                        record,
                        commandId,
                        "failed",
                        "Captura MediaProjection rechazada por el usuario",
                        includeLocation = false
                    )
                }
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    companion object {
        const val EXTRA_COMMAND_ID = "extra_command_id"
    }
}

class ScreenProjectionService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val ioExecutor = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val commandId = intent?.getStringExtra(ScreenProjectionActivity.EXTRA_COMMAND_ID).orEmpty()

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mediaProj = mgr.getMediaProjection(resultCode, resultData)
        projection = mediaProj

        if (mediaProj == null) {
            reportResult(commandId, false, "MediaProjection no disponible")
            stopSelf()
            return START_NOT_STICKY
        }

        val dm = resources.displayMetrics
        val width = dm.widthPixels.coerceAtLeast(480)
        val height = dm.heightPixels.coerceAtLeast(800)
        val density = dm.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val handler = Handler(Looper.getMainLooper())
        mediaProj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                cleanupResources()
            }
        }, handler)

        virtualDisplay = mediaProj.createVirtualDisplay(
            "mdmeu_screenshot",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        handler.postDelayed({
            captureFrame(reader, width, height, commandId)
        }, 300L)

        return START_NOT_STICKY
    }

    private fun captureFrame(reader: ImageReader, width: Int, height: Int, commandId: String) {
        ioExecutor.execute {
            var success = false
            var errorMsg: String? = null
            try {
                val image = reader.acquireLatestImage()
                if (image == null) {
                    errorMsg = "No se pudo capturar el frame de pantalla"
                } else {
                    image.use { img ->
                        val plane = img.planes[0]
                        val buffer = plane.buffer
                        val pixelStride = plane.pixelStride
                        val rowStride = plane.rowStride
                        val rowPadding = rowStride - pixelStride * width
                        val bitmap = Bitmap.createBitmap(
                            width + rowPadding / pixelStride,
                            height,
                            Bitmap.Config.ARGB_8888
                        )
                        bitmap.copyPixelsFromBuffer(buffer)
                        val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                        val outFile = File(cacheDir, "last_screen_capture.png")
                        FileOutputStream(outFile).use { fos ->
                            cropped.compress(Bitmap.CompressFormat.PNG, 90, fos)
                        }
                        bitmap.recycle()
                        cropped.recycle()
                        success = true
                    }
                }
            } catch (e: Exception) {
                errorMsg = e.message ?: "Error procesando screenshot"
            } finally {
                reportResult(commandId, success, errorMsg)
                Handler(Looper.getMainLooper()).post {
                    cleanupResources()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun reportResult(commandId: String, ok: Boolean, error: String?) {
        MdmeuStore.addAudit(
            applicationContext,
            "Captura",
            if (ok) "Captura MediaProjection completada" else "Captura fallida: ${error ?: "error"}",
            ok
        )
        if (commandId.isNotBlank()) {
            val record = EncryptedVault(applicationContext).readEnrollment()
            if (record != null) {
                val status = if (ok) "applied" else "failed"
                CommandAndOfflineStore.markCommandState(applicationContext, commandId, status)
                MdmSyncEngine(applicationContext).postCommandStatus(
                    record = record,
                    commandId = commandId,
                    status = status,
                    error = error,
                    includeLocation = false
                )
            }
        }
    }

    private fun startForegroundCompat() {
        val channelId = "mdmeu_projection_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Captura gestionada MDMEU",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("MDMEU")
            .setContentText("Verificando pantalla gestionada…")
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(4199, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(4199, notif)
        }
    }

    private fun cleanupResources() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
    }

    override fun onDestroy() {
        cleanupResources()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
    }
}
