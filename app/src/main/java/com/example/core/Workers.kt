package com.example.core

import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.sync.DeviceSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object ReportWorker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var periodicJob: Job? = null

    fun schedule(context: Context) {
        val appCtx = context.applicationContext
        if (periodicJob?.isActive == true) return
        periodicJob = scope.launch {
            while (isActive) {
                runNow(appCtx)
                delay(15 * 60 * 1000L)
            }
        }
        startSyncServiceSafely(appCtx)
    }

    fun runNow(context: Context) {
        val appCtx = context.applicationContext
        MdmeuStore.ensureInitialized(appCtx)
        MdmeuStore.recordSyncHeartbeat(appCtx)
        val snapshot = MdmeuStore.state.value
        val blockedCount = snapshot.managedApps.count { it.isBlocked }
        MdmeuStore.addAudit(
            appCtx,
            "Reporte",
            "Estado: ${if (snapshot.isDeviceOwner) "DO" else "Preview"} · Bat ${snapshot.batteryPercent}% · ${snapshot.networkStatus} · Apps bloqueadas: $blockedCount",
            true
        )
    }

    private fun startSyncServiceSafely(context: Context) {
        val intent = Intent(context, DeviceSyncService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
            // Foreground service may be restricted in background on API 31+ until user opens app
        }
    }
}

object TimeLimitWorker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tickerJob: Job? = null

    fun schedule(context: Context) {
        val appCtx = context.applicationContext
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(60_000L)
                runNow(appCtx)
            }
        }
    }

    fun runNow(context: Context) {
        val appCtx = context.applicationContext
        MdmeuStore.ensureInitialized(appCtx)
        val state = MdmeuStore.state.value
        val activePkg = state.activeForegroundPackage
        if (activePkg.isNotBlank() && activePkg != appCtx.packageName) {
            val rule = state.managedApps.find { it.packageName == activePkg }
            if (rule != null && rule.dailyLimitMinutes > 0) {
                MdmeuStore.incrementAppUsageMinutes(appCtx, activePkg, 1)
                val updated = MdmeuStore.state.value.managedApps.find { it.packageName == activePkg }
                if (updated != null && updated.usedMinutesToday >= updated.dailyLimitMinutes && !updated.isBlocked) {
                    MdmeuStore.toggleAppBlocked(appCtx, activePkg, true)
                    PolicyManager(appCtx).syncPackagePolicies()
                    MdmeuStore.addAudit(
                        appCtx,
                        "Límite",
                        "Tiempo diario agotado para ${updated.label} (${updated.dailyLimitMinutes} min). Bloqueada.",
                        true
                    )
                }
            }
        }
    }
}
