package com.example.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class EnrolledDeviceRecord(
    val serverUrl: String,
    val deviceId: String,
    val deviceCredential: String,
    val policyRevision: Int,
    val lastValidPolicyJson: String,
    val tokenType: String,
    val tokenUsageCount: Int,
    val tokenConsumed: Boolean,
    val enrolledAtMs: Long
)

/**
 * Hardware-backed AES-256-GCM encrypted local vault using AndroidKeyStore.
 * Stores server URL, device ID, unique device credential, token metadata, and last valid policy.
 */
class EncryptedVault(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveEnrollment(record: EnrolledDeviceRecord): Boolean {
        return try {
            prefs.edit()
                .putString(KEY_SERVER_URL, encrypt(record.serverUrl))
                .putString(KEY_DEVICE_ID, encrypt(record.deviceId))
                .putString(KEY_CREDENTIAL, encrypt(record.deviceCredential))
                .putString(KEY_POLICY_REV, encrypt(record.policyRevision.toString()))
                .putString(KEY_LAST_POLICY, encrypt(record.lastValidPolicyJson))
                .putString(KEY_TOKEN_TYPE, encrypt(record.tokenType))
                .putString(KEY_TOKEN_USES, encrypt(record.tokenUsageCount.toString()))
                .putString(KEY_TOKEN_CONSUMED, encrypt(record.tokenConsumed.toString()))
                .putString(KEY_ENROLLED_AT, encrypt(record.enrolledAtMs.toString()))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun readEnrollment(): EnrolledDeviceRecord? {
        val encUrl = prefs.getString(KEY_SERVER_URL, null) ?: return null
        val encDeviceId = prefs.getString(KEY_DEVICE_ID, null) ?: return null
        val encCredential = prefs.getString(KEY_CREDENTIAL, null) ?: return null
        return try {
            val serverUrl = decrypt(encUrl)
            val deviceId = decrypt(encDeviceId)
            val credential = decrypt(encCredential)
            if (serverUrl.isBlank() || deviceId.isBlank() || credential.isBlank()) return null

            val rev = decryptOrDefault(KEY_POLICY_REV, "1").toIntOrNull() ?: 1
            val policyJson = decryptOrDefault(KEY_LAST_POLICY, "{}")
            val tokenType = decryptOrDefault(KEY_TOKEN_TYPE, "permanent")
            val tokenUses = decryptOrDefault(KEY_TOKEN_USES, "1").toIntOrNull() ?: 1
            val tokenConsumed = decryptOrDefault(KEY_TOKEN_CONSUMED, "false").toBooleanStrictOrNull() ?: false
            val enrolledAt = decryptOrDefault(KEY_ENROLLED_AT, "0").toLongOrNull() ?: 0L

            EnrolledDeviceRecord(
                serverUrl = serverUrl,
                deviceId = deviceId,
                deviceCredential = credential,
                policyRevision = rev,
                lastValidPolicyJson = policyJson,
                tokenType = tokenType,
                tokenUsageCount = tokenUses,
                tokenConsumed = tokenConsumed,
                enrolledAtMs = enrolledAt
            )
        } catch (_: Exception) {
            null
        }
    }

    fun updateLastValidPolicy(revision: Int, policyJson: String): Boolean {
        return try {
            prefs.edit()
                .putString(KEY_POLICY_REV, encrypt(revision.toString()))
                .putString(KEY_LAST_POLICY, encrypt(policyJson))
                .apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isEnrolled(): Boolean = readEnrollment() != null

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun decryptOrDefault(key: String, default: String): String {
        val raw = prefs.getString(key, null) ?: return default
        return runCatching { decrypt(raw) }.getOrDefault(default)
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(payload: String): String {
        val parts = payload.split(':', limit = 2)
        require(parts.size == 2) { "Invalid encrypted payload format" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "mdmeu_vault_aes256_gcm"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PREFS_NAME = "mdmeu_encrypted_vault"

        const val KEY_SERVER_URL = "enc_server_url"
        const val KEY_DEVICE_ID = "enc_device_id"
        const val KEY_CREDENTIAL = "enc_device_credential"
        const val KEY_POLICY_REV = "enc_policy_revision"
        const val KEY_LAST_POLICY = "enc_last_valid_policy"
        const val KEY_TOKEN_TYPE = "enc_token_type"
        const val KEY_TOKEN_USES = "enc_token_usage_count"
        const val KEY_TOKEN_CONSUMED = "enc_token_consumed"
        const val KEY_ENROLLED_AT = "enc_enrolled_at"
    }
}
