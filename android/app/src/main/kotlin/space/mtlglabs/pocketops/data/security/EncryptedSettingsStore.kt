package space.mtlglabs.pocketops.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import space.mtlglabs.pocketops.domain.RelaySettings
import space.mtlglabs.pocketops.domain.RelayUrlValidation
import space.mtlglabs.pocketops.domain.RelayUrlValidator

/**
 * Keystore-backed storage for Relay settings, API bearer token, and salted PIN hash state.
 */
@Suppress("DEPRECATION")
class EncryptedSettingsStore(context: Context) : PinStorage {

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "pocketops_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val _settings = MutableStateFlow(readSettings())
    val settingsFlow: StateFlow<RelaySettings> = _settings.asStateFlow()

    private fun readSettings(): RelaySettings {
        val rawUrl = prefs.getString(KEY_RELAY_URL, DEFAULT_RELAY_URL) ?: DEFAULT_RELAY_URL
        return RelaySettings(
            relayBaseUrl = normalizeBaseUrl(rawUrl),
            apiToken = prefs.getString(KEY_API_TOKEN, "") ?: "",
            operatorName = prefs.getString(KEY_OPERATOR, "alex.m@mtlglabs.space")
                ?: "alex.m@mtlglabs.space",
            biometricEnabled = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true),
            simulateOffline = prefs.getBoolean(KEY_SIMULATE_OFFLINE, false),
            hasConfiguredPin = loadPinRecord() != null
        )
    }

    fun updateSettings(transform: (RelaySettings) -> RelaySettings) {
        val next = transform(_settings.value)
        val cleanUrl = normalizeBaseUrl(next.relayBaseUrl)
        prefs.edit()
            .putString(KEY_RELAY_URL, cleanUrl)
            .putString(KEY_API_TOKEN, next.apiToken.trim())
            .putString(KEY_OPERATOR, next.operatorName.trim().ifEmpty { "mobile-approver" })
            .putBoolean(KEY_BIOMETRIC_ENABLED, next.biometricEnabled)
            .putBoolean(KEY_SIMULATE_OFFLINE, next.simulateOffline)
            .apply()
        _settings.value = readSettings()
    }

    override fun loadPinRecord(): PinRecord? {
        val salt = prefs.getString(KEY_PIN_SALT, null) ?: return null
        val hash = prefs.getString(KEY_PIN_HASH, null) ?: return null
        return PinRecord(
            saltBase64 = salt,
            hashBase64 = hash,
            failedAttempts = prefs.getInt(KEY_PIN_ATTEMPTS, 0),
            lockedUntilEpochMs = prefs.getLong(KEY_PIN_LOCKED_UNTIL, 0L)
        )
    }

    override fun savePinRecord(record: PinRecord) {
        prefs.edit()
            .putString(KEY_PIN_SALT, record.saltBase64)
            .putString(KEY_PIN_HASH, record.hashBase64)
            .putInt(KEY_PIN_ATTEMPTS, record.failedAttempts)
            .putLong(KEY_PIN_LOCKED_UNTIL, record.lockedUntilEpochMs)
            .apply()
        _settings.value = readSettings()
    }

    override fun clearPinRecord() {
        prefs.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_ATTEMPTS)
            .remove(KEY_PIN_LOCKED_UNTIL)
            .apply()
        _settings.value = readSettings()
    }

    companion object {
        const val DEFAULT_RELAY_URL = "http://10.0.2.2:8088"
        private const val KEY_RELAY_URL = "relay_url"
        private const val KEY_API_TOKEN = "api_token"
        private const val KEY_OPERATOR = "operator_name"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val KEY_SIMULATE_OFFLINE = "simulate_offline"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_ATTEMPTS = "pin_attempts"
        private const val KEY_PIN_LOCKED_UNTIL = "pin_locked_until"

        fun normalizeBaseUrl(raw: String): String {
            return when (val res = RelayUrlValidator.validate(raw)) {
                is RelayUrlValidation.Valid -> res.normalizedUrl
                is RelayUrlValidation.Invalid -> {
                    val trimmed = raw.trim().trimEnd('/')
                    if (trimmed.isEmpty()) DEFAULT_RELAY_URL else trimmed
                }
            }
        }
    }
}
