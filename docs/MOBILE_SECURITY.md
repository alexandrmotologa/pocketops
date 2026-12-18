# Mobile and Relay Security Model

PocketOps handles financial refunds, payroll exceptions, supplier purchase orders, and production deployment overrides. Both the Android client and the Go relay enforce defense-in-depth controls.

## Android Client Controls

1. **Network Security Configuration**: `res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="false"` globally and restricts cleartext HTTP strictly to `10.0.2.2`, `127.0.0.1`, and `localhost` for local emulator development.
2. **Biometric and PIN Gating**:
   - Items classified as `CRITICAL` (and any SLA-expired item) cannot be approved with a single tap.
   - The client invokes `BiometricPrompt` (`BIOMETRIC_STRONG | BIOMETRIC_WEAK`) when enrolled hardware is present.
   - When biometric sensors are absent or unavailable (such as standard emulators), or when the user selects PIN fallback, the app prompts for a 4-digit PIN.
3. **Salted PBKDF2 PIN Storage and Lockout**:
   - The 4-digit PIN is never stored in plaintext. `PinHasher` generates a 16-byte random salt via `SecureRandom` and derives a 256-bit key using `PBKDF2WithHmacSHA256` (100,000 iterations), comparing hashes in constant time.
   - Hash and lockout state are stored via `EncryptedSharedPreferences` backed by Android Keystore (`AES256_GCM` / `AES256_SIV`).
   - Five consecutive invalid PIN entries trigger a 30-second persisted cooldown timer.
4. **Zero Hardcoded Secrets**: Relay URLs and optional Bearer tokens are configured at runtime in `MobileSettingsScreen`, never baked into `BuildConfig` or committed to version control.

## Go Relay Server Controls

1. **Anti-SSRF Callback Protection**:
   - Callback URLs are parsed and validated to permit only `http` or `https` schemes.
   - A custom `net.Dialer` control hook resolves and inspects destination IP addresses at connection time to prevent DNS rebinding.
   - Loopback (`127.0.0.0/8`, `::1`), private networks (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7`), and link-local/cloud metadata ranges (`169.254.0.0/16`, `fe80::/10`) are blocked by default.
   - Setting `POCKETOPS_ALLOW_LOCAL_CALLBACKS=true` permits loopback addresses for local integration testing while continuing to block `169.254.169.254` and private non-loopback subnets.
2. **HMAC-SHA256 Outbound Signatures**:
   - Every outbound callback carries `X-PocketOps-Timestamp`, `X-PocketOps-Action-Id`, and `X-PocketOps-Signature: t=<unix>,v1=<hex_hmac_sha256>`.
   - Receivers verify the signature over `<timestamp>.<raw_body>` with constant-time comparison (`hmac.Equal`) and reject stale timestamps.
3. **Rate Limiting and Input Validation**:
   - All JSON payloads enforce size limits (`1 MiB` max) and strict field validation.
   - Per-IP token-bucket rate limiting guards `/api/events/inject` and `/api/approvals/{id}/decide`.
