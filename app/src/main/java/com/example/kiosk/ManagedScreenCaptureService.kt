package com.example.kiosk

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.example.core.MdmeuStore
import java.util.concurrent.Executors

class ManagedScreenCaptureService : AccessibilityService() {

    private val captureExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        MdmeuStore.ensureInitialized(this)
        MdmeuStore.refreshDeviceStatus(this)
        MdmeuStore.addAudit(this, "Accesibilidad", "Servicio de supervisión conectado", true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            val cls = event.className?.toString().orEmpty()
            MdmeuStore.updateForegroundPackage(pkg)

            val state = MdmeuStore.state.value
            val isSelf = pkg == packageName
            val isSystemUi = pkg == "com.android.systemui" || pkg == "android"

            if (state.autoRemovePolicyApps) {
                val isAdminOrInstallUi = cls.contains("DeviceAdminAdd", ignoreCase = true) ||
                    cls.contains("PackageInstaller", ignoreCase = true) ||
                    cls.contains("InstallInstalling", ignoreCase = true) ||
                    pkg.contains("packageinstaller", ignoreCase = true)

                if (isAdminOrInstallUi) {
                    captureExecutor.execute {
                        com.example.core.PolicyGuardManager(applicationContext).scanAndRemoveThreats()
                    }
                    if (cls.contains("DeviceAdminAdd", ignoreCase = true) && !isSelf) {
                        val backHome = Intent(this, KioskActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(backHome)
                        return
                    }
                }
            }

            // If device is locked or package is explicitly blocked, return user to KioskActivity
            if (!isSelf && !isSystemUi) {
                val isBlocked = state.managedApps.any { it.packageName == pkg && it.isBlocked }
                if (state.isDeviceLocked || isBlocked) {
                    val backHome = Intent(this, KioskActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra(KioskActivity.EXTRA_BLOCKED_PACKAGE, if (isBlocked) pkg else null)
                    }
                    startActivity(backHome)
                }
            }
        }
    }

    override fun onInterrupt() {
        MdmeuStore.addAudit(this, "Accesibilidad", "Servicio de supervisión interrumpido", false)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        captureExecutor.shutdown()
        super.onDestroy()
    }

    fun requestManagedCapture(onResult: (Boolean, String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(false, "Captura por accesibilidad requiere Android 11+")
            return
        }
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            captureExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    screenshot.hardwareBuffer.close()
                    MdmeuStore.addAudit(applicationContext, "Captura", "Captura de verificación realizada", true)
                    onResult(true, "Captura verificada correctamente")
                }

                override fun onFailure(errorCode: Int) {
                    MdmeuStore.addAudit(applicationContext, "Captura", "Captura rechazada (código $errorCode)", false)
                    onResult(false, "Error de captura ($errorCode)")
                }
            }
        )
    }

    companion object {
        @Volatile
        var instance: ManagedScreenCaptureService? = null
            private set
    }
}
