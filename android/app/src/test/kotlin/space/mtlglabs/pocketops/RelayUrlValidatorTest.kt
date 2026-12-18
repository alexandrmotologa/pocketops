package space.mtlglabs.pocketops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import space.mtlglabs.pocketops.domain.RelayUrlValidation
import space.mtlglabs.pocketops.domain.RelayUrlValidator

class RelayUrlValidatorTest {

    @Test
    fun acceptsLocalCleartextAndRemoteHttps() {
        assertEquals(
            RelayUrlValidation.Valid("http://10.0.2.2:8088"),
            RelayUrlValidator.validate("http://10.0.2.2:8088/")
        )
        assertEquals(
            RelayUrlValidation.Valid("http://127.0.0.1:8088"),
            RelayUrlValidator.validate("127.0.0.1:8088")
        )
        assertEquals(
            RelayUrlValidation.Valid("https://relay.mtlglabs.space"),
            RelayUrlValidator.validate("https://relay.mtlglabs.space/")
        )
    }

    @Test
    fun rejectsRemoteCleartextEmptyAndMalformedUrls() {
        assertTrue(RelayUrlValidator.validate("") is RelayUrlValidation.Invalid)
        assertTrue(RelayUrlValidator.validate("http://relay.example.com:8088") is RelayUrlValidation.Invalid)
        assertTrue(RelayUrlValidator.validate("ftp://10.0.2.2:8088") is RelayUrlValidation.Invalid)
        assertTrue(RelayUrlValidator.validate("https://user:pass@relay.example.com") is RelayUrlValidation.Invalid)
        assertTrue(RelayUrlValidator.validate("http://not a valid url") is RelayUrlValidation.Invalid)
    }
}
