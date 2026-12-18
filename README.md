# PocketOps

Native Android (`Kotlin`, `Jetpack Compose`, `Material 3`, `Room`, `BiometricPrompt`) Human-in-the-Loop mobile approval hub paired with a Go 1.27 companion sync relay (`server/`).

PocketOps lets managers inspect paused enterprise AI and n8n workflow decisions on mobile, compare proposed actions against company policy caps, edit outbound customer or employee replies inline, authorize high-risk operations through biometric or salted PIN verification, and sync signed decisions offline-first back to backend workflows.

## Ecosystem Positioning

An audit across existing projects in `B:\workgit` confirms zero overlap:

- `oneira`, `soma`, `soma-workouts`, and `aislesyncapp` are consumer sleep, nutrition, fitness, and grocery mobile apps.
- `blepulse`, `privacymesh`, and `stealth-voice-copilot` are Bluetooth diagnostics, privacy networking, and voice utilities on Android.
- `flowweaver`, `hookrelay`, `hook-trap`, and `n8nflow-guard` are server-side Go or Python webhook reliability proxies, outbound delivery engines, request inspectors, and static n8n JSON linters.
- `pocketops` is a dedicated native Android Kotlin and Jetpack Compose enterprise approval client paired with a Go sync relay for mobile human-in-the-loop authorization, offline outbox queuing, and HMAC-signed callback dispatch.

## Core Capabilities

- **Risk-Tiered Approval Gate**: Separates `STANDARD` approvals (one-tap approval or rejection) from `CRITICAL` approvals (`BiometricPrompt` with salted `PBKDF2WithHmacSHA256` 4-digit PIN fallback and 5-attempt lockout).
- **Policy Diff and Editable Replies**: Displays proposed AI actions alongside company policy limits, confidence scores, SLA countdown timers, and an inline editable reply field before confirmation.
- **Offline-First Room Outbox**: Queues decisions in `pending_sync_actions` with client-generated UUID `actionId` values when offline and replays them idempotently (`200 OK` replay or `409 Conflict` state reconciliation) when connectivity returns.
- **Go 1.27 Companion Relay (`server/`)**: Persists approvals, receipts, and callback deliveries in SQLite WAL mode, streams live updates over SSE (`/api/events/stream`), evaluates deterministic policy rules (with optional schema-validated LLM enrichment), and dispatches HMAC-SHA256 signed callbacks protected by anti-SSRF IP filtering.

## Repository Layout

```text
pocketops/
├── android/                     # Native Android Kotlin + Jetpack Compose app
│   ├── app/src/main/
│   │   ├── res/xml/network_security_config.xml
│   │   └── java/space/mtlglabs/pocketops/
│   │       ├── data/            # Room DB, Retrofit API, SSE client, SyncRepository, PinHasher
│   │       ├── domain/          # Approval models, RiskPolicyEngine
│   │       └── ui/              # Queue, DecisionDetail, AuditHistory, Settings, Theme
│   └── app/src/test/            # JVM unit tests
├── server/                      # Go 1.27 Sync Relay API + SQLite WAL
│   ├── cmd/pocketops-relay/
│   └── internal/                # api, policy, security, store
├── docs/
│   ├── ARCHITECTURE.md
│   └── MOBILE_SECURITY.md
├── .env.example
├── LICENSE
└── MASTER_PLAN.md
```

## Quick Start

### 1. Run the Go Sync Relay

```bash
cd server
cp ../.env.example ../.env
go test ./...
go run ./cmd/pocketops-relay
```

The relay listens on `http://127.0.0.1:8088` by default (`http://10.0.2.2:8088` from the Android emulator) and seeds realistic pending Finance, HR, Support, and Ops workflow approvals on first startup.

### 2. Build and Test the Android App

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

Install the debug APK on an emulator or physical device:

```bash
./gradlew installDebug
```

Default emulator relay settings (`http://10.0.2.2:8088`) and demo PIN configuration (`2580` initial setup prompt or configurable in Settings) allow immediate testing against the local Go relay.

## Documentation

- [Architecture Overview](docs/ARCHITECTURE.md)
- [Mobile and Relay Security Model](docs/MOBILE_SECURITY.md)
- [Master Plan](MASTER_PLAN.md)

## License

MIT. See [LICENSE](LICENSE).
