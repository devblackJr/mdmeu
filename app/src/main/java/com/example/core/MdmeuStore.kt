package com.example.core

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.UserManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

enum class BlacklistAction {
    NONE,
    SUSPEND,
    HIDE
}

enum class PrivateDnsMode {
    OPPORTUNISTIC,
    SPECIFIED_HOST
}

data class ManagedAppRule(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isAllowedInKiosk: Boolean,
    val isBlocked: Boolean,
    val blacklistAction: BlacklistAction = if (isBlocked) BlacklistAction.SUSPEND else BlacklistAction.NONE,
    val dailyLimitMinutes: Int,
    val usedMinutesToday: Int
)

enum class ExtensionStatus { PENDING, APPROVED, DENIED }

data class TimeExtensionRequest(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val requestedMinutes: Int,
    val reason: String,
    val status: ExtensionStatus,
    val timestampMs: Long
)

data class AuditEvent(
    val id: String,
    val category: String,
    val message: String,
    val timestampMs: Long,
    val isSuccess: Boolean = true
)

data class RestrictionItem(
    val key: String,
    val title: String,
    val description: String,
    val enabled: Boolean
)

data class MdmeuUiState(
    val isDeviceOwner: Boolean = false,
    val isProfileOwner: Boolean = false,
    val isAdminActive: Boolean = false,
    val isDeviceLocked: Boolean = false,
    val lockReason: String = "",
    val kioskModeEnabled: Boolean = false,
    val cameraDisabled: Boolean = false,
    val screenCaptureDisabled: Boolean = false,
    val privateDnsMode: PrivateDnsMode = PrivateDnsMode.OPPORTUNISTIC,
    val privateDnsHost: String = "",
    val privateDnsStatusText: String = "Automático (DoT oportunista)",
    val syncServiceRunning: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val lastSyncMs: Long = 0L,
    val batteryPercent: Int = 100,
    val networkStatus: String = "Sin comprobar",
    val activeForegroundPackage: String = "",
    val restrictions: List<RestrictionItem> = emptyList(),
    val managedApps: List<ManagedAppRule> = emptyList(),
    val manualBlacklistPackages: List<String> = emptyList(),
    val extensionRequests: List<TimeExtensionRequest> = emptyList(),
    val auditLogs: List<AuditEvent> = emptyList(),
    val pinConfigured: Boolean = false,
    val enrollment: EnrolledDeviceRecord? = null,
    val adbAlwaysActive: Boolean = false,
    val vpnActive: Boolean = false,
    val alwaysOnVpnPackage: String = "",
    val alwaysOnVpnLockdown: Boolean = false,
    val autoRemovePolicyApps: Boolean = true
)

object MdmeuStore {
    private const val PREFS_NAME = "mdmeu_policy_store"
    private const val KEY_DEVICE_LOCKED = "device_locked"
    private const val KEY_LOCK_REASON = "lock_reason"
    private const val KEY_KIOSK_ENABLED = "kiosk_enabled"
    private const val KEY_CAMERA_DISABLED = "camera_disabled"
    private const val KEY_CAPTURE_DISABLED = "capture_disabled"
    private const val KEY_PRIVATE_DNS_MODE = "private_dns_mode"
    private const val KEY_PRIVATE_DNS_HOST = "private_dns_host"
    private const val KEY_PRIVATE_DNS_STATUS = "private_dns_status"
    private const val KEY_SYNC_RUNNING = "sync_running"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
    private const val KEY_BLOCKED_PACKAGES = "blocked_packages"
    private const val KEY_HIDDEN_PACKAGES = "hidden_packages"
    private const val KEY_MANUAL_BLACKLIST = "manual_blacklist_packages"
    private const val KEY_LIMITS_JSON = "app_limits_json"
    private const val KEY_USAGE_JSON = "app_usage_json"
    private const val KEY_EXTENSIONS_JSON = "extensions_json"
    private const val KEY_AUDIT_JSON = "audit_json"
    private const val KEY_RESTRICTIONS_PREFIX = "restr_"
    private const val KEY_ADB_ALWAYS_ACTIVE = "adb_always_active"
    private const val KEY_ALWAYS_ON_VPN_PKG = "always_on_vpn_pkg"
    private const val KEY_ALWAYS_ON_VPN_LOCKDOWN = "always_on_vpn_lockdown"
    private const val KEY_AUTO_REMOVE_POLICY_APPS = "auto_remove_policy_apps"

    private val _state = MutableStateFlow(MdmeuUiState())
    val state: StateFlow<MdmeuUiState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    private val restrictionCatalog: List<Triple<String, String, String>> = buildList {
        add(
            Triple(
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                "Bloquear orígenes desconocidos",
                "Impide instalar archivos APK fuera de tiendas autorizadas."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_SAFE_BOOT,
                "Bloquear Modo Seguro",
                "Evita reiniciar el dispositivo en modo seguro para eludir políticas."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_FACTORY_RESET,
                "Bloquear restablecimiento de fábrica",
                "Protege el equipo frente a borrados desde Ajustes."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_USB_FILE_TRANSFER,
                "Bloquear transferencia USB",
                "Restringe el acceso MTP/PTP al almacenamiento por cable."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_DEBUGGING_FEATURES,
                "Restringir depuración ADB",
                "Deshabilita opciones de desarrollador y depuración USB."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_CONFIG_WIFI,
                "Bloquear cambios de Wi‑Fi",
                "Impide modificar o eliminar redes Wi‑Fi configuradas."
            )
        )
        add(
            Triple(
                UserManager.DISALLOW_MODIFY_ACCOUNTS,
                "Bloquear modificación de cuentas",
                "Impide añadir o quitar cuentas del dispositivo."
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(
                Triple(
                    UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
                    "Bloquear cambios de DNS Privado",
                    "Impide al usuario desactivar o cambiar el servidor DNS en Ajustes."
                )
            )
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureInitialized(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    refreshAll(context)
                    initialized = true
                }
            }
        } else {
            refreshDeviceStatus(context)
        }
    }

    fun refreshAll(context: Context) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        val policy = PolicyManager(appCtx)
        val pinMgr = PinAuthManager(appCtx)

        val restrictions = restrictionCatalog.map { (key, title, desc) ->
            val saved = p.getBoolean(KEY_RESTRICTIONS_PREFIX + key, false)
            val effective = if (policy.isOwner()) policy.hasUserRestriction(key) else saved
            RestrictionItem(key = key, title = title, description = desc, enabled = effective)
        }

        val apps = loadManagedApps(appCtx, p)
        val manualBlacklist = (p.getStringSet(KEY_MANUAL_BLACKLIST, emptySet()) ?: emptySet()).sorted()
        val extensions = loadExtensions(p)
        val audits = loadAudits(p)
        val enrollment = EncryptedVault(appCtx).readEnrollment()

        val savedDnsMode = runCatching {
            PrivateDnsMode.valueOf(p.getString(KEY_PRIVATE_DNS_MODE, PrivateDnsMode.OPPORTUNISTIC.name)!!)
        }.getOrDefault(PrivateDnsMode.OPPORTUNISTIC)
        val savedDnsHost = p.getString(KEY_PRIVATE_DNS_HOST, "") ?: ""
        val savedDnsStatus = p.getString(KEY_PRIVATE_DNS_STATUS, null)
            ?: if (savedDnsMode == PrivateDnsMode.SPECIFIED_HOST && savedDnsHost.isNotBlank()) {
                "Estricto: $savedDnsHost"
            } else {
                "Automático (DoT oportunista)"
            }

        val (effectiveDnsMode, effectiveDnsHost, effectiveDnsStatus) = if (policy.isOwner()) {
            val (sysMode, sysHost) = policy.readSystemPrivateDns()
            val statusTxt = if (sysMode == PrivateDnsMode.SPECIFIED_HOST && sysHost.isNotBlank()) {
                "Activo (DO): $sysHost"
            } else {
                "Automático (DoT oportunista)"
            }
            Triple(sysMode, sysHost.ifBlank { savedDnsHost }, statusTxt)
        } else {
            Triple(savedDnsMode, savedDnsHost, savedDnsStatus)
        }

        _state.value = MdmeuUiState(
            isDeviceOwner = policy.isOwner(),
            isProfileOwner = policy.isProfileOwner(),
            isAdminActive = policy.isAdminActive(),
            isDeviceLocked = p.getBoolean(KEY_DEVICE_LOCKED, false),
            lockReason = p.getString(KEY_LOCK_REASON, "") ?: "",
            kioskModeEnabled = p.getBoolean(KEY_KIOSK_ENABLED, false),
            cameraDisabled = if (policy.isOwner() || policy.isAdminActive()) {
                policy.isCameraDisabledByPolicy()
            } else {
                p.getBoolean(KEY_CAMERA_DISABLED, false)
            },
            screenCaptureDisabled = if (policy.isOwner() || policy.isAdminActive()) {
                policy.isScreenCaptureDisabledByPolicy()
            } else {
                p.getBoolean(KEY_CAPTURE_DISABLED, false)
            },
            privateDnsMode = effectiveDnsMode,
            privateDnsHost = effectiveDnsHost,
            privateDnsStatusText = effectiveDnsStatus,
            syncServiceRunning = p.getBoolean(KEY_SYNC_RUNNING, false),
            accessibilityEnabled = policy.isAccessibilityServiceEnabled(),
            lastSyncMs = p.getLong(KEY_LAST_SYNC_MS, 0L),
            batteryPercent = readBatteryPercent(appCtx),
            networkStatus = policy.readNetworkSummary(),
            activeForegroundPackage = _state.value.activeForegroundPackage,
            restrictions = restrictions,
            managedApps = apps,
            manualBlacklistPackages = manualBlacklist,
            extensionRequests = extensions,
            auditLogs = audits,
            pinConfigured = pinMgr.isPinConfigured(),
            enrollment = enrollment,
            adbAlwaysActive = p.getBoolean(KEY_ADB_ALWAYS_ACTIVE, false),
            vpnActive = policy.isVpnTransportActive(),
            alwaysOnVpnPackage = p.getString(KEY_ALWAYS_ON_VPN_PKG, "") ?: "",
            alwaysOnVpnLockdown = p.getBoolean(KEY_ALWAYS_ON_VPN_LOCKDOWN, false),
            autoRemovePolicyApps = p.getBoolean(KEY_AUTO_REMOVE_POLICY_APPS, true)
        )
    }

    fun refreshDeviceStatus(context: Context) {
        val appCtx = context.applicationContext
        val p = prefs(appCtx)
        val policy = PolicyManager(appCtx)
        val pinMgr = PinAuthManager(appCtx)
        val enrollment = EncryptedVault(appCtx).readEnrollment()
        _state.update { current ->
            current.copy(
                isDeviceOwner = policy.isOwner(),
                isProfileOwner = policy.isProfileOwner(),
                isAdminActive = policy.isAdminActive(),
                isDeviceLocked = p.getBoolean(KEY_DEVICE_LOCKED, false),
                lockReason = p.getString(KEY_LOCK_REASON, "") ?: "",
                kioskModeEnabled = p.getBoolean(KEY_KIOSK_ENABLED, false),
                syncServiceRunning = p.getBoolean(KEY_SYNC_RUNNING, false),
                accessibilityEnabled = policy.isAccessibilityServiceEnabled(),
                lastSyncMs = p.getLong(KEY_LAST_SYNC_MS, 0L),
                batteryPercent = readBatteryPercent(appCtx),
                networkStatus = policy.readNetworkSummary(),
                pinConfigured = pinMgr.isPinConfigured(),
                enrollment = enrollment,
                adbAlwaysActive = p.getBoolean(KEY_ADB_ALWAYS_ACTIVE, false),
                vpnActive = policy.isVpnTransportActive(),
                alwaysOnVpnPackage = p.getString(KEY_ALWAYS_ON_VPN_PKG, "") ?: "",
                alwaysOnVpnLockdown = p.getBoolean(KEY_ALWAYS_ON_VPN_LOCKDOWN, false),
                autoRemovePolicyApps = p.getBoolean(KEY_AUTO_REMOVE_POLICY_APPS, true)
            )
        }
    }

    fun saveAdbAlwaysActive(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ADB_ALWAYS_ACTIVE, enabled).apply()
        _state.update { it.copy(adbAlwaysActive = enabled) }
    }

    fun isAdbAlwaysActive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ADB_ALWAYS_ACTIVE, false)

    fun saveAlwaysOnVpn(context: Context, packageName: String, lockdown: Boolean) {
        prefs(context).edit()
            .putString(KEY_ALWAYS_ON_VPN_PKG, packageName)
            .putBoolean(KEY_ALWAYS_ON_VPN_LOCKDOWN, lockdown)
            .apply()
        _state.update {
            it.copy(
                alwaysOnVpnPackage = packageName,
                alwaysOnVpnLockdown = lockdown,
                vpnActive = PolicyManager(context).isVpnTransportActive()
            )
        }
    }

    fun getAlwaysOnVpnPackage(context: Context): String =
        prefs(context).getString(KEY_ALWAYS_ON_VPN_PKG, "") ?: ""

    fun isAlwaysOnVpnLockdown(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ALWAYS_ON_VPN_LOCKDOWN, false)

    fun setAutoRemovePolicyAppsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_REMOVE_POLICY_APPS, enabled).apply()
        _state.update { it.copy(autoRemovePolicyApps = enabled) }
        addAudit(
            context,
            "Guardia",
            if (enabled) "Auto-eliminación de apps instaladoras/políticas activada"
            else "Auto-eliminación de apps instaladoras/políticas desactivada",
            true
        )
    }

    fun isAutoRemovePolicyAppsEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_REMOVE_POLICY_APPS, true)

    fun savePrivateDnsConfig(
        context: Context,
        mode: PrivateDnsMode,
        host: String,
        statusText: String
    ) {
        prefs(context).edit()
            .putString(KEY_PRIVATE_DNS_MODE, mode.name)
            .putString(KEY_PRIVATE_DNS_HOST, host)
            .putString(KEY_PRIVATE_DNS_STATUS, statusText)
            .apply()
        _state.update {
            it.copy(
                privateDnsMode = mode,
                privateDnsHost = host,
                privateDnsStatusText = statusText
            )
        }
    }

    fun setDeviceLocked(context: Context, locked: Boolean, reason: String) {
        prefs(context).edit()
            .putBoolean(KEY_DEVICE_LOCKED, locked)
            .putString(KEY_LOCK_REASON, if (locked) reason else "")
            .apply()
        addAudit(
            context,
            "Seguridad",
            if (locked) "Dispositivo bloqueado: $reason" else "Dispositivo desbloqueado por administrador",
            true
        )
        refreshDeviceStatus(context)
    }

    fun isDeviceLocked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEVICE_LOCKED, false)

    fun setKioskModeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KIOSK_ENABLED, enabled).apply()
        addAudit(
            context,
            "Quiosco",
            if (enabled) "Modo quiosco activado" else "Modo quiosco desactivado",
            true
        )
        refreshDeviceStatus(context)
    }

    fun saveRestrictionState(context: Context, key: String, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_RESTRICTIONS_PREFIX + key, enabled).apply()
        _state.update { current ->
            current.copy(
                restrictions = current.restrictions.map {
                    if (it.key == key) it.copy(enabled = enabled) else it
                }
            )
        }
    }

    fun saveCameraDisabled(context: Context, disabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CAMERA_DISABLED, disabled).apply()
        _state.update { it.copy(cameraDisabled = disabled) }
    }

    fun saveScreenCaptureDisabled(context: Context, disabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CAPTURE_DISABLED, disabled).apply()
        _state.update { it.copy(screenCaptureDisabled = disabled) }
    }

    fun setSyncServiceRunning(context: Context, running: Boolean) {
        val now = System.currentTimeMillis()
        prefs(context).edit()
            .putBoolean(KEY_SYNC_RUNNING, running)
            .putLong(KEY_LAST_SYNC_MS, now)
            .apply()
        _state.update {
            it.copy(
                syncServiceRunning = running,
                lastSyncMs = now,
                batteryPercent = readBatteryPercent(context),
                networkStatus = PolicyManager(context).readNetworkSummary()
            )
        }
    }

    fun recordSyncHeartbeat(context: Context) {
        val now = System.currentTimeMillis()
        prefs(context).edit().putLong(KEY_LAST_SYNC_MS, now).apply()
        _state.update {
            it.copy(
                lastSyncMs = now,
                batteryPercent = readBatteryPercent(context),
                networkStatus = PolicyManager(context).readNetworkSummary(),
                accessibilityEnabled = PolicyManager(context).isAccessibilityServiceEnabled()
            )
        }
    }

    fun updateForegroundPackage(packageName: String) {
        _state.update { it.copy(activeForegroundPackage = packageName) }
    }

    fun toggleAppAllowedInKiosk(context: Context, packageName: String, allowed: Boolean) {
        val p = prefs(context)
        val current = (p.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()) ?: emptySet()).toMutableSet()
        if (allowed) current.add(packageName) else current.remove(packageName)
        p.edit().putStringSet(KEY_ALLOWED_PACKAGES, current).apply()
        _state.update { state ->
            state.copy(
                managedApps = state.managedApps.map {
                    if (it.packageName == packageName) it.copy(isAllowedInKiosk = allowed) else it
                }
            )
        }
        addAudit(
            context,
            "Quiosco",
            if (allowed) "App permitida en quiosco: $packageName" else "App quitada de quiosco: $packageName",
            true
        )
    }

    fun toggleAppBlocked(context: Context, packageName: String, blocked: Boolean) {
        setAppBlacklistAction(
            context,
            packageName,
            if (blocked) BlacklistAction.SUSPEND else BlacklistAction.NONE
        )
    }

    fun setAppBlacklistAction(context: Context, packageName: String, action: BlacklistAction) {
        val p = prefs(context)
        val blockedSet = (p.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()).toMutableSet()
        val hiddenSet = (p.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()).toMutableSet()
        val allowedSet = (p.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()) ?: emptySet()).toMutableSet()

        when (action) {
            BlacklistAction.NONE -> {
                blockedSet.remove(packageName)
                hiddenSet.remove(packageName)
            }
            BlacklistAction.SUSPEND -> {
                blockedSet.add(packageName)
                hiddenSet.remove(packageName)
                allowedSet.remove(packageName)
            }
            BlacklistAction.HIDE -> {
                blockedSet.add(packageName)
                hiddenSet.add(packageName)
                allowedSet.remove(packageName)
            }
        }

        p.edit()
            .putStringSet(KEY_BLOCKED_PACKAGES, blockedSet)
            .putStringSet(KEY_HIDDEN_PACKAGES, hiddenSet)
            .putStringSet(KEY_ALLOWED_PACKAGES, allowedSet)
            .apply()

        _state.update { state ->
            state.copy(
                managedApps = state.managedApps.map {
                    if (it.packageName == packageName) {
                        it.copy(
                            isBlocked = action != BlacklistAction.NONE,
                            blacklistAction = action,
                            isAllowedInKiosk = if (action != BlacklistAction.NONE) false else it.isAllowedInKiosk
                        )
                    } else it
                }
            )
        }
        val auditMsg = when (action) {
            BlacklistAction.NONE -> "Quitada de Blacklist: $packageName"
            BlacklistAction.SUSPEND -> "Blacklist (Suspendida): $packageName"
            BlacklistAction.HIDE -> "Blacklist (Oculta): $packageName"
        }
        addAudit(context, "Blacklist", auditMsg, true)
    }

    fun addManualBlacklistPackage(context: Context, packageName: String) {
        val clean = packageName.trim()
        if (clean.isBlank() || clean == context.packageName) return
        val p = prefs(context)
        val manual = (p.getStringSet(KEY_MANUAL_BLACKLIST, emptySet()) ?: emptySet()).toMutableSet()
        manual.add(clean)
        p.edit().putStringSet(KEY_MANUAL_BLACKLIST, manual).apply()
        setAppBlacklistAction(context, clean, BlacklistAction.SUSPEND)
        _state.update { it.copy(manualBlacklistPackages = manual.sorted()) }
    }

    fun removeManualBlacklistPackage(context: Context, packageName: String) {
        val p = prefs(context)
        val manual = (p.getStringSet(KEY_MANUAL_BLACKLIST, emptySet()) ?: emptySet()).toMutableSet()
        manual.remove(packageName)
        p.edit().putStringSet(KEY_MANUAL_BLACKLIST, manual).apply()
        setAppBlacklistAction(context, packageName, BlacklistAction.NONE)
        _state.update { it.copy(manualBlacklistPackages = manual.sorted()) }
    }

    fun setAppDailyLimit(context: Context, packageName: String, minutes: Int) {
        val p = prefs(context)
        val obj = runCatching { JSONObject(p.getString(KEY_LIMITS_JSON, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        if (minutes <= 0) {
            obj.remove(packageName)
        } else {
            obj.put(packageName, minutes)
        }
        p.edit().putString(KEY_LIMITS_JSON, obj.toString()).apply()
        _state.update { state ->
            state.copy(
                managedApps = state.managedApps.map {
                    if (it.packageName == packageName) it.copy(dailyLimitMinutes = minutes) else it
                }
            )
        }
        addAudit(
            context,
            "Límites",
            if (minutes > 0) "Límite de $minutes min/día fijado para $packageName"
            else "Límite de tiempo eliminado para $packageName",
            true
        )
    }

    fun incrementAppUsageMinutes(context: Context, packageName: String, deltaMinutes: Int = 1) {
        val p = prefs(context)
        val obj = runCatching { JSONObject(p.getString(KEY_USAGE_JSON, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val updated = obj.optInt(packageName, 0) + deltaMinutes
        obj.put(packageName, updated)
        p.edit().putString(KEY_USAGE_JSON, obj.toString()).apply()
        _state.update { state ->
            state.copy(
                managedApps = state.managedApps.map {
                    if (it.packageName == packageName) it.copy(usedMinutesToday = updated) else it
                }
            )
        }
    }

    fun requestTimeExtension(
        context: Context,
        packageName: String,
        appLabel: String,
        minutes: Int,
        reason: String
    ) {
        val p = prefs(context)
        val current = loadExtensions(p).toMutableList()
        val req = TimeExtensionRequest(
            id = "ext_${System.currentTimeMillis()}",
            packageName = packageName,
            appLabel = appLabel,
            requestedMinutes = minutes,
            reason = reason.ifBlank { "Solicitud de tiempo adicional" },
            status = ExtensionStatus.PENDING,
            timestampMs = System.currentTimeMillis()
        )
        current.add(0, req)
        saveExtensions(p, current)
        _state.update { it.copy(extensionRequests = current) }
        addAudit(context, "Límites", "Solicitud de +$minutes min para $appLabel", true)
    }

    fun resolveTimeExtension(context: Context, requestId: String, approved: Boolean) {
        val p = prefs(context)
        val current = loadExtensions(p).toMutableList()
        var resolvedApp = ""
        var resolvedPackage = ""
        var resolvedMins = 0
        val updated = current.map { item ->
            if (item.id == requestId) {
                resolvedApp = item.appLabel
                resolvedPackage = item.packageName
                resolvedMins = item.requestedMinutes
                item.copy(status = if (approved) ExtensionStatus.APPROVED else ExtensionStatus.DENIED)
            } else item
        }
        saveExtensions(p, updated)
        if (approved && resolvedPackage.isNotBlank()) {
            val obj = runCatching { JSONObject(p.getString(KEY_LIMITS_JSON, "{}") ?: "{}") }
                .getOrDefault(JSONObject())
            val curLimit = obj.optInt(resolvedPackage, 30)
            obj.put(resolvedPackage, curLimit + resolvedMins)
            p.edit().putString(KEY_LIMITS_JSON, obj.toString()).apply()
        }
        _state.update { state ->
            state.copy(
                extensionRequests = updated,
                managedApps = if (approved && resolvedPackage.isNotBlank()) {
                    state.managedApps.map {
                        if (it.packageName == resolvedPackage) {
                            val base = if (it.dailyLimitMinutes > 0) it.dailyLimitMinutes else 30
                            it.copy(dailyLimitMinutes = base + resolvedMins)
                        } else it
                    }
                } else state.managedApps
            )
        }
        if (resolvedApp.isNotBlank()) {
            val verb = if (approved) "aprobada (+$resolvedMins min)" else "denegada"
            addAudit(context, "Límites", "Solicitud para $resolvedApp $verb", true)
        }
    }

    fun addAudit(context: Context, category: String, message: String, isSuccess: Boolean = true) {
        val p = prefs(context)
        val list = loadAudits(p).toMutableList()
        list.add(
            0,
            AuditEvent(
                id = "evt_${System.currentTimeMillis()}_${list.size}",
                category = category,
                message = message,
                timestampMs = System.currentTimeMillis(),
                isSuccess = isSuccess
            )
        )
        val bounded = list.take(80)
        saveAudits(p, bounded)
        _state.update { it.copy(auditLogs = bounded) }
    }

    fun reloadInstalledApps(context: Context) {
        val p = prefs(context)
        val apps = loadManagedApps(context.applicationContext, p)
        _state.update { it.copy(managedApps = apps) }
    }

    fun getAllowedPackagesSet(context: Context): Set<String> {
        val p = prefs(context)
        val saved = p.getStringSet(KEY_ALLOWED_PACKAGES, null)
        if (saved != null) return saved + context.packageName
        return setOf(context.packageName)
    }

    fun getBlockedPackagesSet(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()

    fun getHiddenPackagesSet(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()

    fun getManualBlacklistSet(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_MANUAL_BLACKLIST, emptySet()) ?: emptySet()

    private fun loadManagedApps(context: Context, p: SharedPreferences): List<ManagedAppRule> {
        val pm = context.packageManager
        val allowedSet = p.getStringSet(KEY_ALLOWED_PACKAGES, emptySet()) ?: emptySet()
        val blockedSet = p.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()
        val hiddenSet = p.getStringSet(KEY_HIDDEN_PACKAGES, emptySet()) ?: emptySet()
        val limitsJson = runCatching { JSONObject(p.getString(KEY_LIMITS_JSON, "{}") ?: "{}") }
            .getOrDefault(JSONObject())
        val usageJson = runCatching { JSONObject(p.getString(KEY_USAGE_JSON, "{}") ?: "{}") }
            .getOrDefault(JSONObject())

        val launcherIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        val seen = HashSet<String>()
        val result = mutableListOf<ManagedAppRule>()

        for (ri in resolveInfos) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            val appInfo = ri.activityInfo.applicationInfo
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            val action = when {
                hiddenSet.contains(pkg) -> BlacklistAction.HIDE
                blockedSet.contains(pkg) -> BlacklistAction.SUSPEND
                else -> BlacklistAction.NONE
            }
            result.add(
                ManagedAppRule(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    isAllowedInKiosk = allowedSet.contains(pkg),
                    isBlocked = action != BlacklistAction.NONE,
                    blacklistAction = action,
                    dailyLimitMinutes = limitsJson.optInt(pkg, 0),
                    usedMinutesToday = usageJson.optInt(pkg, 0)
                )
            )
        }
        return result.sortedWith(
            compareBy<ManagedAppRule> { !it.isBlocked }
                .thenBy { !it.isAllowedInKiosk }
                .thenBy { it.label.lowercase() }
        )
    }

    private fun loadExtensions(p: SharedPreferences): List<TimeExtensionRequest> {
        val raw = p.getString(KEY_EXTENSIONS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TimeExtensionRequest(
                            id = o.getString("id"),
                            packageName = o.getString("packageName"),
                            appLabel = o.getString("appLabel"),
                            requestedMinutes = o.getInt("requestedMinutes"),
                            reason = o.optString("reason", ""),
                            status = ExtensionStatus.valueOf(o.optString("status", "PENDING")),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveExtensions(p: SharedPreferences, list: List<TimeExtensionRequest>) {
        val arr = JSONArray()
        list.take(50).forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("packageName", item.packageName)
                put("appLabel", item.appLabel)
                put("requestedMinutes", item.requestedMinutes)
                put("reason", item.reason)
                put("status", item.status.name)
                put("timestampMs", item.timestampMs)
            })
        }
        p.edit().putString(KEY_EXTENSIONS_JSON, arr.toString()).apply()
    }

    private fun loadAudits(p: SharedPreferences): List<AuditEvent> {
        val raw = p.getString(KEY_AUDIT_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        AuditEvent(
                            id = o.getString("id"),
                            category = o.getString("category"),
                            message = o.getString("message"),
                            timestampMs = o.optLong("timestampMs", 0L),
                            isSuccess = o.optBoolean("isSuccess", true)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAudits(p: SharedPreferences, list: List<AuditEvent>) {
        val arr = JSONArray()
        list.forEach { evt ->
            arr.put(JSONObject().apply {
                put("id", evt.id)
                put("category", evt.category)
                put("message", evt.message)
                put("timestampMs", evt.timestampMs)
                put("isSuccess", evt.isSuccess)
            })
        }
        p.edit().putString(KEY_AUDIT_JSON, arr.toString()).apply()
    }

    private fun readBatteryPercent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        return if (pct in 0..100) pct else 100
    }
}
