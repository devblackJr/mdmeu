package com.example.core

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import com.mdmeu.agent.admin.mdmeuDeviceAdminReceiver
import com.example.kiosk.ManagedScreenCaptureService

class PolicyManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val dpm: DevicePolicyManager? =
        appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    private val userManager: UserManager? =
        appContext.getSystemService(Context.USER_SERVICE) as? UserManager

    val adminComponent: ComponentName =
        ComponentName(appContext, mdmeuDeviceAdminReceiver::class.java)

    fun isOwner(): Boolean =
        dpm?.isDeviceOwnerApp(appContext.packageName) == true

    fun isProfileOwner(): Boolean =
        dpm?.isProfileOwnerApp(appContext.packageName) == true

    fun isAdminActive(): Boolean =
        dpm?.isAdminActive(adminComponent) == true

    fun isAnyDeviceLocked(): Boolean =
        MdmeuStore.isDeviceLocked(appContext)

    fun adbProvisionCommand(): String =
        "adb shell dpm set-device-owner ${appContext.packageName}/${mdmeuDeviceAdminReceiver::class.java.name}"

    fun applyBaseline(): Boolean {
        val manager = dpm ?: return false
        if (!isOwner()) {
            MdmeuStore.addAudit(
                appContext,
                "Política",
                "Equipo no aprovisionado: Device Owner pendiente.",
                isSuccess = false
            )
            return false
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                manager.setPermissionPolicy(
                    adminComponent,
                    DevicePolicyManager.PERMISSION_POLICY_AUTO_GRANT
                )
            }

            // Reapply saved restrictions (skip DISALLOW_DEBUGGING_FEATURES if ADB always active)
            val adbAlwaysActive = MdmeuStore.isAdbAlwaysActive(appContext)
            val state = MdmeuStore.state.value
            state.restrictions.forEach { restriction ->
                if (restriction.enabled && !(adbAlwaysActive && restriction.key == UserManager.DISALLOW_DEBUGGING_FEATURES)) {
                    manager.addUserRestriction(adminComponent, restriction.key)
                }
            }

            if (adbAlwaysActive) {
                enforceAdbAlwaysActiveIfEnabled()
            }

            val savedVpnPkg = MdmeuStore.getAlwaysOnVpnPackage(appContext)
            if (savedVpnPkg.isNotBlank()) {
                applyAlwaysOnVpn(savedVpnPkg, MdmeuStore.isAlwaysOnVpnLockdown(appContext))
            }

            // Configure LockTask allowlist & Blacklist (Suspend + Hide)
            syncPackagePolicies()

            // Remove unauthorized non-system installer / policy apps automatically
            PolicyGuardManager(appContext).scanAndRemoveThreats()

            MdmeuStore.addAudit(appContext, "Política", "Política base Device Owner aplicada correctamente", true)
            MdmeuStore.refreshAll(appContext)
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Política", "Error aplicando política base: ${se.message}", false)
            false
        }
    }

    /**
     * Configures ADB debugging to stay always active (triggered by QR provisioning/enrollment).
     */
    fun enableAdbAlwaysActive(enabled: Boolean = true): Boolean {
        MdmeuStore.saveAdbAlwaysActive(appContext, enabled)
        if (enabled) {
            MdmeuStore.saveRestrictionState(appContext, UserManager.DISALLOW_DEBUGGING_FEATURES, false)
        }
        val manager = dpm ?: return false
        if (!isOwner()) {
            MdmeuStore.addAudit(
                appContext,
                "ADB",
                if (enabled) "ADB activo siempre guardado (pendiente Device Owner)"
                else "ADB activo siempre deshabilitado",
                true
            )
            return false
        }
        return if (enabled) {
            enforceAdbAlwaysActiveIfEnabled()
        } else {
            MdmeuStore.addAudit(appContext, "ADB", "Preferencia ADB activo siempre desactivada", true)
            true
        }
    }

    private fun enforceAdbAlwaysActiveIfEnabled(): Boolean {
        val manager = dpm ?: return false
        if (!isOwner()) return false
        return try {
            manager.clearUserRestriction(adminComponent, UserManager.DISALLOW_DEBUGGING_FEATURES)
            manager.setGlobalSetting(adminComponent, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, "1")
            manager.setGlobalSetting(adminComponent, Settings.Global.ADB_ENABLED, "1")
            MdmeuStore.addAudit(appContext, "ADB", "ADB configurado activo siempre (Enrolamiento QR)", true)
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "ADB", "No se pudo forzar ADB activo: ${se.message}", false)
            false
        }
    }

    fun hasUserRestriction(restrictionKey: String): Boolean {
        return try {
            userManager?.hasUserRestriction(restrictionKey) == true
        } catch (_: SecurityException) {
            false
        }
    }

    fun setUserRestriction(restrictionKey: String, enabled: Boolean): Boolean {
        MdmeuStore.saveRestrictionState(appContext, restrictionKey, enabled)
        val manager = dpm ?: return false
        if (!isOwner()) {
            MdmeuStore.addAudit(
                appContext,
                "Restricción",
                "Preferencia guardada ($restrictionKey = $enabled). Requiere Device Owner para aplicar a nivel sistema.",
                false
            )
            return false
        }

        return try {
            if (enabled) {
                manager.addUserRestriction(adminComponent, restrictionKey)
            } else {
                manager.clearUserRestriction(adminComponent, restrictionKey)
            }
            MdmeuStore.addAudit(
                appContext,
                "Restricción",
                "${if (enabled) "Activada" else "Desactivada"}: $restrictionKey",
                true
            )
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Restricción", "No se pudo aplicar $restrictionKey: ${se.message}", false)
            false
        }
    }

    fun isCameraDisabledByPolicy(): Boolean {
        val manager = dpm ?: return false
        return try {
            manager.getCameraDisabled(adminComponent)
        } catch (_: SecurityException) {
            false
        }
    }

    fun setCameraDisabled(disabled: Boolean): Boolean {
        MdmeuStore.saveCameraDisabled(appContext, disabled)
        val manager = dpm ?: return false
        if (!isOwner() && !isAdminActive()) return false
        return try {
            manager.setCameraDisabled(adminComponent, disabled)
            MdmeuStore.addAudit(
                appContext,
                "Hardware",
                if (disabled) "Cámara deshabilitada por política" else "Cámara habilitada",
                true
            )
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Hardware", "Error cámara: ${se.message}", false)
            false
        }
    }

    fun isScreenCaptureDisabledByPolicy(): Boolean {
        val manager = dpm ?: return false
        return try {
            manager.getScreenCaptureDisabled(adminComponent)
        } catch (_: SecurityException) {
            false
        }
    }

    fun setScreenCaptureDisabled(disabled: Boolean): Boolean {
        MdmeuStore.saveScreenCaptureDisabled(appContext, disabled)
        val manager = dpm ?: return false
        if (!isOwner() && !isAdminActive()) return false
        return try {
            manager.setScreenCaptureDisabled(adminComponent, disabled)
            MdmeuStore.addAudit(
                appContext,
                "Seguridad",
                if (disabled) "Capturas de pantalla bloqueadas globalmente" else "Capturas de pantalla permitidas",
                true
            )
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Seguridad", "Error capturas: ${se.message}", false)
            false
        }
    }

    fun readSystemPrivateDns(): Pair<PrivateDnsMode, String> {
        val manager = dpm ?: return PrivateDnsMode.OPPORTUNISTIC to ""
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isOwner()) {
            return PrivateDnsMode.OPPORTUNISTIC to ""
        }
        return try {
            val mode = manager.getGlobalPrivateDnsMode(adminComponent)
            val host = manager.getGlobalPrivateDnsHost(adminComponent) ?: ""
            if (mode == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME) {
                PrivateDnsMode.SPECIFIED_HOST to host
            } else {
                PrivateDnsMode.OPPORTUNISTIC to ""
            }
        } catch (_: SecurityException) {
            PrivateDnsMode.OPPORTUNISTIC to ""
        }
    }

    /**
     * Applies Private DNS (DNS-over-TLS) policy. Must be called from a background thread (Dispatchers.IO)
     * because setGlobalPrivateDnsModeSpecifiedHost performs a TLS probe.
     */
    fun applyPrivateDns(mode: PrivateDnsMode, rawHost: String): Pair<Boolean, String> {
        val cleanHost = rawHost.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .lowercase()

        if (mode == PrivateDnsMode.SPECIFIED_HOST && !isValidHostname(cleanHost)) {
            return false to "Hostname inválido. Usa un dominio DoT válido (ej. dns.quad9.net)."
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val msg = "DNS Privado vía DevicePolicyManager requiere Android 10 (API 29) o superior."
            MdmeuStore.savePrivateDnsConfig(appContext, mode, cleanHost, "No soportado (< Android 10)")
            MdmeuStore.addAudit(appContext, "DNS Privado", msg, false)
            return false to msg
        }

        val manager = dpm
        if (manager == null || !isOwner()) {
            val statusLabel = if (mode == PrivateDnsMode.SPECIFIED_HOST) {
                "Guardado localmente: $cleanHost"
            } else {
                "Guardado localmente: Automático"
            }
            MdmeuStore.savePrivateDnsConfig(appContext, mode, cleanHost, statusLabel)
            MdmeuStore.addAudit(
                appContext,
                "DNS Privado",
                "$statusLabel — requiere Device Owner para forzar en red del sistema.",
                false
            )
            return false to "Configuración guardada localmente. Activa Device Owner para aplicarla al sistema."
        }

        return try {
            val result = if (mode == PrivateDnsMode.SPECIFIED_HOST) {
                manager.setGlobalPrivateDnsModeSpecifiedHost(adminComponent, cleanHost)
            } else {
                manager.setGlobalPrivateDnsModeOpportunistic(adminComponent)
            }

            when (result) {
                DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR -> {
                    val statusLabel = if (mode == PrivateDnsMode.SPECIFIED_HOST) {
                        "Activo (DoT): $cleanHost"
                    } else {
                        "Automático (DoT oportunista)"
                    }
                    MdmeuStore.savePrivateDnsConfig(appContext, mode, cleanHost, statusLabel)
                    MdmeuStore.addAudit(appContext, "DNS Privado", "Aplicado correctamente: $statusLabel", true)
                    true to "DNS Privado aplicado: $statusLabel"
                }
                DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> {
                    val err = "El servidor '$cleanHost' no respondió a DNS-over-TLS (puerto 853)."
                    MdmeuStore.addAudit(appContext, "DNS Privado", err, false)
                    false to err
                }
                else -> {
                    val err = "No se pudo aplicar DNS Privado (código $result)."
                    MdmeuStore.addAudit(appContext, "DNS Privado", err, false)
                    false to err
                }
            }
        } catch (e: Exception) {
            val err = "Error aplicando DNS Privado: ${e.message}"
            MdmeuStore.addAudit(appContext, "DNS Privado", err, false)
            false to err
        }
    }

    private fun isValidHostname(host: String): Boolean {
        if (host.isBlank() || host.length > 253 || !host.contains('.')) return false
        val regex = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
        return regex.matches(host)
    }

    fun syncPackagePolicies(): Boolean {
        val manager = dpm ?: return false
        if (!isOwner()) return false
        return try {
            val allowed = MdmeuStore.getAllowedPackagesSet(appContext).toTypedArray()
            manager.setLockTaskPackages(adminComponent, allowed)

            val allManaged = MdmeuStore.state.value.managedApps.map { it.packageName }.toMutableSet()
            allManaged.addAll(MdmeuStore.getManualBlacklistSet(appContext))
            allManaged.remove(appContext.packageName)

            val hidden = MdmeuStore.getHiddenPackagesSet(appContext)
            val blocked = MdmeuStore.getBlockedPackagesSet(appContext)

            // Apply Hide/Unhide
            allManaged.forEach { pkg ->
                runCatching {
                    manager.setApplicationHidden(adminComponent, pkg, hidden.contains(pkg))
                }
            }

            // Apply Suspend/Unsuspend (API 24+) for non-hidden blocked packages
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val toSuspend = allManaged.filter { blocked.contains(it) && !hidden.contains(it) }.toTypedArray()
                val toUnsuspend = allManaged.filter { !blocked.contains(it) }.toTypedArray()
                if (toSuspend.isNotEmpty()) {
                    manager.setPackagesSuspended(adminComponent, toSuspend, true)
                }
                if (toUnsuspend.isNotEmpty()) {
                    manager.setPackagesSuspended(adminComponent, toUnsuspend, false)
                }
            }
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Apps", "Error sincronizando paquetes: ${se.message}", false)
            false
        }
    }

    fun lockDeviceNow(reason: String) {
        MdmeuStore.setDeviceLocked(appContext, true, reason)
        if (isOwner() || isAdminActive()) {
            try {
                dpm?.lockNow()
            } catch (_: SecurityException) {
            }
        }
    }

    fun unlockDevice() {
        MdmeuStore.setDeviceLocked(appContext, false, "")
    }

    fun setKioskMode(activity: Activity?, enabled: Boolean): Boolean {
        MdmeuStore.setKioskModeEnabled(appContext, enabled)
        if (!isOwner()) return false
        return try {
            val allowed = MdmeuStore.getAllowedPackagesSet(appContext).toTypedArray()
            dpm?.setLockTaskPackages(adminComponent, allowed)
            if (activity != null) {
                if (enabled && dpm?.isLockTaskPermitted(appContext.packageName) == true) {
                    activity.startLockTask()
                } else if (!enabled) {
                    runCatching { activity.stopLockTask() }
                }
            }
            true
        } catch (se: SecurityException) {
            MdmeuStore.addAudit(appContext, "Quiosco", "No se pudo cambiar LockTask: ${se.message}", false)
            false
        }
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val expected = ComponentName(appContext, ManagedScreenCaptureService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun isVpnTransportActive(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun applyAlwaysOnVpn(rawPackageName: String, lockdown: Boolean): Pair<Boolean, String> {
        val cleanPkg = rawPackageName.trim()
        MdmeuStore.saveAlwaysOnVpn(appContext, cleanPkg, lockdown)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false to "VPN Always-On requiere Android 7.0 o superior."
        }
        val manager = dpm
        if (manager == null || !isOwner()) {
            val msg = if (cleanPkg.isBlank()) {
                "Configuración Always-On VPN limpiada."
            } else {
                "Paquete VPN '$cleanPkg' guardado. Conéctate desde Ajustes de VPN o aprovisiona Device Owner."
            }
            MdmeuStore.addAudit(appContext, "VPN", msg, true)
            return false to msg
        }

        return try {
            manager.setAlwaysOnVpnPackage(adminComponent, cleanPkg.ifBlank { null }, lockdown)
            val msg = if (cleanPkg.isBlank()) {
                "Always-On VPN desactivada en Device Owner."
            } else {
                "Always-On VPN aplicada a '$cleanPkg'${if (lockdown) " (lockdown)" else ""}."
            }
            MdmeuStore.addAudit(appContext, "VPN", msg, true)
            true to msg
        } catch (e: Exception) {
            val err = "No se pudo fijar Always-On VPN: ${e.message ?: "paquete no compatible"}"
            MdmeuStore.addAudit(appContext, "VPN", err, false)
            false to err
        }
    }

    fun readNetworkSummary(): String {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "Desconocida"
        val network = cm.activeNetwork ?: return "Sin conexión"
        val caps = cm.getNetworkCapabilities(network) ?: return "Sin conexión"
        val base = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi‑Fi conectada"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos móviles"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Conectado"
        }
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "$base · VPN" else base
    }
}
