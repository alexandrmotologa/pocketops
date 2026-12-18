# `pocketops`: Architecture, Engineering and Release Master Plan

> Native Android (Kotlin + Jetpack Compose + Material 3) Human-in-the-Loop mobile approval hub for enterprise AI and n8n/webhook automations, paired with a Go webhook relay server.
> Target positioning: Mobile & AI Product Engineer, Android Kotlin Developer, Full-Stack Automation Architect.
> Deployment model: Native **Android App (`android/`, compiled real with Gradle Wrapper `./gradlew assembleDebug` and verified on Android Emulator / Compose Previews)** + **Go 1.27 Sync Relay Server (`server/`)**. **Vercel deployment omitted intentionally** (native Android mobile app + local companion relay).

## 1. Executive Summary and Strategic Positioning

### 1.1 Real-World Business Problem
When an enterprise AI workflow pauses for a mandatory human approval (high-value refund, abnormal payroll exception, supplier PO release, VIP support reply), approvals bottleneck because managers and founders are away from their laptops:
1. **Desktop-only approval queues:** Important automated workflows sit stalled for hours in browser dashboards or buried in noisy Slack channels until the approver opens a laptop.
2. **All-or-nothing mobile messages:** Raw chat alerts lack structured before/after financial diffs, policy risk tags, or editable response text, causing either blind rubber-stamping or delayed phone calls.
3. **Unverified mobile actions:** Simple link clicks inside messaging apps offer no local PIN/Biometric lock, offline-queued conflict resolution, or signed audit receipts back to the company workflow engine.

### 1.2 Ecosystem Audit Across `B:\workgit` (0% Overlap)
An audit of existing mobile and automation repositories in `B:\workgit` confirms zero functional duplication:
- `oneira` / `soma` / `soma-workouts` / `aislesyncapp`: Consumer health, sleep journaling, workout tracking, and grocery aisle apps.
- `blepulse` / `privacymesh` / `stealth-voice-copilot`: Bluetooth Low Energy diagnostics, privacy mesh networking, and voice copilot Android utilities.
- `flowweaver` / `hookrelay` / `hook-trap` / `n8nflow-guard`: Server-side Go/Python webhook reliability proxies, outbound delivery engines, request debuggers, and static n8n JSON linters.
- `pocketops` (this project): Dedicated **Native Android Kotlin (`Jetpack Compose` + `Material 3` + `Room` local offline cache + `BiometricPrompt`/PIN Gate)** approval client connected over REST + SSE/polling to a real **Go 1.27 Companion Relay API** that bridges n8n/Slack/AI workflows. Managers inspect pending AI decisions directly on mobile (showing AI rationale, confidence score, policy limit breaches, and editable response draft), authorize sensitive actions via Biometric/PIN confirmation, and sync signed decisions back to backend workflows even after temporary offline periods.

### 1.3 Portfolio, GitHub and LinkedIn Positioning
- GitHub metadata coupling (14 topics across 4 dimensions):
  - Primary Domain: `mobile-approvals`, `workflow-automation`, `human-in-the-loop`, `enterprise-ai`
  - Protocols / Formats: `rest-api`, `hmac-sha256`, `material-3`, `offline-first`, `server-sent-events`
  - Engineering Patterns: `clean-architecture`, `room-persistence`, `biometric-auth`
  - Stack / Category: `kotlin`, `jetpack-compose`, `android`, `go`
- 60-second demo hook: Receive a live pending approval pushed from the Go workflow relay onto the **Android Kotlin** app (*"$420 Enterprise Refund vs $50 Policy Cap"*), inspect the deterministic policy alert + AI-drafted customer note on Material 3 cards, edit the refund note on mobile, confirm with **Biometric / PIN Gate**, watch the Room database mark it synced immediately, and observe the Go relay dispatch the signed callback cleanly!

## 2. System Architecture

```
+-----------------------------------------------------------------------+
|       Workflow Source (Go Relay Server `server/` + n8n Simulator)     |
|   Realistic Pending Approvals Feed, HMAC Signing & Webhook Callback   |
+-----------------------------------------------------------------------+
                                   |
                       HTTPS / Localhost REST JSON + SSE
                                   v
+-----------------------------------------------------------------------+
|          Native Android App (`android/` - Kotlin & Compose)           |
|                                                                       |
|  +-----------------------------+     +-----------------------------+  |
|  | Offline-First Data Layer    |---->| Domain & Policy Presenter   |  |
|  | - Retrofit / OkHttp client  |     | - Separates AUTO_SAFE vs    |  |
|  | - Room SQLite local cache   |     |   HIGH_RISK_PIN_REQUIRED    |  |
|  | - Outbox sync worker        |     | - Diffs proposed vs limits  |
|  +-----------------------------+     +-----------------------------+  |
|                                                    |                  |
|                                                    v                  |
|  +-----------------------------------------------------------------+  |
|  |       Jetpack Compose Material 3 UI & Biometric/PIN Gate        |  |
|  |  - Inbox Queue (Swipe/Tap Cards, Risk Pills, Search Filter)     |  |
|  |  - Approval Detail Sheet (Editable Reply + Policy Breakdown)    |  |
|  |  - BiometricPrompt / Fallback 4-Digit PIN for High-Risk Ops     |  |
|  +-----------------------------------------------------------------+  |
+-----------------------------------------------------------------------+
```

## 3. Domain, Mobile Engineering and Security Rules

### 3.1 Risk-Tiered Mobile Approval Gate & Edge Cases
Every approval item carries `riskTier`: `"STANDARD"` or `"CRITICAL"` plus `policyDelta` (e.g., `$420 requested vs $50 max`, `20% discount override`, `Production deploy window`):
- **`STANDARD` approvals:** Allowed via one-tap `Approve`, `Edit & Approve`, or `Reject` confirmation.
- **`CRITICAL` approvals:** Strictly enforces Android `BiometricPrompt` (with deterministic 4-digit PIN fallback stored via `EncryptedSharedPreferences` / Android Keystore and PBKDF2-SHA256 salted hash for emulator compatibility without hardware fingerprint sensors) before generating the signed decision payload. Five consecutive invalid PIN attempts enforce a persisted 30-second lockout cooldown.
- **Offline Sync Queue & Conflict Resolution:** If the phone loses connectivity, approved/rejected decisions persist in Room `pending_sync_actions` with a client-generated UUID `actionId` and sync idempotently once connectivity resumes. If the same `actionId` is replayed, the Go server returns the existing receipt (`200 OK`); if a different operator already finalized the item (`409 Conflict`), the Android client marks the local outbox row as `CONFLICT_RESOLVED` and refreshes state from the server.
- **SLA Expiry Handling:** Approvals past `slaExpiresAt` display an explicit `SLA Expired` status chip. Standard expired items automatically elevate to `CRITICAL` gating before approval so expired decisions cannot be rubber-stamped.

### 3.2 Companion Go Relay Server (`server/`)
- Lightweight Go 1.27 server exposing `/api/health`, `/api/approvals`, `/api/approvals/{id}`, `/api/approvals/{id}/decide`, `/api/history`, `/api/events/inject`, and `/api/events/stream` (SSE), backed by SQLite WAL persistence (`modernc.org/sqlite`).
- Deterministic policy evaluator computes `riskTier`, `policyDelta`, and deterministic AI fallback rationale when `POCKETOPS_LLM_API_KEY` is absent; when an LLM endpoint/key is configured, strict JSON schema validation guards the parsed enrichment with deterministic fallback on timeout or validation failure.
- Signs mobile-confirmed outbound callbacks with HMAC-SHA256 (`X-PocketOps-Signature: t=<unix>,v1=<hex>`), guarded by DNS/IP anti-SSRF validation (blocking loopback, RFC1918, link-local, and cloud metadata IPs unless `POCKETOPS_ALLOW_LOCAL_CALLBACKS=true` is enabled for local testing, while always blocking `169.254.169.254`), per-IP rate limiting, and exponential backoff delivery retries.

### 3.3 Security & Android Best Practices
- Strict HTTPS (`network_security_config.xml` restricting cleartext strictly to `10.0.2.2` / `127.0.0.1` local emulator testing, never wildcard cleartext).
- Zero hardcoded API keys or server secrets in `BuildConfig` or git; token/endpoint configurable in Android Settings screen.
- Unit tests (`JUnit5` / `MockK` / Kotlin `StateFlow` ViewModel tests) covering offline queue replay, PIN hash validation, risk-tier gating, and state transitions, plus `go test ./...` for `server/`.

## 4. Core Screens and Visual Identity

### 4.1 Differentiated Visual Identity (Anti-Template Rule)
- **Design Genre & Palette:** *Tactile Material You Executive Mobile* supporting adaptive Light & Dark Material 3 dynamic themes anchored in Slate Indigo (`#312E81`), Action Mint (`#059669`), Critical Coral (`#E11D48`), Warm Sand Surface (`#F8F7F4`), and tabular `JetBrains Mono` badges for monetary limits and SLA timers.
- **4 Focused Compose Screens (`Single-Activity NavigationBar`):**
  1. **`QueueScreen`**: Live pending approvals filterable by category (`Finance`, `Support`, `HR`, `Ops`) and Risk (`Critical` badge), showing SLA countdown chips and offline queue sync banner.
  2. **`DecisionDetailScreen`**: Full context card comparing **What AI Proposed** vs. **Company Policy Limit**, inline editable outbound customer/employee reply text field, and `Reject` / `Approve (Biometric/PIN)` sticky bottom action bar.
  3. **`AuditHistoryScreen`**: Chronological log of human decisions (`Approved`, `Edited & Approved`, `Rejected`), sync status (`Synced` vs `Pending Retry`), and decision rationale.
  4. **`MobileSettingsScreen`**: Configure Companion Relay URL (`http://10.0.2.2:8088` default for emulator), configure/test 4-digit Critical Approval PIN, toggle Biometric requirement, and trigger sample workflow event injection for standalone offline showcase.

## 5. Build, Verification and Portfolio Assets

- **Language:** Clean English-only UI (`EN`) across Kotlin Compose strings and Go Relay logs.
- **Verification Toolchain (Verified Installed Locally):**
  - `Java 21`, `Android SDK` (`C:\Users\alexander\AppData\Local\Android\Sdk`), `adb.exe`, and `android` CLI (`1.0.15498356`) are present locally.
  - Compile and test strictly via Gradle Wrapper (`./gradlew testDebugUnitTest assembleDebug`) and Go (`go test ./...`), capturing real screens via `android` CLI / emulator (`adb exec-out screencap`) or Jetpack Compose Previews (`android preview render`), strictly avoiding `white-space` wrapping or text truncation across `360dp` and `412dp` mobile widths and enforcing TalkBack `contentDescription` / WCAG touch targets (`>= 48dp`).
- **Portfolio Integration:** Omit Vercel deploy; publish full Android Gradle project + APK release build instructions + Go companion server on GitHub, capture real mobile UI screenshots & animated emulator/walkthrough GIF (`docs/images/pocketops_demo.gif`), sync `mtlg-site` + `mtlglabs-space`, and broadcast via `B:\workgit\broadcast_x.js`.

## 6. Directory Structure

```text
B:\workgit\pocketops\
├── android/
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── gradle/wrapper/
│   ├── app/
│   │   ├── build.gradle.kts                 # Compose BOM, Material 3, Room, Biometric, Retrofit
│   │   └── src/
│   │       ├── main/
│   │       │   ├── AndroidManifest.xml
│   │       │   ├── res/xml/network_security_config.xml
│   │       │   └── java/space/mtlglabs/pocketops/
│   │       │       ├── data/                # Room DB, SyncWorker, Retrofit API, PinHasher
│   │       │       ├── domain/              # ApprovalModels, RiskPolicyEngine
│   │       │       └── ui/                  # QueueScreen, DecisionDetailScreen, AuditHistoryScreen, SettingsScreen, Theme
│   │       └── test/                        # JVM unit tests (ViewModel, Room/Sync queue, PIN hash)
├── server/
│   ├── go.mod                               # Companion Go 1.27 Relay API + SQLite WAL
│   ├── cmd/pocketops-relay/main.go
│   └── internal/                            # REST/SSE endpoints, HMAC callback signer, seed generator
├── docs/
│   ├── ARCHITECTURE.md
│   ├── MOBILE_SECURITY.md
│   └── images/
├── .env.example
├── LICENSE
├── README.md
└── MASTER_PLAN.md
```

## 7. Implementation and Verification Roadmap

1. **Phase 1: Companion Go Relay Server (`server/`)**
   - Implement Go REST endpoints, SQLite persistence, realistic multi-domain seeded pause events, HMAC webhook dispatch, and `go test ./...`.
2. **Phase 2: Android Data, Security & Offline Sync Layer (`android/app/.../data/`, `domain/`)**
   - Set up Gradle wrapper, Kotlin Compose BOM, Room offline entities + pending sync queue, Biometric/PIN gate logic, strict `network_security_config.xml`, and JVM unit tests (`./gradlew testDebugUnitTest`).
3. **Phase 3: Jetpack Compose Material 3 UI (`android/app/.../ui/`)**
   - Build all 4 screens with `>= 48dp` touch targets, TalkBack labels, zero text clipping, editable reply diffs, and Biometric/PIN prompt sheet.
4. **Phase 4: Real APK Compilation, Mobile Screenshots/GIF, Docs & Portfolio Sync**
   - Verify `./gradlew testDebugUnitTest assembleDebug` + `go test ./...`, boot Android AVD (or render Compose Previews via `android` CLI) to capture real mobile screens and animated walkthrough GIF (`docs/images/pocketops_demo.gif`), create official logo, update README, sync `mtlg-site` + `mtlglabs-space`, and broadcast via `B:\workgit\broadcast_x.js`.
