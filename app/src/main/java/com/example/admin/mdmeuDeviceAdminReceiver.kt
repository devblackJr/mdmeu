package com.example.admin

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.example.core.MdmeuStore
import com.example.core.PolicyManager
import com.example.core.ReportWorker
import com.example.core.TimeLimitWorker

@Suppress("ClassName")
open class mdmeuDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        MdmeuStore.ensureInitialized(context)
        MdmeuStore.addAudit(context, "Admin", "Administrador de dispositivo habilitado", true)
        MdmeuStore.refreshDeviceStatus(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        MdmeuStore.ensureInitialized(context)
        MdmeuStore.addAudit(context, "Admin", "Administrador de dispositivo deshabilitado", false)
        MdmeuStore.refreshDeviceStatus(context)
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        MdmeuStore.ensureInitialized(context)
        val policy = PolicyManager(context)
        policy.enableAdbAlwaysActive(true)
        policy.applyBaseline()
        ReportWorker.schedule(context)
        TimeLimitWorker.schedule(context)
        MdmeuStore.addAudit(context, "Aprovisionamiento", "Aprovisionamiento QR Device Owner completado (ADB activo siempre)", true)
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        super.onLockTaskModeEntering(context, intent, pkg)
        MdmeuStore.ensureInitialized(context)
        MdmeuStore.addAudit(context, "Quiosco", "Modo LockTask iniciado para $pkg", true)
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        super.onLockTaskModeExiting(context, intent)
        MdmeuStore.ensureInitialized(context)
        MdmeuStore.addAudit(context, "Quiosco", "Modo LockTask finalizado", true)
    }
}
