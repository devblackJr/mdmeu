package com.example.core

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.sync.DeviceSyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MdmHeartbeatWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        MdmeuStore.ensureInitialized(applicationContext)
        PolicyGuardManager(applicationContext).scanAndRemoveThreats()
        val syncOk = MdmSyncEngine(applicationContext).sendHeartbeat(
            isForegroundSession = false,
            isContinuousTracking = MdmeuStore.state.value.syncServiceRunning
        )
        val hasEnrollment = EncryptedVault(applicationContext).isEnrolled()
        return if (!hasEnrollment || syncOk) {
            Result.success()
        } else {
            Result.retry()
        }
    }
}

object ReportWorker {
    private const val UNIQUE_PERIODIC_HEARTBEAT = "mdmeu_periodic_heartbeat"
    private const val UNIQUE_IMMEDIATE_HEARTBEAT = "mdmeu_immediate_heartbeat"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun schedule(context: Context) {
        val appCtx = context.applicationContext
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodicRequest = PeriodicWorkRequestBuilder<MdmHeartbeatWorker>(
            15, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        runCatching {
            WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_HEARTBEAT,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicRequest
            )
        }

        startSyncServiceSafely(appCtx)
    }

    fun runNow(context: Context) {
        val appCtx = context.applicationContext
        MdmeuStore.ensureInitialized(appCtx)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val oneTime = OneTimeWorkRequestBuilder<MdmHeartbeatWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()

        runCatching {
            WorkManager.getInstance(appCtx).enqueueUniqueWork(
                UNIQUE_IMMEDIATE_HEARTBEAT,
                ExistingWorkPolicy.REPLACE,
                oneTime
            )
        }

        scope.launch {
            MdmSyncEngine(appCtx).sendHeartbeat(
                isForegroundSession = false,
                isContinuousTracking = MdmeuStore.state.value.syncServiceRunning
            )
        }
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
            // Foreground service start may be deferred until next foreground activity on API 31+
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
