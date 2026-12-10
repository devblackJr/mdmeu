package com.example.core

import android.Manifest
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.mdmeu.agent.admin.mdmeuDeviceAdminReceiver

/**
 * Monitors installed packages and automatically uninstalls (via Device Owner PackageInstaller)
 * any non-system app that attempts to install packages or configure/hijack device policies.
 */
class PolicyGuardManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val pm: PackageManager = appContext.packageManager
    private val dpm: DevicePolicyManager? =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager

    fun scanAndRemoveThreats(): Int {
        if (!MdmeuStore.isAutoRemovePolicyAppsEnabled(appContext)) return 0

        val policy = PolicyManager(appContext)
        val activeAdminPackages = runCatching {
            dpm?.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
        }.getOrDefault(emptySet())

        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS
        val installedPackages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to query installed packages", e)
            return 0
        }

        var removedCount = 0
        for (pkgInfo in installedPackages) {
            val pkg = pkgInfo.packageName ?: continue
            if (pkg == appContext.packageName) continue
            val appInfo = pkgInfo.applicationInfo ?: continue
            if (isSystemPackage(appInfo)) continue

            val threatReason = detectThreatReason(pkgInfo, activeAdminPackages)
            if (threatReason != null) {
                handleDetectedApp(pkg, threatReason, policy)
                removedCount++
            }
        }
        return removedCount
    }

    fun inspectAndEnforcePackage(packageName: String): Boolean {
        if (!MdmeuStore.isAutoRemovePolicyAppsEnabled(appContext)) return false
        if (packageName.isBlank() || packageName == appContext.packageName) return false

        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS
        val pkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
        } catch (_: Exception) {
            return false
        }

        val appInfo = pkgInfo.applicationInfo ?: return false
        if (isSystemPackage(appInfo)) return false

        val activeAdminPackages = runCatching {
            dpm?.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
        }.getOrDefault(emptySet())

        val threatReason = detectThreatReason(pkgInfo, activeAdminPackages) ?: return false
        handleDetectedApp(packageName, threatReason, PolicyManager(appContext))
        return true
    }

    private fun isSystemPackage(appInfo: ApplicationInfo): Boolean {
        val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSys = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        return isSys || isUpdatedSys
    }

    private fun detectThreatReason(
        pkgInfo: PackageInfo,
        activeAdminPackages: Set<String>
    ): String? {
        val pkg = pkgInfo.packageName
        if (activeAdminPackages.contains(pkg)) {
            return "Administrador de dispositivo activo no autorizado"
        }

        val hasDeviceAdminReceiver = pkgInfo.receivers?.any {
            it.permission == Manifest.permission.BIND_DEVICE_ADMIN
        } == true
        if (hasDeviceAdminReceiver) {
            return "Controlador de políticas (DeviceAdminReceiver)"
        }

        val requested = pkgInfo.requestedPermissions ?: emptyArray()
        for (perm in requested) {
            if (perm == Manifest.permission.BIND_DEVICE_ADMIN ||
                perm == "android.permission.MANAGE_DEVICE_ADMINS" ||
                perm == Manifest.permission.WRITE_SECURE_SETTINGS ||
                perm.startsWith("android.permission.MANAGE_DEVICE_POLICY_")
            ) {
                return "Permiso de configuración de políticas ($perm)"
            }
            if (perm == Manifest.permission.REQUEST_INSTALL_PACKAGES ||
                perm == "android.permission.INSTALL_PACKAGES"
            ) {
                return "Permiso de instalación de aplicaciones ($perm)"
            }
        }
        return null
    }

    private fun handleDetectedApp(pkg: String, reason: String, policy: PolicyManager) {
        if (!policy.isOwner()) {
            MdmeuStore.addManualBlacklistPackage(appContext, pkg)
            MdmeuStore.addAudit(
                appContext,
                "Guardia",
                "Detectada app bloqueada ($pkg: $reason). Requiere Device Owner para desinstalar.",
                false
            )
            return
        }

        try {
            val admin = policy.adminComponent
            // Ensure uninstall isn't blocked and suspend execution while uninstall completes
            runCatching { dpm?.setUninstallBlocked(admin, pkg, false) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { dpm?.setPackagesSuspended(admin, arrayOf(pkg), true) }
            }

            val callbackIntent = Intent(appContext, PolicyGuardUninstallReceiver::class.java).apply {
                putExtra(EXTRA_REASON, reason)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

            val sender = PendingIntent.getBroadcast(
                appContext,
                pkg.hashCode(),
                callbackIntent,
                pendingFlags
            ).intentSender

            pm.packageInstaller.uninstall(pkg, sender)
            MdmeuStore.addAudit(
                appContext,
                "Guardia",
                "Eliminación automática ejecutada para $pkg · Motivo: $reason",
                true
            )
        } catch (e: Exception) {
            MdmeuStore.addAudit(
                appContext,
                "Guardia",
                "No se pudo eliminar $pkg: ${e.message ?: "error"}",
                false
            )
        }
    }

    companion object {
        private const val TAG = "PolicyGuardManager"
        const val EXTRA_REASON = "extra_guard_reason"
    }
}

class PolicyGuardPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_PACKAGE_ADDED || action == Intent.ACTION_PACKAGE_REPLACED) {
            val pkg = intent.data?.schemeSpecificPart ?: return
            MdmeuStore.ensureInitialized(context)
            PolicyGuardManager(context).inspectAndEnforcePackage(pkg)
            MdmeuStore.reloadInstalledApps(context)
        }
    }
}

class PolicyGuardUninstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MdmeuStore.ensureInitialized(context)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) ?: "app"
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        if (status == PackageInstaller.STATUS_SUCCESS) {
            MdmeuStore.reloadInstalledApps(context)
            MdmeuStore.addAudit(
                context,
                "Guardia",
                "App eliminada silenciosamente del dispositivo: $pkg",
                true
            )
        } else {
            MdmeuStore.addAudit(
                context,
                "Guardia",
                "Fallo al desinstalar $pkg (código $status): $msg",
                false
            )
        }
    }
}
