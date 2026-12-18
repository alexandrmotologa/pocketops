package space.mtlglabs.pocketops.data.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import space.mtlglabs.pocketops.data.local.ApprovalEntity
import space.mtlglabs.pocketops.data.local.AuditReceiptEntity
import space.mtlglabs.pocketops.data.local.PendingSyncActionEntity
import space.mtlglabs.pocketops.data.local.PocketOpsDao
import space.mtlglabs.pocketops.data.local.toDomain
import space.mtlglabs.pocketops.data.local.toEntity
import space.mtlglabs.pocketops.data.remote.ApprovalDto
import space.mtlglabs.pocketops.data.remote.DecisionRequestDto
import space.mtlglabs.pocketops.data.remote.DecisionResponseDto
import space.mtlglabs.pocketops.data.remote.HealthDto
import space.mtlglabs.pocketops.data.remote.HistoryEntryDto
import space.mtlglabs.pocketops.data.remote.InjectEventRequestDto
import space.mtlglabs.pocketops.data.remote.RelayApi
import space.mtlglabs.pocketops.data.remote.RelayClientFactory
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.AuthMethod
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RelaySettings
import space.mtlglabs.pocketops.domain.RiskPolicyEngine
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState
import java.time.Instant
import java.util.UUID

sealed interface RemoteDecisionOutcome {
    data class Success(val response: DecisionResponseDto) : RemoteDecisionOutcome
    data class Conflict(val message: String) : RemoteDecisionOutcome
    data class Rejected(val code: Int, val message: String) : RemoteDecisionOutcome
    data class NetworkFailure(val message: String) : RemoteDecisionOutcome
}

data class SyncSummary(
    val syncedCount: Int,
    val conflictCount: Int,
    val remainingPendingCount: Int,
    val errorMessage: String? = null
)

interface LocalSyncStore {
    fun observeApprovals(): Flow<List<ApprovalItem>>
    fun observeAuditReceipts(): Flow<List<AuditEntry>>
    fun observePendingCount(): Flow<Int>
    suspend fun getApprovalById(id: String): ApprovalEntity?
    suspend fun recordLocalDecision(
        updatedApproval: ApprovalEntity,
        pendingAction: PendingSyncActionEntity,
        auditReceipt: AuditReceiptEntity
    )
    suspend fun getPendingSyncActions(): List<PendingSyncActionEntity>
    suspend fun markSyncSuccess(
        action: PendingSyncActionEntity,
        response: DecisionResponseDto
    )
    suspend fun markSyncConflict(action: PendingSyncActionEntity, message: String)
    suspend fun markSyncError(actionId: String, message: String, permanentFailure: Boolean)
    suspend fun replaceRemoteApprovals(items: List<ApprovalEntity>)
    suspend fun upsertRemoteHistory(entries: List<AuditReceiptEntity>)
    suspend fun upsertApproval(item: ApprovalEntity)
}

interface RemoteRelayGateway {
    suspend fun checkHealth(settings: RelaySettings): Result<HealthDto>
    suspend fun fetchApprovals(settings: RelaySettings): Result<List<ApprovalDto>>
    suspend fun fetchHistory(settings: RelaySettings): Result<List<HistoryEntryDto>>
    suspend fun sendDecision(
        settings: RelaySettings,
        approvalId: String,
        request: DecisionRequestDto
    ): RemoteDecisionOutcome
    suspend fun injectSampleEvent(settings: RelaySettings, scenario: String): Result<ApprovalDto>
}

class RoomLocalSyncStore(private val dao: PocketOpsDao) : LocalSyncStore {
    override fun observeApprovals(): Flow<List<ApprovalItem>> =
        dao.observeApprovals().map { list -> list.map { it.toDomain() } }

    override fun observeAuditReceipts(): Flow<List<AuditEntry>> =
        dao.observeAuditReceipts().map { list -> list.map { it.toDomain() } }

    override fun observePendingCount(): Flow<Int> =
        dao.observePendingSyncActions().map { it.size }

    override suspend fun getApprovalById(id: String): ApprovalEntity? = dao.getApprovalById(id)

    override suspend fun recordLocalDecision(
        updatedApproval: ApprovalEntity,
        pendingAction: PendingSyncActionEntity,
        auditReceipt: AuditReceiptEntity
    ) {
        dao.recordLocalDecision(updatedApproval, pendingAction, auditReceipt)
    }

    override suspend fun getPendingSyncActions(): List<PendingSyncActionEntity> =
        dao.getPendingSyncActions()

    override suspend fun markSyncSuccess(
        action: PendingSyncActionEntity,
        response: DecisionResponseDto
    ) {
        dao.deletePendingSyncAction(action.actionId)
        dao.upsertApproval(response.approval.toEntity(hasPendingLocalSync = false))
        val approval = response.approval
        val r = response.receipt
        dao.upsertAuditReceipt(
            AuditReceiptEntity(
                actionId = r.actionId,
                receiptId = r.receiptId,
                approvalId = r.approvalId,
                workflowName = approval.workflowName,
                category = approval.category,
                title = approval.title,
                riskTier = approval.riskTier,
                policyDelta = approval.policyDelta,
                action = r.action,
                status = r.status,
                authMethod = r.authMethod,
                operatorId = r.operatorId,
                editedReply = r.editedReply,
                reason = r.reason,
                signature = r.signature,
                syncState = SyncState.SYNCED.name,
                callbackStatus = r.callbackStatus,
                lastError = r.callbackLastError,
                createdAtEpochMs = parseIsoEpochMs(r.signedAt)
            )
        )
    }

    override suspend fun markSyncConflict(action: PendingSyncActionEntity, message: String) {
        dao.deletePendingSyncAction(action.actionId)
        val existing = dao.getApprovalById(action.approvalId)
        if (existing != null) {
            dao.upsertApproval(existing.copy(hasPendingLocalSync = false))
        }
        dao.upsertAuditReceipt(
            AuditReceiptEntity(
                actionId = action.actionId,
                receiptId = "conflict-${action.actionId.take(8)}",
                approvalId = action.approvalId,
                workflowName = existing?.workflowName ?: "Workflow",
                category = existing?.category ?: "Ops",
                title = existing?.title ?: action.approvalId,
                riskTier = existing?.riskTier ?: RiskTier.STANDARD.name,
                policyDelta = existing?.policyDelta ?: "",
                action = action.action,
                status = ApprovalStatus.REJECTED.name,
                authMethod = action.authMethod,
                operatorId = action.operatorId,
                editedReply = action.editedReply,
                reason = action.reason,
                signature = "",
                syncState = SyncState.CONFLICT_RESOLVED.name,
                callbackStatus = "CONFLICT",
                lastError = message,
                createdAtEpochMs = action.createdAtEpochMs
            )
        )
    }

    override suspend fun markSyncError(actionId: String, message: String, permanentFailure: Boolean) {
        if (permanentFailure) {
            dao.deletePendingSyncAction(actionId)
        } else {
            dao.recordSyncAttemptError(actionId, message)
        }
    }

    override suspend fun replaceRemoteApprovals(items: List<ApprovalEntity>) {
        dao.replaceRemoteApprovalsPreservingLocalOutbox(items)
    }

    override suspend fun upsertRemoteHistory(entries: List<AuditReceiptEntity>) {
        if (entries.isNotEmpty()) {
            dao.upsertAuditReceipts(entries)
        }
    }

    override suspend fun upsertApproval(item: ApprovalEntity) {
        dao.upsertApproval(item)
    }
}

class RetrofitRemoteRelayGateway(
    tokenProvider: () -> String = { "" }
) : RemoteRelayGateway {
    private val lock = Any()
    @Volatile
    private var currentToken: String = tokenProvider()

    private val sharedClient = RelayClientFactory.buildOkHttpClient { currentToken }

    private var cachedBaseUrl: String? = null
    private var cachedApi: RelayApi? = null

    private fun apiFor(settings: RelaySettings): RelayApi {
        currentToken = settings.apiToken
        val normalizedUrl = settings.relayBaseUrl.trim().trimEnd('/')
        synchronized(lock) {
            val existing = cachedApi
            if (existing != null && cachedBaseUrl == normalizedUrl) {
                return existing
            }
            val created = RelayClientFactory.createApi(normalizedUrl, sharedClient)
            cachedBaseUrl = normalizedUrl
            cachedApi = created
            return created
        }
    }

    override suspend fun checkHealth(settings: RelaySettings): Result<HealthDto> = runCatching {
        val resp = apiFor(settings).getHealth()
        if (!resp.isSuccessful) error("Relay returned HTTP ${resp.code()}")
        resp.body() ?: error("Empty health response")
    }

    override suspend fun fetchApprovals(settings: RelaySettings): Result<List<ApprovalDto>> = runCatching {
        val resp = apiFor(settings).getApprovals()
        if (!resp.isSuccessful) error("Relay returned HTTP ${resp.code()}")
        resp.body()?.items ?: emptyList()
    }

    override suspend fun fetchHistory(settings: RelaySettings): Result<List<HistoryEntryDto>> = runCatching {
        val resp = apiFor(settings).getHistory()
        if (!resp.isSuccessful) error("Relay returned HTTP ${resp.code()}")
        resp.body()?.entries ?: emptyList()
    }

    override suspend fun sendDecision(
        settings: RelaySettings,
        approvalId: String,
        request: DecisionRequestDto
    ): RemoteDecisionOutcome {
        return try {
            val resp = apiFor(settings).decideApproval(approvalId, request)
            when {
                resp.isSuccessful && resp.body() != null -> RemoteDecisionOutcome.Success(resp.body()!!)
                resp.code() == 409 -> RemoteDecisionOutcome.Conflict("Approval already finalized on server")
                resp.code() in 400..499 -> RemoteDecisionOutcome.Rejected(
                    resp.code(),
                    "Relay rejected decision (HTTP ${resp.code()})"
                )
                else -> RemoteDecisionOutcome.NetworkFailure("Relay error HTTP ${resp.code()}")
            }
        } catch (t: Throwable) {
            RemoteDecisionOutcome.NetworkFailure(t.message ?: "Relay unreachable")
        }
    }

    override suspend fun injectSampleEvent(settings: RelaySettings, scenario: String): Result<ApprovalDto> =
        runCatching {
            val resp = apiFor(settings).injectSampleEvent(InjectEventRequestDto(scenario))
            if (!resp.isSuccessful) error("Inject failed with HTTP ${resp.code()}")
            resp.body() ?: error("Empty inject response")
        }
}

class SyncRepository(
    private val local: LocalSyncStore,
    private val remote: RemoteRelayGateway,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    val approvals: Flow<List<ApprovalItem>> = local.observeApprovals()
    val auditEntries: Flow<List<AuditEntry>> = local.observeAuditReceipts()
    val pendingSyncCount: Flow<Int> = local.observePendingCount()

    suspend fun refreshFromRelay(settings: RelaySettings): Result<SyncSummary> {
        if (settings.simulateOffline) {
            val pending = local.getPendingSyncActions().size
            return Result.success(
                SyncSummary(0, 0, pending, "Offline simulation active; showing cached Room data.")
            )
        }

        val syncResult = flushPendingActions(settings)

        val approvalsRes = remote.fetchApprovals(settings)
        if (approvalsRes.isFailure) {
            return Result.failure(approvalsRes.exceptionOrNull() ?: IllegalStateException("Sync failed"))
        }
        val remoteApprovals = approvalsRes.getOrThrow().map { it.toEntity(hasPendingLocalSync = false) }
        local.replaceRemoteApprovals(remoteApprovals)

        remote.fetchHistory(settings).onSuccess { entries ->
            local.upsertRemoteHistory(entries.map { it.toEntity() })
        }

        return Result.success(syncResult)
    }

    /**
     * Persists the decision locally in Room first, then attempts immediate relay dispatch.
     * If offline or network fails, the outbox entry stays queued for idempotent retry.
     */
    suspend fun submitDecision(
        approval: ApprovalItem,
        action: DecisionAction,
        authMethod: AuthMethod,
        editedReply: String,
        reason: String,
        settings: RelaySettings
    ): Result<SyncState> {
        val gate = RiskPolicyEngine.evaluateGate(approval, action)
        if (gate.requiresStrongAuth && authMethod != AuthMethod.BIOMETRIC && authMethod != AuthMethod.PIN) {
            return Result.failure(IllegalStateException(gate.reason))
        }

        val now = clock()
        val actionId = UUID.randomUUID().toString()
        val nextStatus = when (action) {
            DecisionAction.APPROVE -> ApprovalStatus.APPROVED
            DecisionAction.EDIT_AND_APPROVE -> ApprovalStatus.EDITED_AND_APPROVED
            DecisionAction.REJECT -> ApprovalStatus.REJECTED
        }
        val cleanEdited = if (action == DecisionAction.EDIT_AND_APPROVE) editedReply.trim() else ""

        val updatedApproval = approval.copy(
            status = nextStatus,
            editedReply = cleanEdited,
            decidedAtEpochMs = now,
            decidedBy = settings.operatorName,
            hasPendingLocalSync = true
        ).toEntity()

        val pendingAction = PendingSyncActionEntity(
            actionId = actionId,
            approvalId = approval.id,
            action = action.name,
            authMethod = authMethod.name,
            operatorId = settings.operatorName,
            editedReply = cleanEdited,
            reason = reason.trim(),
            attempts = 0,
            lastError = "",
            createdAtEpochMs = now
        )

        val localReceipt = AuditReceiptEntity(
            actionId = actionId,
            receiptId = "local-${actionId.take(8)}",
            approvalId = approval.id,
            workflowName = approval.workflowName,
            category = approval.category,
            title = approval.title,
            riskTier = approval.riskTier.name,
            policyDelta = approval.policyDelta,
            action = action.name,
            status = nextStatus.name,
            authMethod = authMethod.name,
            operatorId = settings.operatorName,
            editedReply = cleanEdited,
            reason = reason.trim(),
            signature = "pending-relay-signature",
            syncState = SyncState.PENDING_RETRY.name,
            callbackStatus = "QUEUED_OFFLINE",
            lastError = "",
            createdAtEpochMs = now
        )

        local.recordLocalDecision(updatedApproval, pendingAction, localReceipt)

        if (settings.simulateOffline) {
            return Result.success(SyncState.PENDING_RETRY)
        }

        val summary = flushPendingActions(settings)
        return when {
            summary.conflictCount > 0 -> Result.success(SyncState.CONFLICT_RESOLVED)
            summary.remainingPendingCount == 0 -> Result.success(SyncState.SYNCED)
            else -> Result.success(SyncState.PENDING_RETRY)
        }
    }

    suspend fun flushPendingActions(settings: RelaySettings): SyncSummary {
        if (settings.simulateOffline) {
            val count = local.getPendingSyncActions().size
            return SyncSummary(0, 0, count)
        }

        val pending = local.getPendingSyncActions()
        var synced = 0
        var conflicts = 0
        var lastErr: String? = null

        for (action in pending) {
            val outcome = remote.sendDecision(
                settings = settings,
                approvalId = action.approvalId,
                request = DecisionRequestDto(
                    actionId = action.actionId,
                    action = action.action,
                    authMethod = action.authMethod,
                    operatorId = action.operatorId,
                    editedReply = action.editedReply,
                    reason = action.reason
                )
            )
            when (outcome) {
                is RemoteDecisionOutcome.Success -> {
                    local.markSyncSuccess(action, outcome.response)
                    synced++
                }
                is RemoteDecisionOutcome.Conflict -> {
                    local.markSyncConflict(action, outcome.message)
                    conflicts++
                }
                is RemoteDecisionOutcome.Rejected -> {
                    local.markSyncError(action.actionId, outcome.message, permanentFailure = true)
                    lastErr = outcome.message
                }
                is RemoteDecisionOutcome.NetworkFailure -> {
                    local.markSyncError(action.actionId, outcome.message, permanentFailure = false)
                    lastErr = outcome.message
                }
            }
        }

        val remaining = local.getPendingSyncActions().size
        return SyncSummary(synced, conflicts, remaining, lastErr)
    }

    suspend fun testConnection(settings: RelaySettings): Result<HealthDto> =
        remote.checkHealth(settings)

    suspend fun injectSampleEvent(settings: RelaySettings, scenario: String = "random"): Result<ApprovalItem> {
        if (!settings.simulateOffline) {
            val res = remote.injectSampleEvent(settings, scenario)
            if (res.isSuccess) {
                val entity = res.getOrThrow().toEntity(hasPendingLocalSync = false)
                local.upsertApproval(entity)
                return Result.success(entity.toDomain())
            }
        }
        // Standalone offline fallback inserts a local sample for disconnected evaluation.
        val now = clock()
        val id = "apr-offline-${UUID.randomUUID().toString().take(6)}"
        val sample = ApprovalItem(
            id = id,
            workflowName = "Offline Showcase: Wire Hold",
            sourceSystem = "Local Offline Sandbox",
            category = "Finance",
            title = "$540.00 Vendor Rush Wire vs $150.00 Cap",
            requester = "Cobalt Freight Inc.",
            riskTier = RiskTier.CRITICAL,
            status = ApprovalStatus.PENDING,
            proposedAction = "Authorize rush ACH wire of $540.00",
            policyLimit = "USD 150.00 automated cap",
            policyDelta = "USD 540.00 requested vs 150.00 cap (+390.00 / 3.6x)",
            requestedAmount = 540.0,
            policyCapAmount = 150.0,
            currency = "USD",
            aiRationale = "Generated locally while offline to verify Biometric/PIN gating and Room outbox persistence.",
            aiConfidence = 0.90,
            enrichmentSource = "deterministic",
            proposedReply = "Approved rush wire of $540.00 to Cobalt Freight Inc. Sync will dispatch once relay reconnects.",
            editedReply = "",
            slaExpiresAtEpochMs = now + 20 * 60_000L,
            slaRemainingSeconds = 20 * 60L,
            slaExpired = false,
            createdAtEpochMs = now
        )
        local.upsertApproval(sample.toEntity())
        return Result.success(sample)
    }
}

fun ApprovalDto.toEntity(hasPendingLocalSync: Boolean): ApprovalEntity = ApprovalEntity(
    id = id,
    workflowName = workflowName,
    sourceSystem = sourceSystem,
    category = category,
    title = title,
    requester = requester,
    riskTier = riskTier,
    status = status,
    proposedAction = proposedAction,
    policyLimit = policyLimit,
    policyDelta = policyDelta,
    requestedAmount = requestedAmount,
    policyCapAmount = policyCapAmount,
    currency = currency,
    aiRationale = aiRationale,
    aiConfidence = aiConfidence,
    enrichmentSource = enrichmentSource,
    proposedReply = proposedReply,
    editedReply = editedReply,
    slaExpiresAtEpochMs = parseIsoEpochMs(slaExpiresAt),
    slaRemainingSeconds = slaRemainingSeconds,
    slaExpired = slaExpired,
    createdAtEpochMs = parseIsoEpochMs(createdAt),
    decidedAtEpochMs = decidedAt?.let(::parseIsoEpochMs),
    decidedBy = decidedBy,
    hasPendingLocalSync = hasPendingLocalSync
)

fun HistoryEntryDto.toEntity(): AuditReceiptEntity = AuditReceiptEntity(
    actionId = receipt.actionId,
    receiptId = receipt.receiptId,
    approvalId = receipt.approvalId,
    workflowName = workflowName,
    category = category,
    title = title,
    riskTier = riskTier,
    policyDelta = policyDelta,
    action = receipt.action,
    status = receipt.status,
    authMethod = receipt.authMethod,
    operatorId = receipt.operatorId,
    editedReply = receipt.editedReply,
    reason = receipt.reason,
    signature = receipt.signature,
    syncState = SyncState.SYNCED.name,
    callbackStatus = receipt.callbackStatus,
    lastError = receipt.callbackLastError,
    createdAtEpochMs = parseIsoEpochMs(receipt.signedAt)
)

fun parseIsoEpochMs(iso: String): Long {
    if (iso.isBlank()) return System.currentTimeMillis()
    return runCatching { Instant.parse(iso).toEpochMilli() }
        .getOrElse { System.currentTimeMillis() }
}
