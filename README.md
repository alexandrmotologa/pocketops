<p align="center">
  <img src="docs/images/logo.png?raw=true" alt="PocketOps Owl Sentinel Logo" width="130" style="border-radius: 24px;" />
</p>

<h1 align="center">PocketOps</h1>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat&logo=kotlin&logoColor=white" alt="Kotlin 2.3" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose Material 3" />
  <img src="https://img.shields.io/badge/Go-1.27-00ADD8?style=flat&logo=go&logoColor=white" alt="Go 1.27" />
  <img src="https://img.shields.io/badge/SQLite-WAL%20%2B%20Room-003B57?style=flat&logo=sqlite&logoColor=white" alt="SQLite WAL and Room" />
  <img src="https://img.shields.io/badge/Security-Biometric%20%2B%20HMAC--SHA256-059669?style=flat" alt="Biometric and HMAC-SHA256" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="MIT License" /></a>
</p>

<p align="center">
  <strong>Native Android human-in-the-loop approval hub paired with a Go 1.27 companion sync relay.</strong>
</p>

<p align="center">
  <img src="docs/images/pocketops_demo.gif?raw=true" alt="PocketOps Android Approval Flow Demo" width="320" style="border-radius: 16px; box-shadow: 0 20px 40px -15px rgba(0,0,0,0.4);" />
</p>

PocketOps lets managers review paused enterprise AI and n8n workflow decisions on mobile, compare proposed actions against company policy caps, edit outbound customer or employee replies inline, authorize high-risk operations through biometric or salted PIN verification, and sync signed decisions offline-first back to backend workflows.

## Ecosystem Positioning

Clear functional boundaries with companion mobile and automation projects:

- [`blepulse`](https://github.com/alexandrmotologa/blepulse), [`privacymesh`](https://github.com/alexandrmotologa/privacymesh), and [`stealth-voice-copilot`](https://github.com/alexandrmotologa/stealth-voice-copilot) are Bluetooth diagnostics, privacy networking, and voice utilities on Android.
- [`flowweaver`](https://github.com/alexandrmotologa/flowweaver), [`hookrelay`](https://github.com/alexandrmotologa/hookrelay), [`hook-trap`](https://github.com/alexandrmotologa/hook-trap), and [`n8nflow-guard`](https://github.com/alexandrmotologa/n8nflow-guard) are server-side Go or Python webhook reliability proxies, outbound delivery engines, request inspectors, and static n8n JSON linters.
- `pocketops` is a dedicated native Android Kotlin and Jetpack Compose enterprise approval client paired with a Go sync relay for mobile human-in-the-loop authorization, offline outbox queuing, and HMAC-signed callback dispatch.

## Core Capabilities

- **Risk-Tiered Approval Gate**: Separates `STANDARD` approvals (one-tap approval or rejection) from `CRITICAL` and SLA-expired approvals (`BiometricPrompt` with salted `PBKDF2WithHmacSHA256` 4-digit PIN fallback and 5-attempt 30-second lockout).
- **Policy Diff and Editable Replies**: Compares proposed AI actions against company policy caps alongside confidence scores, SLA countdown timers, and an inline editable reply field with original draft reference.
- **Offline-First Room Outbox**: Persists decisions in Room `pending_sync_actions` with client-generated UUID `actionId` values when offline and replays them idempotently (`200 OK` replay or `409 Conflict` state reconciliation) upon reconnection.
- **Go 1.27 Companion Relay (`server/`)**: Stores approvals, receipts, and callback deliveries in SQLite WAL mode, streams live updates over SSE (`/api/events/stream`) with client backoff reconnection, evaluates deterministic policy rules (with optional schema-validated LLM enrichment), and dispatches `HMAC-SHA256` signed callbacks guarded by anti-SSRF IP filtering.

## Mobile Interface

| Approval Queue (`Live SSE`) | Policy Diff & Reply Draft | Critical Approval PIN Gate |
| :---: | :---: | :---: |
| <img src="docs/images/pocketops_queue.png?raw=true" alt="Approval Queue" width="240" /> | <img src="docs/images/pocketops_detail.png?raw=true" alt="Decision Detail" width="240" /> | <img src="docs/images/pocketops_pin_gate.png?raw=true" alt="PIN Challenge Dialog" width="240" /> |

| Audit History & HMAC Receipt | Relay & Security Settings |
| :---: | :---: |
| <img src="docs/images/pocketops_audit.png?raw=true" alt="Audit History" width="240" /> | <img src="docs/images/pocketops_settings.png?raw=true" alt="Relay Settings" width="240" /> |

## Repository Layout

```text
pocketops/
├── android/                     # Native Android Kotlin + Jetpack Compose app
│   ├── app/src/main/
│   │   ├── res/xml/network_security_config.xml
│   │   └── kotlin/space/mtlglabs/pocketops/
│   │       ├── data/            # Room DB, Retrofit API, SSE client, SyncRepository, PinHasher
│   │       ├── domain/          # Approval models, RiskPolicyEngine, RelayUrlValidator
│   │       └── ui/              # Queue, DecisionDetail, AuditHistory, Settings, Theme
│   └── app/src/test/            # JVM unit tests
├── server/                      # Go 1.27 Sync Relay API + SQLite WAL
│   ├── cmd/pocketops-relay/
│   └── internal/                # api, config, domain, policy, security, store, webhook
├── docs/
│   ├── ARCHITECTURE.md
│   ├── MOBILE_SECURITY.md
│   └── images/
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

The relay listens on `http://127.0.0.1:8088` by default (`http://10.0.2.2:8088` from the Android emulator) and seeds six pending Finance, HR, Support, and Ops workflow approvals on first startup.

### 2. Build and Test the Android App

```bash
cd android
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Install the debug APK on an emulator or physical device:

```bash
./gradlew installDebug
```

Default emulator relay settings (`http://10.0.2.2:8088`) and demo PIN (`2580`, configurable in Settings) work out of the box against the local Go relay.

## Documentation

- [Architecture Overview](docs/ARCHITECTURE.md)
- [Mobile and Relay Security Model](docs/MOBILE_SECURITY.md)
- [Master Plan](MASTER_PLAN.md)

## License

MIT. See [LICENSE](LICENSE).
