package space.mtlglabs.pocketops.data.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PinRecord(
    val saltBase64: String,
    val hashBase64: String,
    val failedAttempts: Int = 0,
    val lockedUntilEpochMs: Long = 0L
)

interface PinStorage {
    fun loadPinRecord(): PinRecord?
    fun savePinRecord(record: PinRecord)
    fun clearPinRecord()
}

sealed interface PinVerifyResult {
    data object Success : PinVerifyResult
    data object NotConfigured : PinVerifyResult
    data class Invalid(val remainingAttempts: Int) : PinVerifyResult
    data class LockedOut(val remainingSeconds: Long) : PinVerifyResult
}

/**
 * Derives and verifies 4-digit Critical Approval PINs using PBKDF2-HMAC-SHA256
 * with a per-PIN 16-byte random salt and a persisted 5-attempt lockout window.
 */
class PinHasher(
    private val storage: PinStorage,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val MAX_ATTEMPTS = 5
        const val LOCKOUT_DURATION_MS = 30_000L
        private const val ITERATIONS = 100_000
        private const val KEY_LENGTH_BITS = 256
        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        const val DEFAULT_DEMO_PIN = "2580"
    }

    fun isPinConfigured(): Boolean = storage.loadPinRecord() != null

    fun ensureDefaultPinIfUnset() {
        if (!isPinConfigured()) {
            setPin(DEFAULT_DEMO_PIN)
        }
    }

    fun setPin(pin: String) {
        require(isValidPinFormat(pin)) { "PIN must be exactly 4 digits." }
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val hash = deriveKey(pin.toCharArray(), salt)
        storage.savePinRecord(
            PinRecord(
                saltBase64 = Base64.getEncoder().encodeToString(salt),
                hashBase64 = Base64.getEncoder().encodeToString(hash),
                failedAttempts = 0,
                lockedUntilEpochMs = 0L
            )
        )
    }

    fun verifyPin(pin: String): PinVerifyResult {
        val record = storage.loadPinRecord() ?: return PinVerifyResult.NotConfigured
        val now = clock()
        if (record.lockedUntilEpochMs > now) {
            val remainingSec = ((record.lockedUntilEpochMs - now) + 999L) / 1000L
            return PinVerifyResult.LockedOut(remainingSec)
        }

        val salt = Base64.getDecoder().decode(record.saltBase64)
        val expectedHash = Base64.getDecoder().decode(record.hashBase64)
        val candidateHash = deriveKey(pin.toCharArray(), salt)

        return if (MessageDigest.isEqual(candidateHash, expectedHash)) {
            storage.savePinRecord(record.copy(failedAttempts = 0, lockedUntilEpochMs = 0L))
            PinVerifyResult.Success
        } else {
            val nextAttempts = record.failedAttempts + 1
            if (nextAttempts >= MAX_ATTEMPTS) {
                storage.savePinRecord(
                    record.copy(
                        failedAttempts = 0,
                        lockedUntilEpochMs = now + LOCKOUT_DURATION_MS
                    )
                )
                PinVerifyResult.LockedOut(LOCKOUT_DURATION_MS / 1000L)
            } else {
                storage.savePinRecord(
                    record.copy(
                        failedAttempts = nextAttempts,
                        lockedUntilEpochMs = 0L
                    )
                )
                PinVerifyResult.Invalid(MAX_ATTEMPTS - nextAttempts)
            }
        }
    }

    fun isValidPinFormat(pin: String): Boolean = pin.length == 4 && pin.all { it.isDigit() }

    private fun deriveKey(pinChars: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pinChars, salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
