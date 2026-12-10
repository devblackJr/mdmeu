package com.example.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.MdmeuStore
import com.example.core.PolicyManager
import com.example.core.ReportWorker
import com.example.core.TimeLimitWorker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            MdmeuStore.ensureInitialized(context)
            val policy = PolicyManager(context)
            MdmeuStore.addAudit(context, "Sistema", "Evento recibido: $action", true)
            if (policy.isOwner()) {
                policy.applyBaseline()
                ReportWorker.schedule(context)
                TimeLimitWorker.schedule(context)
            }
        }
    }
}
