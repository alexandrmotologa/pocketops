# PocketOps Architecture

PocketOps connects a native Android approval client (`android/`) to a Go 1.27 companion sync relay (`server/`) backed by SQLite in WAL mode.

## System Topology

```text
+-------------------------------------------------------------------+
|  Workflow Sources (n8n, Stripe, HR, CI/CD)                        |
|  POST /api/events/inject -> Policy Evaluator -> SQLite WAL        |
+-------------------------------------------------------------------+
                                 |
                  REST JSON + Server-Sent Events (SSE)
                                 v
+-------------------------------------------------------------------+
|  Native Android Client (Kotlin + Jetpack Compose + Material 3)    |
|                                                                   |
|  1. OkHttp / Retrofit + SSE Stream Client                         |
|  2. Room Database (approvals, pending_sync_actions, audit_log)    |
|  3. RiskPolicyEngine (STANDARD vs CRITICAL gating + SLA checks)   |
|  4. BiometricPrompt + PBKDF2-SHA256 PIN Gate (Keystore-backed)    |
+-------------------------------------------------------------------+
                                 |
                  Idempotent Decision Replay (actionId)
                                 v
+-------------------------------------------------------------------+
|  Go Relay Outbound Callback Dispatcher                            |
|  Anti-SSRF URL/IP Filter -> HMAC-SHA256 Signer -> Exponential Retry|
+-------------------------------------------------------------------+
```

## Go Sync Relay (`server/`)

The Go relay acts as the bridge between paused workflow automations and mobile approvers:

1. **Ingestion and Deterministic Policy Evaluation**: Incoming pause events on `POST /api/events/inject` pass through strict JSON validation. `internal/policy` computes `policyDelta`, assigns `riskTier` (`STANDARD` or `CRITICAL`), and produces a structured rationale. When `POCKETOPS_LLM_API_KEY` is configured, an optional OpenAI-compatible enrichment call runs with strict schema validation and falls back to the deterministic engine on timeout or malformed output.
2. **SQLite WAL Store**: `internal/store` persists `approvals`, `decision_receipts`, and `callback_deliveries` using pure-Go SQLite (`modernc.org/sqlite`) with `PRAGMA journal_mode=WAL` and `busy_timeout=5000`.
3. **Idempotent Decision Processing**: `POST /api/approvals/{id}/decide` checks `actionId`. Replaying the same `actionId` returns the stored receipt (`200 OK`). A competing `actionId` on an already finalized approval returns `409 Conflict` with the current record so mobile clients resolve stale offline queues cleanly.
4. **Live Updates**: `GET /api/events/stream` pushes Server-Sent Events whenever a workflow pauses or an operator records a decision.
5. **Signed Outbound Callbacks**: Confirmed decisions queue an outbound HTTP callback signed with HMAC-SHA256 (`X-PocketOps-Signature: t=<unix>,v1=<hex>`). Retries use bounded backoff (`1s`, `4s`, `16s`).

## Native Android Client (`android/`)

The Android application follows an offline-first architecture with four Compose screens under a single-activity `NavigationBar`:

1. **Data and Cache Layer**: Room caches `ApprovalEntity`, `PendingSyncActionEntity`, and `AuditReceiptEntity`. Approving or rejecting while offline writes directly to `pending_sync_actions` and updates local UI state immediately.
2. **Sync Engine**: `SyncRepository` drains `pending_sync_actions` in FIFO order when connectivity is available, handling `200 OK` idempotent confirmations and `409 Conflict` state reconciliations.
3. **Domain Policy Presenter**: `RiskPolicyEngine` enforces local parity with backend risk rules, flags SLA expirations, and elevates expired `STANDARD` items to `CRITICAL` gating.
4. **Material 3 Presentation**: `QueueScreen`, `DecisionDetailScreen`, `AuditHistoryScreen`, and `MobileSettingsScreen` expose full TalkBack descriptions, `>= 48dp` touch targets, and tabular numeric formatting for monetary limits and SLA timers.
