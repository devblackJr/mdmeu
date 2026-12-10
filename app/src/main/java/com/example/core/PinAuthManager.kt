package com.example.core

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64

sealed interface PinVerifyResult {
    data object Success : PinVerifyResult
    data class Invalid(val remainingAttempts: Int) : PinVerifyResult
    data class LockedOut(val secondsRemaining: Long) : PinVerifyResult
}

class PinAuthManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("mdmeu_pin_prefs", Context.MODE_PRIVATE)

    fun isPinConfigured(): Boolean =
        !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun configurePin(pin: String): Boolean {
        if (pin.length !in 4..6 || !pin.all { it.isDigit() }) return false
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hash = hashPin(pin, salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, saltB64)
            .putString(KEY_PIN_HASH, hash)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKED_UNTIL_MS, 0L)
            .apply()
        return true
    }

    fun verifyPin(pin: String): PinVerifyResult {
        val now = System.currentTimeMillis()
        val lockedUntil = prefs.getLong(KEY_LOCKED_UNTIL_MS, 0L)
        if (lockedUntil > now) {
            val secs = ((lockedUntil - now) / 1000L).coerceAtLeast(1L)
            return PinVerifyResult.LockedOut(secs)
        }

        val saltB64 = prefs.getString(KEY_PIN_SALT, null)
        val storedHash = prefs.getString(KEY_PIN_HASH, null)
        if (saltB64.isNullOrBlank() || storedHash.isNullOrBlank()) {
            return PinVerifyResult.Invalid(MAX_ATTEMPTS)
        }

        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val candidateHash = hashPin(pin, salt)
        return if (MessageDigest.isEqual(candidateHash.toByteArray(), storedHash.toByteArray())) {
            prefs.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKED_UNTIL_MS, 0L)
                .apply()
            PinVerifyResult.Success
        } else {
            val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            if (attempts >= MAX_ATTEMPTS) {
                prefs.edit()
                    .putInt(KEY_FAILED_ATTEMPTS, 0)
                    .putLong(KEY_LOCKED_UNTIL_MS, now + LOCKOUT_DURATION_MS)
                    .apply()
                PinVerifyResult.LockedOut(LOCKOUT_DURATION_MS / 1000L)
            } else {
                prefs.edit().putInt(KEY_FAILED_ATTEMPTS, attempts).apply()
                PinVerifyResult.Invalid(MAX_ATTEMPTS - attempts)
            }
        }
    }

    fun clearPin() {
        prefs.edit().clear().apply()
    }

    private fun hashPin(pin: String, salt: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    private companion object {
        const val KEY_PIN_SALT = "pin_salt"
        const val KEY_PIN_HASH = "pin_hash"
        const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        const val KEY_LOCKED_UNTIL_MS = "locked_until_ms"
        const val MAX_ATTEMPTS = 5
        const val LOCKOUT_DURATION_MS = 30_000L
    }
}
