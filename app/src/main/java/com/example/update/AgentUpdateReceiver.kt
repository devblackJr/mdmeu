package com.example.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.example.core.MdmeuStore

class AgentUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MdmeuStore.ensureInitialized(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                MdmeuStore.addAudit(context, "Actualización", "Agente mdmeu actualizado correctamente", true)
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                MdmeuStore.addAudit(context, "Actualización", "Actualización pendiente de confirmación", false)
            }
            else -> {
                MdmeuStore.addAudit(context, "Actualización", "Fallo en actualización ($status): $msg", false)
            }
        }
    }
}
