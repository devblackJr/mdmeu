package com.example.library

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.example.core.MdmeuStore

class LibraryInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MdmeuStore.ensureInitialized(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) ?: "paquete"
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        if (status == PackageInstaller.STATUS_SUCCESS) {
            MdmeuStore.reloadInstalledApps(context)
            MdmeuStore.addAudit(context, "Catálogo", "Instalación gestionada completada: $pkg", true)
        } else {
            MdmeuStore.addAudit(context, "Catálogo", "Error instalando $pkg ($status): $msg", false)
        }
    }
}
