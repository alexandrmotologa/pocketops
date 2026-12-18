package space.mtlglabs.pocketops.domain

import java.net.URI
import java.util.Locale

sealed interface RelayUrlValidation {
    data class Valid(val normalizedUrl: String) : RelayUrlValidation
    data class Invalid(val message: String) : RelayUrlValidation
}

/**
 * Validates companion relay endpoint URLs against syntax and Android cleartext security policy.
 */
object RelayUrlValidator {

    private val cleartextAllowedHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")

    fun validate(rawInput: String): RelayUrlValidation {
        val trimmed = rawInput.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return RelayUrlValidation.Invalid("Relay URL cannot be empty.")
        }

        val withScheme = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull()
            ?: return RelayUrlValidation.Invalid("Malformed relay URL syntax.")

        val scheme = uri.scheme?.lowercase(Locale.US) ?: ""
        if (scheme != "http" && scheme != "https") {
            return RelayUrlValidation.Invalid("Only http:// (local) and https:// URLs are supported.")
        }

        val host = uri.host?.lowercase(Locale.US) ?: ""
        if (host.isEmpty()) {
            return RelayUrlValidation.Invalid("Relay URL must include a valid hostname or IP.")
        }
        if (uri.userInfo != null) {
            return RelayUrlValidation.Invalid("Credentials inside the relay URL are not allowed.")
        }
        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) {
            return RelayUrlValidation.Invalid("Port must be between 1 and 65535.")
        }

        if (scheme == "http" && host !in cleartextAllowedHosts) {
            return RelayUrlValidation.Invalid(
                "Cleartext http:// is restricted to 10.0.2.2, 127.0.0.1, or localhost. Use https:// for remote hosts."
            )
        }

        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val pathPart = uri.rawPath?.trimEnd('/').orEmpty()
        return RelayUrlValidation.Valid("$scheme://$host$portPart$pathPart")
    }
}
