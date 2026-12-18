package space.mtlglabs.pocketops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import space.mtlglabs.pocketops.data.security.PinHasher
import space.mtlglabs.pocketops.data.security.PinRecord
import space.mtlglabs.pocketops.data.security.PinStorage
import space.mtlglabs.pocketops.data.security.PinVerifyResult

private class InMemoryPinStorage : PinStorage {
    var record: PinRecord? = null
    override fun loadPinRecord(): PinRecord? = record
    override fun savePinRecord(record: PinRecord) { this.record = record }
    override fun clearPinRecord() { record = null }
}

class PinHasherTest {

    @Test
    fun saltedPbkdf2HashVerifiesAndRotatesSalt() {
        val storage = InMemoryPinStorage()
        val hasher = PinHasher(storage)

        hasher.setPin("4917")
        val firstSalt = storage.record!!.saltBase64
        assertNotEquals("4917", storage.record!!.hashBase64)
        assertEquals(PinVerifyResult.Success, hasher.verifyPin("4917"))

        hasher.setPin("4917")
        val secondSalt = storage.record!!.saltBase64
        assertNotEquals(firstSalt, secondSalt)
    }

    @Test
    fun fiveWrongAttemptsTriggerThirtySecondLockout() {
        var now = 1_000_000L
        val storage = InMemoryPinStorage()
        val hasher = PinHasher(storage) { now }
        hasher.setPin("2580")

        for (remaining in 4 downTo 1) {
            val res = hasher.verifyPin("0000")
            assertEquals(PinVerifyResult.Invalid(remaining), res)
        }

        val locked = hasher.verifyPin("0000")
        assertTrue(locked is PinVerifyResult.LockedOut)
        assertEquals(30L, (locked as PinVerifyResult.LockedOut).remainingSeconds)

        // Even correct PIN is rejected during cooldown
        val duringCooldown = hasher.verifyPin("2580")
        assertTrue(duringCooldown is PinVerifyResult.LockedOut)

        // Advance clock past 30s cooldown
        now += 31_000L
        assertEquals(PinVerifyResult.Success, hasher.verifyPin("2580"))
    }
}
