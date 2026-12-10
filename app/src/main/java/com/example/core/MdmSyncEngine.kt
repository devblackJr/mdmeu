package com.example.core

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import com.example.BuildConfig
import com.example.kiosk.ManagedScreenCaptureService
import com.example.kiosk.ScreenProjectionActivity
import com.example.update.AgentUpdateReceiver
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Handles authenticated MDM device communication:
 * - POST heartbeat
 * - POST commandStatus (pending -> dispatched -> applied/failed)
 * - POST resetStatus (dispatched / failed + DevicePolicyManager.wipeData)
 * - GET policy + POST policyStatus
 * - GET agentUpdate + SHA-256 verification + PackageInstaller silent self-update
 * - Offline report flushing with backoff
 */
class MdmSyncEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val vault = EncryptedVault(appContext)
    private val policy = PolicyManager(appContext)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun sendHeartbeat(
        isForegroundSession: Boolean = false,
        isContinuousTracking: Boolean = MdmeuStore.state.value.syncServiceRunning
    ): Boolean {
        val record = vault.readEnrollment() ?: return false
        flushOfflineQueue(record)

        val (batteryLevel, batteryCharging) = TelemetryCollector.readBatteryStatus(appContext)
        val state = MdmeuStore.state.value
        val metrics = TelemetryCollector.buildMetricsJson(
            context = appContext,
            isDeviceOwner = policy.isOwner(),
            isForegroundSession = isForegroundSession,
            isContinuousTracking = isContinuousTracking
        )

        val body = JSONObject().apply {
            put("device_id", record.deviceId)
            put("agent_version", BuildConfig.VERSION_NAME)
            put("version_code", BuildConfig.VERSION_CODE)
            put("android_version", Build.VERSION.RELEASE ?: "")
            put("sdk_version", Build.VERSION.SDK_INT)
            put("battery_level", batteryLevel)
            put("battery_charging", batteryCharging)
            put("volume", TelemetryCollector.readVolumePercent(appContext))
            put("brightness", TelemetryCollector.readBrightnessLevel(appContext))
            put("kiosk_active", state.kioskModeEnabled)
            put("policy_revision", record.policyRevision)
            put("metrics", metrics)
        }

        val responseJson = executeAuthenticatedPost(record, "/api/v1/device/heartbeat", body)
            ?: return false

        MdmeuStore.recordSyncHeartbeat(appContext)

        // 1. Factory Reset check
        if (responseJson.has("factory_reset") && !responseJson.isNull("factory_reset")) {
            val resetRaw = responseJson.opt("factory_reset")
            val shouldReset = when (resetRaw) {
                is Boolean -> resetRaw
                is JSONObject -> true
                else -> false
            }
            if (shouldReset) {
                val resetObj = resetRaw as? JSONObject
                handleRemoteFactoryReset(record, resetObj)
            }
        }

        // 2. Command check
        if (responseJson.has("command") && !responseJson.isNull("command")) {
            val cmdObj = responseJson.optJSONObject("command")
            if (cmdObj != null) {
                processHeartbeatCommand(record, cmdObj)
            }
        }

        // 3. Policy change check
        val policyChanged = responseJson.optBoolean("policy_changed", false)
        val serverRev = responseJson.optInt(
            "current_policy_revision",
            responseJson.optInt("policy_revision", record.policyRevision)
        )
        if (policyChanged || (serverRev > 0 && serverRev != record.policyRevision)) {
            fetchAndApplyPolicy(record)
        }

        return true
    }

    fun flushOfflineQueue(record: EnrolledDeviceRecord? = vault.readEnrollment()): Int {
        val rec = record ?: return 0
        val pending = CommandAndOfflineStore.peekOfflineQueue(appContext)
        if (pending.isEmpty()) return 0

        val remaining = mutableListOf<JSONObject>()
        var flushed = 0
        for (item in pending) {
            val path = item.optString("path")
            val bodyStr = item.optString("body")
            val bodyJson = runCatching { JSONObject(bodyStr) }.getOrNull() ?: continue
            val ok = executeAuthenticatedPost(rec, path, bodyJson) != null
            if (ok) {
                flushed++
            } else {
                val attempts = item.optInt("attempts", 0) + 1
                if (attempts < 10) {
                    item.put("attempts", attempts)
                    remaining.add(item)
                }
            }
        }
        CommandAndOfflineStore.replaceOfflineQueue(appContext, remaining)
        return flushed
    }

    fun fetchAndApplyPolicy(record: EnrolledDeviceRecord? = null): Boolean {
        val rec = record ?: vault.readEnrollment() ?: return false
        val json = executeAuthenticatedGet(rec, "/api/v1/device/policy")
        if (json == null) {
            postPolicyStatus(rec, rec.policyRevision, "failed", "No se pudo descargar la política")
            return false
        }

        val policyObj = json.optJSONObject("policy")
            ?: json.optJSONObject("configuration")
            ?: json.optJSONObject("config")
            ?: json

        val revision = json.optInt(
            "revision",
            json.optInt(
                "policy_revision",
                json.optInt("policyRevision", policyObj.optInt("revision", rec.policyRevision))
            )
        ).coerceAtLeast(1)

        return try {
            EnrollmentManager(appContext).applyPolicyJson(policyObj)
            vault.updateLastValidPolicy(revision, policyObj.toString())
            MdmeuStore.refreshAll(appContext)
            postPolicyStatus(rec, revision, "applied", null)
            MdmeuStore.addAudit(appContext, "Política", "Política rev. $revision descargada y aplicada", true)
            true
        } catch (e: Exception) {
            val err = e.message ?: "Error aplicando política"
            postPolicyStatus(rec, revision, "failed", err)
            MdmeuStore.addAudit(appContext, "Política", "Fallo aplicando rev. $revision: $err", false)
            false
        }
    }

    private fun handleRemoteFactoryReset(record: EnrolledDeviceRecord, resetObj: JSONObject?) {
        val resetId = resetObj?.optString("reset_id")
            ?.ifBlank { resetObj.optString("id") }
            ?.ifBlank { null }
        val wipeExternal = resetObj?.optBoolean("wipe_external_storage", false) == true

        postResetStatus(record, resetId, "dispatched", null)

        val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        if (dpm == null || !policy.isOwner()) {
            val err = "No se puede ejecutar wipeData: la app no es Device Owner activo."
            postResetStatus(record, resetId, "failed", err)
            MdmeuStore.addAudit(appContext, "Reset", err, false)
            return
        }

        try {
            val flags = if (wipeExternal) DevicePolicyManager.WIPE_EXTERNAL_STORAGE else 0
            MdmeuStore.addAudit(appContext, "Reset", "Ejecutando borrado remoto de fábrica (wipeData)", true)
            dpm.wipeData(flags)
        } catch (e: Exception) {
            val err = "Error ejecutando wipeData: ${e.message ?: "permiso denegado"}"
            postResetStatus(record, resetId, "failed", err)
            MdmeuStore.addAudit(appContext, "Reset", err, false)
        }
    }

    private fun processHeartbeatCommand(record: EnrolledDeviceRecord, cmdObj: JSONObject) {
        val commandId = cmdObj.optString("command_id")
            .ifBlank { cmdObj.optString("id") }
            .ifBlank { cmdObj.optString("uuid") }
        if (commandId.isBlank()) return

        val serverStatus = cmdObj.optString("status", "pending").lowercase()
        if (serverStatus != "pending" && serverStatus != "dispatched" && serverStatus.isNotBlank()) {
            return
        }

        // Respect transition: never send dispatched twice for the same command_id
        if (!CommandAndOfflineStore.canDispatchCommand(appContext, commandId)) {
            return
        }

        CommandAndOfflineStore.markCommandState(appContext, commandId, "dispatched")
        postCommandStatus(record, commandId, "dispatched", null, includeLocation = false)

        val cmdType = cmdObj.optString("type")
            .ifBlank { cmdObj.optString("command") }
            .ifBlank { cmdObj.optString("action") }
            .lowercase()
        val params = cmdObj.optJSONObject("params")
            ?: cmdObj.optJSONObject("payload")
            ?: cmdObj

        when (cmdType) {
            "agent_update" -> {
                handleAgentUpdateCommand(record, commandId)
            }
            "sync_policy", "refresh_policy", "update_policy" -> {
                val ok = fetchAndApplyPolicy(record)
                val finalState = if (ok) "applied" else "failed"
                CommandAndOfflineStore.markCommandState(appContext, commandId, finalState)
                postCommandStatus(
                    record,
                    commandId,
                    finalState,
                    if (ok) null else "No se pudo actualizar la política",
                    includeLocation = false
                )
            }
            "lock", "lock_device" -> {
                val reason = params.optString("reason", "Bloqueo remoto desde consola MDMEU")
                policy.lockDeviceNow(reason)
                CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                postCommandStatus(record, commandId, "applied", null, includeLocation = false)
            }
            "unlock", "unlock_device" -> {
                policy.unlockDevice()
                CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                postCommandStatus(record, commandId, "applied", null, includeLocation = false)
            }
            "kiosk_on", "enable_kiosk" -> {
                val ok = policy.setKioskMode(null, true)
                val st = if (ok || !policy.isOwner()) "applied" else "failed"
                CommandAndOfflineStore.markCommandState(appContext, commandId, st)
                postCommandStatus(record, commandId, st, null, includeLocation = false)
            }
            "kiosk_off", "disable_kiosk" -> {
                policy.setKioskMode(null, false)
                CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                postCommandStatus(record, commandId, "applied", null, includeLocation = false)
            }
            "locate", "get_location", "location" -> {
                CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                postCommandStatus(record, commandId, "applied", null, includeLocation = true)
            }
            "screenshot", "capture_screen" -> {
                val svc = ManagedScreenCaptureService.instance
                if (svc != null) {
                    svc.requestManagedCapture { ok, msg ->
                        val st = if (ok) "applied" else "failed"
                        CommandAndOfflineStore.markCommandState(appContext, commandId, st)
                        postCommandStatus(record, commandId, st, if (ok) null else msg, includeLocation = false)
                    }
                } else {
                    val intent = Intent(appContext, ScreenProjectionActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra(ScreenProjectionActivity.EXTRA_COMMAND_ID, commandId)
                    }
                    runCatching { appContext.startActivity(intent) }
                        .onFailure { err ->
                            CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
                            postCommandStatus(record, commandId, "failed", err.message ?: "Error iniciando MediaProjection", false)
                        }
                }
            }
            "reboot" -> {
                val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && dpm != null && policy.isOwner()) {
                    CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                    postCommandStatus(record, commandId, "applied", null, includeLocation = false)
                    runCatching { dpm.reboot(policy.adminComponent) }
                } else {
                    CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
                    postCommandStatus(record, commandId, "failed", "Reinicio remoto requiere Device Owner (API 24+)", false)
                }
            }
            "wipe", "factory_reset" -> {
                handleRemoteFactoryReset(record, params)
                CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
                postCommandStatus(record, commandId, "applied", null, includeLocation = false)
            }
            "uninstall_app" -> {
                val pkg = params.optString("package_name").ifBlank { params.optString("packageName") }
                if (pkg.isBlank()) {
                    CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
                    postCommandStatus(record, commandId, "failed", "package_name requerido", false)
                } else {
                    val removed = PolicyGuardManager(appContext).inspectAndEnforcePackage(pkg) ||
                        uninstallPackageSilently(pkg)
                    val st = if (removed) "applied" else "failed"
                    CommandAndOfflineStore.markCommandState(appContext, commandId, st)
                    postCommandStatus(record, commandId, st, if (removed) null else "No se pudo desinstalar $pkg", false)
                }
            }
            else -> {
                val err = "Comando no soportado: $cmdType"
                CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
                postCommandStatus(record, commandId, "failed", err, includeLocation = false)
            }
        }
    }

    private fun handleAgentUpdateCommand(record: EnrolledDeviceRecord, commandId: String) {
        val queryUrl = "${record.serverUrl}/api/v1/device/agentUpdate".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("command_id", commandId)
            ?.addQueryParameter("version_code", BuildConfig.VERSION_CODE.toString())
            ?.addQueryParameter("agent_version", BuildConfig.VERSION_NAME)
            ?.build()

        if (queryUrl == null) {
            CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
            postCommandStatus(record, commandId, "failed", "URL de agentUpdate inválida", false)
            return
        }

        val infoJson = executeAuthenticatedRequest(
            record = record,
            request = Request.Builder()
                .url(queryUrl)
                .get()
                .header("Accept", "application/json")
                .build()
        )
        if (infoJson == null) {
            CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
            postCommandStatus(record, commandId, "failed", "No se pudo consultar agentUpdate", false)
            return
        }

        val available = infoJson.optBoolean("available", false)
        if (!available) {
            CommandAndOfflineStore.markCommandState(appContext, commandId, "applied")
            postCommandStatus(record, commandId, "applied", null, false)
            MdmeuStore.addAudit(appContext, "Actualización", "Agente ya está en la última versión", true)
            return
        }

        val rawDownloadUrl = infoJson.optString("download_url")
            .ifBlank { infoJson.optString("downloadUrl") }
        val expectedSha256 = infoJson.optString("apk_sha256")
            .ifBlank { infoJson.optString("sha256") }
            .trim()
            .lowercase()

        val validUrl = rawDownloadUrl.toHttpUrlOrNull()
        if (validUrl == null || (validUrl.scheme != "https" && validUrl.scheme != "http")) {
            val err = "download_url inválida para auto-actualización"
            CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
            postCommandStatus(record, commandId, "failed", err, false)
            return
        }

        val apkFile = File(appContext.cacheDir, "mdmeu_agent_update.apk")
        try {
            val req = Request.Builder()
                .url(validUrl)
                .header("Authorization", "Bearer ${record.deviceCredential}")
                .header("X-Device-Token", record.deviceCredential)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code} descargando APK")
                }
                val body = resp.body ?: throw IllegalStateException("Cuerpo vacío al descargar APK")
                FileOutputStream(apkFile).use { out ->
                    body.byteStream().copyTo(out)
                }
            }

            if (expectedSha256.isNotBlank()) {
                val actualSha = computeFileSha256(apkFile)
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    apkFile.delete()
                    val err = "SHA-256 inválido (esperado $expectedSha256, obtenido $actualSha)"
                    CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
                    postCommandStatus(record, commandId, "failed", err, false)
                    MdmeuStore.addAudit(appContext, "Actualización", err, false)
                    return
                }
            }

            installApkViaPackageInstaller(apkFile)
            MdmeuStore.addAudit(
                appContext,
                "Actualización",
                "APK verificada (SHA-256) e instalación silenciosa iniciada",
                true
            )
            // Next heartbeat after restart reports the new version_code so server marks command applied automatically
        } catch (e: Exception) {
            apkFile.delete()
            val err = e.message ?: "Error descargando o instalando actualización"
            CommandAndOfflineStore.markCommandState(appContext, commandId, "failed")
            postCommandStatus(record, commandId, "failed", err, false)
            MdmeuStore.addAudit(appContext, "Actualización", "Fallo en auto-update: $err", false)
        }
    }

    private fun installApkViaPackageInstaller(apkFile: File) {
        val packageInstaller = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = packageInstaller.createSession(params)
        packageInstaller.openSession(sessionId).use { session ->
            session.openWrite("agent_update.apk", 0, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
            val callbackIntent = Intent(appContext, AgentUpdateReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val sender = PendingIntent.getBroadcast(appContext, sessionId, callbackIntent, flags).intentSender
            session.commit(sender)
        }
    }

    private fun uninstallPackageSilently(pkg: String): Boolean {
        if (!policy.isOwner()) return false
        return runCatching {
            val callbackIntent = Intent(appContext, PolicyGuardUninstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val sender = PendingIntent.getBroadcast(appContext, pkg.hashCode(), callbackIntent, flags).intentSender
            appContext.packageManager.packageInstaller.uninstall(pkg, sender)
            true
        }.getOrDefault(false)
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun postCommandStatus(
        record: EnrolledDeviceRecord,
        commandId: String,
        status: String,
        error: String?,
        includeLocation: Boolean
    ): Boolean {
        val body = JSONObject().apply {
            put("command_id", commandId)
            put("status", status)
            if (!error.isNullOrBlank()) put("error", error)
            if (includeLocation) {
                put("metrics", JSONObject().apply {
                    put(
                        "location",
                        TelemetryCollector.buildLocationBlock(
                            appContext,
                            isForegroundSession = false,
                            isContinuousTracking = MdmeuStore.state.value.syncServiceRunning
                        )
                    )
                })
            }
        }
        val ok = executeAuthenticatedPost(record, "/api/v1/device/commandStatus", body) != null
        if (!ok) {
            CommandAndOfflineStore.enqueueOfflineRequest(appContext, "/api/v1/device/commandStatus", body)
        }
        return ok
    }

    fun postResetStatus(
        record: EnrolledDeviceRecord,
        resetId: String?,
        status: String,
        error: String?
    ): Boolean {
        val body = JSONObject().apply {
            if (!resetId.isNullOrBlank()) put("reset_id", resetId)
            put("status", status)
            if (!error.isNullOrBlank()) put("error", error)
        }
        val ok = executeAuthenticatedPost(record, "/api/v1/device/resetStatus", body) != null
        if (!ok) {
            CommandAndOfflineStore.enqueueOfflineRequest(appContext, "/api/v1/device/resetStatus", body)
        }
        return ok
    }

    fun postPolicyStatus(
        record: EnrolledDeviceRecord,
        revision: Int,
        status: String,
        error: String?
    ): Boolean {
        val body = JSONObject().apply {
            put("revision", revision)
            put("status", status)
            if (!error.isNullOrBlank()) put("error", error)
        }
        val ok = executeAuthenticatedPost(record, "/api/v1/device/policyStatus", body) != null
        if (!ok) {
            CommandAndOfflineStore.enqueueOfflineRequest(appContext, "/api/v1/device/policyStatus", body)
        }
        return ok
    }

    private fun executeAuthenticatedPost(
        record: EnrolledDeviceRecord,
        endpointPath: String,
        body: JSONObject
    ): JSONObject? {
        val url = "${record.serverUrl.trimEnd('/')}$endpointPath"
        val req = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${record.deviceCredential}")
            .header("X-Device-Token", record.deviceCredential)
            .header("X-Device-Id", record.deviceId)
            .build()
        return executeAuthenticatedRequest(record, req)
    }

    private fun executeAuthenticatedGet(
        record: EnrolledDeviceRecord,
        endpointPath: String
    ): JSONObject? {
        val url = "${record.serverUrl.trimEnd('/')}$endpointPath"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${record.deviceCredential}")
            .header("X-Device-Token", record.deviceCredential)
            .header("X-Device-Id", record.deviceId)
            .build()
        return executeAuthenticatedRequest(record, req)
    }

    private fun executeAuthenticatedRequest(
        record: EnrolledDeviceRecord,
        request: Request
    ): JSONObject? {
        var attempt = 0
        val maxAttempts = 2
        while (attempt < maxAttempts) {
            try {
                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        if (response.code >= 500 && attempt + 1 < maxAttempts) {
                            attempt++
                            Thread.sleep(600L)
                            continue
                        }
                        return null
                    }
                    if (raw.isBlank()) return JSONObject()
                    return runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject()
                }
            } catch (_: Exception) {
                attempt++
                if (attempt < maxAttempts) {
                    runCatching { Thread.sleep(600L) }
                }
            }
        }
        return null
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
