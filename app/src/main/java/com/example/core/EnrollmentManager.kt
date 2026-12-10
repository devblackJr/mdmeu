package com.example.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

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

    /**
     * Executes POST /api/v1/device/enroll synchronously (call from Dispatchers.IO).
     */
    @SuppressLint("HardwareIds")
    fun enrollDevice(rawServerUrl: String, rawToken: String): EnrollmentResult {
        val baseUrl = normalizeAndValidateServerUrl(rawServerUrl)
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

        val payload = JSONObject().apply {
            put("token", token)
            put("enrollmentToken", token)
            put("device", JSONObject().apply {
                put("packageName", appContext.packageName)
                put("manufacturer", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("androidVersion", Build.VERSION.RELEASE ?: "")
                put("sdkInt", Build.VERSION.SDK_INT)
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
                            404 -> "Endpoint /api/v1/device/enroll no encontrado en el servidor."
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
                val deviceId = json.optString("deviceId")
                    .ifBlank { json.optString("device_id") }
                    .ifBlank { deviceObj?.optString("id").orEmpty() }
                    .ifBlank { json.optString("id") }

                val deviceCredential = json.optString("deviceCredential")
                    .ifBlank { json.optString("device_credential") }
                    .ifBlank { json.optString("credential") }
                    .ifBlank { json.optString("deviceToken") }
                    .ifBlank { json.optString("accessToken") }
                    .ifBlank { json.optString("apiKey") }

                if (deviceId.isBlank() || deviceCredential.isBlank()) {
                    return EnrollmentResult.Failure(
                        "El servidor no devolvió deviceId o credencial única de dispositivo."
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

                applyPolicyJson(policyObj)
                MdmeuStore.refreshAll(appContext)
                MdmeuStore.addAudit(
                    appContext,
                    "Enrolamiento",
                    "Dispositivo vinculado ($deviceId) · Política rev. $revision · Usos token: ${record.tokenUsageCount}",
                    true
                )

                val tokenNote = if (record.tokenConsumed) {
                    "Token de un solo uso consumido."
                } else {
                    "Token permanente activo (usos: ${record.tokenUsageCount})."
                }
                EnrollmentResult.Success(
                    record = record,
                    message = "Dispositivo enrolado ($deviceId) con política rev. $revision. $tokenNote"
                )
            }
        } catch (e: Exception) {
            val msg = "No se pudo conectar con $baseUrl: ${e.message ?: "error de red"}"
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

    private fun applyPolicyJson(policyObj: JSONObject) {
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

        policyMgr.syncPackagePolicies()
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
