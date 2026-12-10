package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import com.example.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val SERVER_URL = "https://exclusiveunlock.xyz"

data class QrEnrollmentPayload(
    val serverUrl: String,
    val token: String,
    val isProvisioningDpcQr: Boolean = false
)

sealed interface EnrollmentResult {
    data class Success(
        val record: EnrolledDeviceRecord,
        val message: String
    ) : EnrollmentResult

    data class Failure(
        val message: String,
        val httpCode: Int? = null
    ) : EnrollmentResult
}

class EnrollmentManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val vault = EncryptedVault(appContext)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun normalizeAndValidateServerUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            return null
        }
        val parsed = withScheme.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank()) return null
        return parsed.toString().trimEnd('/')
    }

    fun parseQrPayload(rawQr: String): QrEnrollmentPayload? {
        val trimmed = rawQr.trim()
        if (trimmed.isBlank()) return null

        // 1. JSON format (direct or Android Enterprise DPC QR provisioning bundle)
        if (trimmed.startsWith("{")) {
            val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val bundle = json.optJSONObject("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE")
                ?: json.optJSONObject("PROVISIONING_ADMIN_EXTRAS_BUNDLE")
                ?: json
            val isDpcQr = json.has("android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME") ||
                json.has("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE")

            val url = listOf(
                bundle.optString("com.mdmeu.agent.SERVER_URL"),
                bundle.optString("SERVER_URL"),
                bundle.optString("server_url"),
                bundle.optString("serverUrl"),
                json.optString("com.mdmeu.agent.SERVER_URL"),
                json.optString("SERVER_URL"),
                json.optString("server_url"),
                json.optString("serverUrl")
            ).firstOrNull { it.isNotBlank() } ?: SERVER_URL

            val token = listOf(
                bundle.optString("com.mdmeu.agent.ENROLL_TOKEN"),
                bundle.optString("ENROLL_TOKEN"),
                bundle.optString("enroll_token"),
                bundle.optString("enrollment_token"),
                bundle.optString("enrollmentToken"),
                bundle.optString("token"),
                json.optString("com.mdmeu.agent.ENROLL_TOKEN"),
                json.optString("ENROLL_TOKEN"),
                json.optString("enroll_token"),
                json.optString("enrollment_token"),
                json.optString("enrollmentToken"),
                json.optString("token")
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            if (token.isBlank()) return null
            return QrEnrollmentPayload(
                serverUrl = normalizeAndValidateServerUrl(url) ?: SERVER_URL,
                token = token.trim(),
                isProvisioningDpcQr = isDpcQr
            )
        }

        // 2. URI format (e.g. mdmeu://enroll?server=...&token=... or https://.../enroll?token=...)
        if (trimmed.contains("://")) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            if (uri != null) {
                val tokenParam = uri.getQueryParameter("token")
                    ?: uri.getQueryParameter("enrollment_token")
                    ?: uri.getQueryParameter("enrollmentToken")
                if (!tokenParam.isNullOrBlank()) {
                    val serverParam = uri.getQueryParameter("server")
                        ?: uri.getQueryParameter("server_url")
                        ?: uri.getQueryParameter("serverUrl")
                        ?: if (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) {
                            "${uri.scheme}://${uri.authority}"
                        } else {
                            SERVER_URL
                        }
                    return QrEnrollmentPayload(
                        serverUrl = normalizeAndValidateServerUrl(serverParam) ?: SERVER_URL,
                        token = tokenParam.trim(),
                        isProvisioningDpcQr = false
                    )
                }
            }
        }

        // 3. Raw token string fallback
        if (trimmed.length >= 4 && !trimmed.contains(" ")) {
            return QrEnrollmentPayload(
                serverUrl = SERVER_URL,
                token = trimmed,
                isProvisioningDpcQr = false
            )
        }
        return null
    }

    /**
     * Executes POST /api/v1/device/enroll synchronously (call from Dispatchers.IO).
     */
    @SuppressLint("HardwareIds")
    fun enrollDevice(
        rawServerUrl: String = SERVER_URL,
        rawToken: String,
        isQrEnrollment: Boolean = false
    ): EnrollmentResult {
        val candidateUrl = rawServerUrl.ifBlank { SERVER_URL }
        val baseUrl = normalizeAndValidateServerUrl(candidateUrl)
            ?: return EnrollmentResult.Failure("URL del servidor inválida. Usa http:// o https://")

        val token = rawToken.trim()
        if (token.length < 4) {
            return EnrollmentResult.Failure("Ingresa un token de configuración válido.")
        }

        val endpoint = "$baseUrl/api/v1/device/enroll"
        val policyManager = PolicyManager(appContext)
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        }.getOrDefault("")

        val serialNumber = TelemetryCollector.readDeviceSerial(appContext)
        val payload = JSONObject().apply {
            put("enrollment_token", token)
            put("token", token)
            put("enrollmentToken", token)
            put("enrollmentMethod", if (isQrEnrollment) "qr" else "token")
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("android_version", Build.VERSION.RELEASE ?: "")
            put("sdk_version", Build.VERSION.SDK_INT)
            put("agent_version", BuildConfig.VERSION_NAME)
            put("version_code", BuildConfig.VERSION_CODE)
            put("serial_number", serialNumber)
            put("device", JSONObject().apply {
                put("packageName", appContext.packageName)
                put("manufacturer", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("androidVersion", Build.VERSION.RELEASE ?: "")
                put("sdkInt", Build.VERSION.SDK_INT)
                put("agentVersion", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
                put("serialNumber", serialNumber)
                put("androidId", androidId)
                put("isDeviceOwner", policyManager.isOwner())
            })
        }

        val request = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverMsg = runCatching {
                        val errJson = JSONObject(rawBody)
                        errJson.optString("error").ifBlank { errJson.optString("message") }
                    }.getOrNull().orEmpty()
                    val msg = serverMsg.ifBlank {
                        when (response.code) {
                            401, 403 -> "Token inválido, expirado o ya consumido."
                            404 -> "Servicio de enrolamiento no disponible en el servidor (HTTP 404)."
                            409 -> "Este token de un solo uso ya fue consumido anteriormente."
                            else -> "Error del servidor HTTP ${response.code}"
                        }
                    }
                    MdmeuStore.addAudit(appContext, "Enrolamiento", "Fallo al enrolar: $msg", false)
                    return EnrollmentResult.Failure(msg, response.code)
                }

                val json = runCatching { JSONObject(rawBody) }.getOrElse {
                    return EnrollmentResult.Failure("Respuesta JSON inválida del servidor.")
                }

                val deviceObj = json.optJSONObject("device")
                val deviceId = json.optString("device_id")
                    .ifBlank { json.optString("deviceId") }
                    .ifBlank { deviceObj?.optString("id").orEmpty() }
                    .ifBlank { json.optString("id") }

                val deviceCredential = json.optString("device_token")
                    .ifBlank { json.optString("deviceToken") }
                    .ifBlank { json.optString("deviceCredential") }
                    .ifBlank { json.optString("device_credential") }
                    .ifBlank { json.optString("credential") }
                    .ifBlank { json.optString("accessToken") }
                    .ifBlank { json.optString("apiKey") }

                val reused = json.optBoolean("reused", deviceObj?.optBoolean("reused", false) == true)

                if (deviceId.isBlank() || deviceCredential.isBlank()) {
                    return EnrollmentResult.Failure(
                        "El servidor no devolvió device_id o device_token."
                    )
                }

                val policyObj = json.optJSONObject("policy")
                    ?: json.optJSONObject("configuration")
                    ?: json.optJSONObject("config")
                    ?: JSONObject()

                val revision = json.optInt(
                    "policyRevision",
                    json.optInt(
                        "policy_revision",
                        json.optInt(
                            "revision",
                            policyObj.optInt("revision", 1)
                        )
                    )
                ).coerceAtLeast(1)

                val tokenObj = json.optJSONObject("tokenInfo") ?: json.optJSONObject("enrollmentToken")
                val tokenType = (tokenObj?.optString("type")
                    ?: json.optString("tokenType")
                    .ifBlank { json.optString("token_type") })
                    .ifBlank { "permanent" }

                val usageCount = tokenObj?.optInt("usageCount", tokenObj.optInt("uses", 1))
                    ?: json.optInt("tokenUsageCount", json.optInt("usageCount", json.optInt("uses", 1)))

                val isLegacySingleUse = tokenType.contains("single", ignoreCase = true) ||
                    tokenType.contains("one_time", ignoreCase = true) ||
                    tokenType.contains("legacy", ignoreCase = true)
                val consumed = tokenObj?.optBoolean("consumed", isLegacySingleUse)
                    ?: json.optBoolean("tokenConsumed", isLegacySingleUse)

                val record = EnrolledDeviceRecord(
                    serverUrl = baseUrl,
                    deviceId = deviceId,
                    deviceCredential = deviceCredential,
                    policyRevision = revision,
                    lastValidPolicyJson = policyObj.toString(),
                    tokenType = tokenType,
                    tokenUsageCount = usageCount.coerceAtLeast(1),
                    tokenConsumed = consumed,
                    enrolledAtMs = System.currentTimeMillis()
                )

                val saved = vault.saveEnrollment(record)
                if (!saved) {
                    return EnrollmentResult.Failure("No se pudo guardar en el almacenamiento cifrado local.")
                }

                val policyApplied = runCatching { applyPolicyJson(policyObj) }.isSuccess
                if (isQrEnrollment) {
                    policyManager.enableAdbAlwaysActive(true)
                }
                if (policyObj.length() > 0) {
                    MdmSyncEngine(appContext).postPolicyStatus(
                        record = record,
                        revision = revision,
                        status = if (policyApplied) "applied" else "failed",
                        error = if (policyApplied) null else "Error aplicando política inicial"
                    )
                }
                ReportWorker.schedule(appContext)
                MdmeuStore.refreshAll(appContext)
                val reusedNote = if (reused) " · Dispositivo existente reutilizado" else ""
                MdmeuStore.addAudit(
                    appContext,
                    "Enrolamiento",
                    "Dispositivo vinculado ($deviceId) · Política rev. $revision · Método: ${if (isQrEnrollment) "QR (ADB activo)" else "Token"}$reusedNote",
                    true
                )

                val tokenNote = if (record.tokenConsumed) {
                    "Token de un solo uso consumido."
                } else {
                    "Token permanente activo (usos: ${record.tokenUsageCount})."
                }
                val adbNote = if (isQrEnrollment) " ADB configurado activo siempre." else ""
                val reusedLabel = if (reused) " (dispositivo reutilizado)" else ""
                EnrollmentResult.Success(
                    record = record,
                    message = "Dispositivo enrolado$reusedLabel ($deviceId) con política rev. $revision. $tokenNote$adbNote"
                )
            }
        } catch (e: Exception) {
            val msg = "No se pudo conectar con el servidor: ${e.message ?: "error de red"}"
            MdmeuStore.addAudit(appContext, "Enrolamiento", msg, false)
            EnrollmentResult.Failure(msg)
        }
    }

    fun applyStoredPolicyIfPresent(): Boolean {
        val record = vault.readEnrollment() ?: return false
        val json = runCatching { JSONObject(record.lastValidPolicyJson) }.getOrNull() ?: return false
        applyPolicyJson(json)
        return true
    }

    fun clearEnrollment() {
        vault.clear()
        MdmeuStore.refreshDeviceStatus(appContext)
        MdmeuStore.addAudit(appContext, "Enrolamiento", "Vinculación y bóveda local eliminadas", true)
    }

    internal fun applyPolicyJson(policyObj: JSONObject) {
        val policyMgr = PolicyManager(appContext)

        if (policyObj.has("kioskModeEnabled") || policyObj.has("kiosk_mode")) {
            val kiosk = policyObj.optBoolean("kioskModeEnabled", policyObj.optBoolean("kiosk_mode", false))
            policyMgr.setKioskMode(null, kiosk)
        }

        val allowedArr = policyObj.optJSONArray("allowedPackages") ?: policyObj.optJSONArray("allowed_packages")
        if (allowedArr != null) {
            for (i in 0 until allowedArr.length()) {
                val pkg = allowedArr.optString(i).trim()
                if (pkg.isNotBlank()) {
                    MdmeuStore.toggleAppAllowedInKiosk(appContext, pkg, true)
                }
            }
        }

        val blockedArr = policyObj.optJSONArray("blacklist")
            ?: policyObj.optJSONArray("blockedPackages")
            ?: policyObj.optJSONArray("blocked_packages")
        if (blockedArr != null) {
            for (i in 0 until blockedArr.length()) {
                val pkg = blockedArr.optString(i).trim()
                if (pkg.isNotBlank()) {
                    MdmeuStore.addManualBlacklistPackage(appContext, pkg)
                }
            }
        }

        val hiddenArr = policyObj.optJSONArray("hiddenPackages") ?: policyObj.optJSONArray("hidden_packages")
        if (hiddenArr != null) {
            for (i in 0 until hiddenArr.length()) {
                val pkg = hiddenArr.optString(i).trim()
                if (pkg.isNotBlank()) {
                    MdmeuStore.setAppBlacklistAction(appContext, pkg, BlacklistAction.HIDE)
                }
            }
        }

        if (policyObj.has("cameraDisabled") || policyObj.has("camera_disabled")) {
            val cam = policyObj.optBoolean("cameraDisabled", policyObj.optBoolean("camera_disabled", false))
            policyMgr.setCameraDisabled(cam)
        }

        if (policyObj.has("screenCaptureDisabled") || policyObj.has("screen_capture_disabled")) {
            val cap = policyObj.optBoolean("screenCaptureDisabled", policyObj.optBoolean("screen_capture_disabled", false))
            policyMgr.setScreenCaptureDisabled(cap)
        }

        if (policyObj.has("deviceLocked") || policyObj.has("device_locked")) {
            val locked = policyObj.optBoolean("deviceLocked", policyObj.optBoolean("device_locked", false))
            val reason = policyObj.optString("lockReason", policyObj.optString("lock_reason", ""))
            if (locked) policyMgr.lockDeviceNow(reason) else policyMgr.unlockDevice()
        }

        // Restrictions can be an object {"DISALLOW_SAFE_BOOT": true} or an array ["DISALLOW_SAFE_BOOT"]
        val restrObj = policyObj.optJSONObject("restrictions")
        if (restrObj != null) {
            val keys = restrObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                policyMgr.setUserRestriction(key, restrObj.optBoolean(key, true))
            }
        } else {
            val restrArr = policyObj.optJSONArray("restrictions")
            if (restrArr != null) {
                for (i in 0 until restrArr.length()) {
                    val key = restrArr.optString(i).trim()
                    if (key.isNotBlank()) {
                        policyMgr.setUserRestriction(key, true)
                    }
                }
            }
        }

        // Private DNS
        val dnsHost = policyObj.optString("privateDnsHost")
            .ifBlank { policyObj.optString("private_dns_host") }
        val dnsModeRaw = policyObj.optString("privateDnsMode")
            .ifBlank { policyObj.optString("private_dns_mode") }
        if (dnsHost.isNotBlank() || dnsModeRaw.isNotBlank()) {
            val mode = if (dnsHost.isNotBlank() ||
                dnsModeRaw.contains("strict", ignoreCase = true) ||
                dnsModeRaw.contains("specified", ignoreCase = true) ||
                dnsModeRaw.contains("hostname", ignoreCase = true)
            ) {
                PrivateDnsMode.SPECIFIED_HOST
            } else {
                PrivateDnsMode.OPPORTUNISTIC
            }
            policyMgr.applyPrivateDns(mode, dnsHost)
        }

        if (policyObj.optBoolean("adbAlwaysActive", false) || policyObj.optBoolean("adb_always_active", false)) {
            policyMgr.enableAdbAlwaysActive(true)
        }

        val vpnPkg = policyObj.optString("alwaysOnVpnPackage")
            .ifBlank { policyObj.optString("always_on_vpn_package") }
        if (vpnPkg.isNotBlank()) {
            val vpnLockdown = policyObj.optBoolean("alwaysOnVpnLockdown", policyObj.optBoolean("always_on_vpn_lockdown", false))
            policyMgr.applyAlwaysOnVpn(vpnPkg, vpnLockdown)
        }

        policyMgr.syncPackagePolicies()
    }

    companion object {
        const val DEFAULT_SERVER_URL = SERVER_URL
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun extractExtrasFromPersistableBundle(extras: PersistableBundle?): Pair<String, String?> {
            if (extras == null) return SERVER_URL to null
            val url = listOf(
                extras.getString("com.mdmeu.agent.SERVER_URL"),
                extras.getString("SERVER_URL"),
                extras.getString("server_url"),
                extras.getString("serverUrl")
            ).firstOrNull { !it.isNullOrBlank() }?.trim() ?: SERVER_URL

            val token = listOf(
                extras.getString("com.mdmeu.agent.ENROLL_TOKEN"),
                extras.getString("ENROLL_TOKEN"),
                extras.getString("enroll_token"),
                extras.getString("enrollment_token"),
                extras.getString("enrollmentToken"),
                extras.getString("token")
            ).firstOrNull { !it.isNullOrBlank() }?.trim()

            return url to token
        }
    }
}
