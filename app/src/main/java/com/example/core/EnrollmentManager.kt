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
import java.util.concurrent.atomic.AtomicBoolean

private const val SERVER_URL = "https://exclusiveunlock.xyz"

/** Dominio raíz de confianza: se aceptan él y cualquier subdominio (p. ej. mdm.exclusiveunlock.xyz). */
private const val TRUSTED_ROOT_HOST = "exclusiveunlock.xyz"

private const val MAX_QR_LENGTH = 4096
private const val MAX_RESPONSE_BYTES = 1_048_576L
private const val MIN_TOKEN_LENGTH = 4
private const val MAX_TOKEN_LENGTH = 512

/** Token "crudo" en un QR: solo caracteres seguros (base64url / alfanumérico). */
private val RAW_TOKEN_REGEX = Regex("^[A-Za-z0-9_\\-]{8,256}$")

/**
 * Lee un string de un JSONObject tratando `null` JSON y claves ausentes como "".
 * (org.json de Android devuelve el texto "null" con optString sobre un null JSON.)
 */
private fun JSONObject.optCleanString(key: String): String {
    if (!has(key) || isNull(key)) return ""
    return optString(key, "").trim()
}

private fun JSONArray?.toPackageList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length())
        .map { optString(it, "").trim() }
        .filter { it.isNotBlank() && it != "null" }
}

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
        .callTimeout(30, TimeUnit.SECONDS)
        // Un redirect convertiría el POST en GET y podría filtrar el token a otro host.
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // ---------------------------------------------------------------------
    // Validación de URL
    // ---------------------------------------------------------------------

    /**
     * Devuelve la URL base normalizada o null si no es válida / no es de confianza.
     * - Release: solo HTTPS y solo el dominio propio (o subdominios).
     * - Debug: además permite HTTP y cualquier host (para pruebas locales).
     */
    fun normalizeAndValidateServerUrl(rawUrl: String): String? = validateServerUrl(rawUrl)

    // ---------------------------------------------------------------------
    // Parseo del QR
    // ---------------------------------------------------------------------

    fun parseQrPayload(rawQr: String): QrEnrollmentPayload? {
        val trimmed = rawQr.trim()
        if (trimmed.isBlank() || trimmed.length > MAX_QR_LENGTH) return null

        // 1. JSON (directo o bundle de provisioning Android Enterprise)
        if (trimmed.startsWith("{")) {
            val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val bundle = json.optJSONObject("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE")
                ?: json.optJSONObject("PROVISIONING_ADMIN_EXTRAS_BUNDLE")
                ?: json
            val isDpcQr = json.has("android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME") ||
                json.has("android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE")

            fun pick(vararg keys: String): String {
                for (key in keys) {
                    val value = bundle.optCleanString(key).ifBlank { json.optCleanString(key) }
                    if (value.isNotBlank()) return value
                }
                return ""
            }

            val token = pick(
                "com.mdmeu.agent.ENROLL_TOKEN",
                "ENROLL_TOKEN",
                "enroll_token",
                "enrollment_token",
                "enrollmentToken",
                "token"
            )
            if (token.isBlank()) return null

            val rawUrl = pick(
                "com.mdmeu.agent.SERVER_URL",
                "SERVER_URL",
                "server_url",
                "serverUrl"
            ).ifBlank { SERVER_URL }
            // URL presente pero inválida o no confiable => se rechaza el QR (no se ignora en silencio)
            val serverUrl = validateServerUrl(rawUrl) ?: return null

            return QrEnrollmentPayload(
                serverUrl = serverUrl,
                token = token,
                isProvisioningDpcQr = isDpcQr
            )
        }

        // 2. URI (mdmeu://enroll?server=...&token=... o https://.../enroll?token=...)
        if (trimmed.contains("://")) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
            val token = (uri.getQueryParameter("token")
                ?: uri.getQueryParameter("enrollment_token")
                ?: uri.getQueryParameter("enrollmentToken"))?.trim()
            // Una URL sin token NO se interpreta como token crudo.
            if (token.isNullOrBlank()) return null

            val isWebScheme = uri.scheme.equals("https", ignoreCase = true) ||
                (BuildConfig.DEBUG && uri.scheme.equals("http", ignoreCase = true))
            val rawUrl = uri.getQueryParameter("server")
                ?: uri.getQueryParameter("server_url")
                ?: uri.getQueryParameter("serverUrl")
                ?: if (isWebScheme) "${uri.scheme}://${uri.authority}" else SERVER_URL
            val serverUrl = validateServerUrl(rawUrl) ?: return null

            return QrEnrollmentPayload(
                serverUrl = serverUrl,
                token = token,
                isProvisioningDpcQr = false
            )
        }

        // 3. Token crudo: solo si tiene forma de token (sin ":", "/", espacios, etc.)
        if (RAW_TOKEN_REGEX.matches(trimmed)) {
            return QrEnrollmentPayload(
                serverUrl = SERVER_URL,
                token = trimmed,
                isProvisioningDpcQr = false
            )
        }
        return null
    }

    // ---------------------------------------------------------------------
    // Enrolamiento
    // ---------------------------------------------------------------------

    /**
     * Ejecuta POST /api/v1/device/enroll de forma síncrona (llamar desde Dispatchers.IO).
     * Solo permite un enrolamiento a la vez.
     */
    fun enrollDevice(
        rawServerUrl: String = SERVER_URL,
        rawToken: String,
        isQrEnrollment: Boolean = false
    ): EnrollmentResult {
        if (!enrollmentInProgress.compareAndSet(false, true)) {
            return EnrollmentResult.Failure("Ya hay un enrolamiento en curso.")
        }
        return try {
            performEnrollment(rawServerUrl, rawToken, isQrEnrollment)
        } finally {
            enrollmentInProgress.set(false)
        }
    }

    @SuppressLint("HardwareIds")
    private fun performEnrollment(
        rawServerUrl: String,
        rawToken: String,
        isQrEnrollment: Boolean
    ): EnrollmentResult {
        val candidateUrl = rawServerUrl.ifBlank { SERVER_URL }
        val baseUrl = validateServerUrl(candidateUrl)
            ?: return EnrollmentResult.Failure("URL del servidor inválida o no autorizada. Se requiere HTTPS con el dominio oficial.")

        val token = rawToken.trim()
        if (token.length < MIN_TOKEN_LENGTH || token.length > MAX_TOKEN_LENGTH) {
            return EnrollmentResult.Failure("Ingresa un token de configuración válido.")
        }

        val endpoint = "$baseUrl/api/v1/device/enroll"
        val policyManager = PolicyManager(appContext)
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        }.getOrDefault("")
        val serialNumber = runCatching { TelemetryCollector.readDeviceSerial(appContext) }
            .getOrDefault("")
            .orEmpty()

        val payload = JSONObject().apply {
            put("enrollment_token", token)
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
                val rawBody = runCatching { response.peekBody(MAX_RESPONSE_BYTES).string() }
                    .getOrDefault("")

                if (!response.isSuccessful) {
                    val serverMsg = extractServerMessage(rawBody)
                    val msg = serverMsg.ifBlank {
                        when (response.code) {
                            301, 302, 303, 307, 308 ->
                                "El servidor redirigió la petición (HTTP ${response.code}). Revisa la URL del servidor."
                            401, 403 -> "Token inválido, expirado o ya consumido."
                            404 -> "Servicio de enrolamiento no disponible en el servidor (HTTP 404)."
                            409 -> "Este token de un solo uso ya fue consumido anteriormente."
                            422 -> "El servidor rechazó los datos de enrolamiento (HTTP 422)."
                            429 -> "Demasiados intentos. Espera un momento e inténtalo de nuevo."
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
                val deviceId = json.optCleanString("device_id")
                    .ifBlank { json.optCleanString("deviceId") }
                    .ifBlank { deviceObj?.optCleanString("id").orEmpty() }
                    .ifBlank { json.optCleanString("id") }

                val deviceCredential = json.optCleanString("device_token")
                    .ifBlank { json.optCleanString("deviceToken") }
                    .ifBlank { json.optCleanString("deviceCredential") }
                    .ifBlank { json.optCleanString("device_credential") }
                    .ifBlank { json.optCleanString("credential") }
                    .ifBlank { json.optCleanString("accessToken") }
                    .ifBlank { json.optCleanString("apiKey") }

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
                val tokenType = (tokenObj?.optCleanString("type") ?: "")
                    .ifBlank { json.optCleanString("tokenType") }
                    .ifBlank { json.optCleanString("token_type") }
                    .ifBlank { "permanent" }

                val usageCount = if (tokenObj != null) {
                    tokenObj.optInt("usageCount", tokenObj.optInt("uses", 1))
                } else {
                    json.optInt("tokenUsageCount", json.optInt("usageCount", json.optInt("uses", 1)))
                }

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

                // ---- A partir de aquí el enrolamiento YA está guardado: nada debe convertirlo en Failure ----

                val policyError: String? = runCatching { applyPolicyJson(policyObj) }
                    .exceptionOrNull()
                    ?.let { it.message ?: "Error aplicando política inicial" }

                // ADB permanente solo en debug; en release lo decide la política del servidor
                if (BuildConfig.DEBUG && isQrEnrollment) {
                    runCatching { policyManager.enableAdbAlwaysActive(true) }
                }

                if (policyObj.length() > 0) {
                    runCatching {
                        MdmSyncEngine(appContext).postPolicyStatus(
                            record = record,
                            revision = revision,
                            status = if (policyError == null) "applied" else "failed",
                            error = policyError
                        )
                    }
                }
                runCatching { ReportWorker.schedule(appContext) }
                runCatching { MdmeuStore.refreshAll(appContext) }

                val reusedNote = if (reused) " · Dispositivo existente reutilizado" else ""
                val methodLabel = if (isQrEnrollment) "QR" else "Token"
                val policyNote = if (policyError == null) "" else " · Política con errores: $policyError"
                MdmeuStore.addAudit(
                    appContext,
                    "Enrolamiento",
                    "Dispositivo vinculado ($deviceId) · Política rev. $revision · Método: $methodLabel$reusedNote$policyNote",
                    policyError == null
                )

                val tokenNote = if (record.tokenConsumed) {
                    "Token de un solo uso consumido."
                } else {
                    "Token permanente activo (usos: ${record.tokenUsageCount})."
                }
                val reusedLabel = if (reused) " (dispositivo reutilizado)" else ""
                val policyWarning = if (policyError == null) "" else " Atención: la política inicial se aplicó con errores."
                EnrollmentResult.Success(
                    record = record,
                    message = "Dispositivo enrolado$reusedLabel ($deviceId) con política rev. $revision. $tokenNote$policyWarning"
                )
            }
        } catch (e: Exception) {
            val msg = "No se pudo conectar con el servidor: ${e.message ?: "error de red"}"
            MdmeuStore.addAudit(appContext, "Enrolamiento", msg, false)
            EnrollmentResult.Failure(msg)
        }
    }

    /**
     * Extrae un mensaje legible de la respuesta de error.
     * Soporta el formato de validación de Laravel: {"message": "...", "errors": {"campo": ["..."]}}
     */
    private fun extractServerMessage(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        val errJson = runCatching { JSONObject(rawBody) }.getOrNull() ?: return ""
        val firstFieldError = errJson.optJSONObject("errors")?.let { errors ->
            val keys = errors.keys()
            if (keys.hasNext()) errors.optJSONArray(keys.next())?.optString(0, "").orEmpty() else ""
        }.orEmpty()
        return firstFieldError.trim()
            .ifBlank { errJson.optCleanString("error") }
            .ifBlank { errJson.optCleanString("message") }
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

    // ---------------------------------------------------------------------
    // Aplicación de política
    // ---------------------------------------------------------------------

    /**
     * Aplica la política completa. Cada sección se ejecuta de forma independiente:
     * si una falla, las demás se siguen aplicando. Al final, si hubo errores,
     * lanza IllegalStateException con el resumen (mismo contrato que antes: lanza si algo falló).
     */
    internal fun applyPolicyJson(policyObj: JSONObject) {
        val policyMgr = PolicyManager(appContext)
        val errors = mutableListOf<String>()

        fun step(name: String, block: () -> Unit) {
            runCatching(block).onFailure {
                errors += "$name: ${it.message ?: it.javaClass.simpleName}"
            }
        }

        step("kiosk") {
            if (policyObj.has("kioskModeEnabled") || policyObj.has("kiosk_mode")) {
                val kiosk = policyObj.optBoolean("kioskModeEnabled", policyObj.optBoolean("kiosk_mode", false))
                policyMgr.setKioskMode(null, kiosk)
            }
        }

        step("allowedPackages") {
            val allowed = (policyObj.optJSONArray("allowedPackages")
                ?: policyObj.optJSONArray("allowed_packages")).toPackageList()
            allowed.forEach { pkg -> MdmeuStore.toggleAppAllowedInKiosk(appContext, pkg, true) }
        }

        step("blacklist") {
            val blocked = (policyObj.optJSONArray("blacklist")
                ?: policyObj.optJSONArray("blockedPackages")
                ?: policyObj.optJSONArray("blocked_packages")).toPackageList()
            blocked.forEach { pkg -> MdmeuStore.addManualBlacklistPackage(appContext, pkg) }
        }

        step("hiddenPackages") {
            val hidden = (policyObj.optJSONArray("hiddenPackages")
                ?: policyObj.optJSONArray("hidden_packages")).toPackageList()
            hidden.forEach { pkg -> MdmeuStore.setAppBlacklistAction(appContext, pkg, BlacklistAction.HIDE) }
        }

        step("camera") {
            if (policyObj.has("cameraDisabled") || policyObj.has("camera_disabled")) {
                val cam = policyObj.optBoolean("cameraDisabled", policyObj.optBoolean("camera_disabled", false))
                policyMgr.setCameraDisabled(cam)
            }
        }

        step("screenCapture") {
            if (policyObj.has("screenCaptureDisabled") || policyObj.has("screen_capture_disabled")) {
                val cap = policyObj.optBoolean(
                    "screenCaptureDisabled",
                    policyObj.optBoolean("screen_capture_disabled", false)
                )
                policyMgr.setScreenCaptureDisabled(cap)
            }
        }

        step("deviceLock") {
            if (policyObj.has("deviceLocked") || policyObj.has("device_locked")) {
                val locked = policyObj.optBoolean("deviceLocked", policyObj.optBoolean("device_locked", false))
                val reason = policyObj.optCleanString("lockReason")
                    .ifBlank { policyObj.optCleanString("lock_reason") }
                if (locked) policyMgr.lockDeviceNow(reason) else policyMgr.unlockDevice()
            }
        }

        // Restricciones: objeto {"DISALLOW_SAFE_BOOT": true} o arreglo ["DISALLOW_SAFE_BOOT"]
        step("restrictions") {
            val restrObj = policyObj.optJSONObject("restrictions")
            if (restrObj != null) {
                val keys = restrObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    runCatching { policyMgr.setUserRestriction(key, restrObj.optBoolean(key, true)) }
                        .onFailure { errors += "restriction $key: ${it.message ?: it.javaClass.simpleName}" }
                }
            } else {
                policyObj.optJSONArray("restrictions").toPackageList().forEach { key ->
                    runCatching { policyMgr.setUserRestriction(key, true) }
                        .onFailure { errors += "restriction $key: ${it.message ?: it.javaClass.simpleName}" }
                }
            }
        }

        step("privateDns") {
            val dnsHost = policyObj.optCleanString("privateDnsHost")
                .ifBlank { policyObj.optCleanString("private_dns_host") }
            val dnsModeRaw = policyObj.optCleanString("privateDnsMode")
                .ifBlank { policyObj.optCleanString("private_dns_mode") }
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
        }

        step("adb") {
            if (policyObj.optBoolean("adbAlwaysActive", false) || policyObj.optBoolean("adb_always_active", false)) {
                policyMgr.enableAdbAlwaysActive(true)
            }
        }

        step("alwaysOnVpn") {
            val vpnPkg = policyObj.optCleanString("alwaysOnVpnPackage")
                .ifBlank { policyObj.optCleanString("always_on_vpn_package") }
            if (vpnPkg.isNotBlank()) {
                val vpnLockdown = policyObj.optBoolean(
                    "alwaysOnVpnLockdown",
                    policyObj.optBoolean("always_on_vpn_lockdown", false)
                )
                policyMgr.applyAlwaysOnVpn(vpnPkg, vpnLockdown)
            }
        }

        step("syncPackagePolicies") { policyMgr.syncPackagePolicies() }

        if (errors.isNotEmpty()) {
            throw IllegalStateException(errors.joinToString("; "))
        }
    }

    companion object {
        const val DEFAULT_SERVER_URL = SERVER_URL
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val enrollmentInProgress = AtomicBoolean(false)

        /**
         * Valida y normaliza la URL del servidor.
         * Release: solo https y solo exclusiveunlock.xyz (o subdominios).
         * Debug: también http y cualquier host.
         */
        fun validateServerUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) return null
            val parsed = trimmed.toHttpUrlOrNull() ?: return null

            val schemeOk = parsed.scheme == "https" || (BuildConfig.DEBUG && parsed.scheme == "http")
            if (!schemeOk) return null

            val host = parsed.host.lowercase()
            if (host.isBlank()) return null
            val trusted = host == TRUSTED_ROOT_HOST || host.endsWith(".$TRUSTED_ROOT_HOST")
            if (!trusted && !BuildConfig.DEBUG) return null

            return parsed.toString().trimEnd('/')
        }

        fun extractExtrasFromPersistableBundle(extras: PersistableBundle?): Pair<String, String?> {
            if (extras == null) return SERVER_URL to null

            val rawUrl = listOf(
                extras.getString("com.mdmeu.agent.SERVER_URL"),
                extras.getString("SERVER_URL"),
                extras.getString("server_url"),
                extras.getString("serverUrl")
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
            // Si el bundle trae una URL no válida / no confiable se usa el servidor oficial.
            val url = validateServerUrl(rawUrl.ifBlank { SERVER_URL }) ?: SERVER_URL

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
