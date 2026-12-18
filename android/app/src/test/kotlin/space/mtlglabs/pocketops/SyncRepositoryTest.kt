package space.mtlglabs.pocketops

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import space.mtlglabs.pocketops.data.local.ApprovalEntity
import space.mtlglabs.pocketops.data.local.AuditReceiptEntity
import space.mtlglabs.pocketops.data.local.PendingSyncActionEntity
import space.mtlglabs.pocketops.data.local.toDomain
import space.mtlglabs.pocketops.data.local.toEntity
import space.mtlglabs.pocketops.data.sync.toEntity as dtoToEntity
import space.mtlglabs.pocketops.data.remote.ApprovalDto
import space.mtlglabs.pocketops.data.remote.DecisionReceiptDto
import space.mtlglabs.pocketops.data.remote.DecisionRequestDto
import space.mtlglabs.pocketops.data.remote.DecisionResponseDto
import space.mtlglabs.pocketops.data.remote.HealthDto
import space.mtlglabs.pocketops.data.remote.HistoryEntryDto
import space.mtlglabs.pocketops.data.sync.LocalSyncStore
import space.mtlglabs.pocketops.data.sync.RemoteDecisionOutcome
import space.mtlglabs.pocketops.data.sync.RemoteRelayGateway
import space.mtlglabs.pocketops.data.sync.SyncRepository
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.AuthMethod
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RelaySettings
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState

private class FakeLocalSyncStore : LocalSyncStore {
    val approvalsMap = MutableStateFlow<Map<String, ApprovalEntity>>(emptyMap())
    val pendingMap = MutableStateFlow<Map<String, PendingSyncActionEntity>>(emptyMap())
    val receiptsMap = MutableStateFlow<Map<String, AuditReceiptEntity>>(emptyMap())

    override fun observeApprovals(): Flow<List<ApprovalItem>> =
        approvalsMap.map { m -> m.values.map { it.toDomain() } }

    override fun observeAuditReceipts(): Flow<List<AuditEntry>> =
        receiptsMap.map { m -> m.values.map { it.toDomain() }.sortedByDescending { it.createdAtEpochMs } }

    override fun observePendingCount(): Flow<Int> = pendingMap.map { it.size }

    override suspend fun getApprovalById(id: String): ApprovalEntity? = approvalsMap.value[id]

    override suspend fun recordLocalDecision(
        updatedApproval: ApprovalEntity,
        pendingAction: PendingSyncActionEntity,
        auditReceipt: AuditReceiptEntity
    ) {
        approvalsMap.value = approvalsMap.value + (updatedApproval.id to updatedApproval)
        pendingMap.value = pendingMap.value + (pendingAction.actionId to pendingAction)
        receiptsMap.value = receiptsMap.value + (auditReceipt.actionId to auditReceipt)
    }

    override suspend fun getPendingSyncActions(): List<PendingSyncActionEntity> =
        pendingMap.value.values.sortedBy { it.createdAtEpochMs }

    override suspend fun markSyncSuccess(action: PendingSyncActionEntity, response: DecisionResponseDto) {
        pendingMap.value = pendingMap.value - action.actionId
        val synced = response.approval.dtoToEntity(hasPendingLocalSync = false)
        approvalsMap.value = approvalsMap.value + (synced.id to synced)
        val r = response.receipt
        receiptsMap.value = receiptsMap.value + (
            r.actionId to AuditReceiptEntity(
                actionId = r.actionId,
                receiptId = r.receiptId,
                approvalId = r.approvalId,
                workflowName = response.approval.workflowName,
                category = response.approval.category,
                title = response.approval.title,
                riskTier = response.approval.riskTier,
                policyDelta = response.approval.policyDelta,
                action = r.action,
                status = r.status,
                authMethod = r.authMethod,
                operatorId = r.operatorId,
                editedReply = r.editedReply,
                reason = r.reason,
                signature = r.signature,
                syncState = SyncState.SYNCED.name,
                callbackStatus = r.callbackStatus,
                lastError = "",
                createdAtEpochMs = 2000L
            )
            )
    }

    override suspend fun markSyncConflict(action: PendingSyncActionEntity, message: String) {
        pendingMap.value = pendingMap.value - action.actionId
        val cur = receiptsMap.value[action.actionId]
        if (cur != null) {
            receiptsMap.value = receiptsMap.value + (
                action.actionId to cur.copy(
                    syncState = SyncState.CONFLICT_RESOLVED.name,
                    callbackStatus = "CONFLICT",
                    lastError = message
                )
                )
        }
    }

    override suspend fun markSyncError(actionId: String, message: String, permanentFailure: Boolean) {
        if (permanentFailure) {
            pendingMap.value = pendingMap.value - actionId
        }
    }

    override suspend fun replaceRemoteApprovals(items: List<ApprovalEntity>) {
        val pendingIds = pendingMap.value.values.map { it.approvalId }.toSet()
        val merged = approvalsMap.value.toMutableMap()
        items.filterNot { it.id in pendingIds }.forEach { merged[it.id] = it }
        approvalsMap.value = merged
    }

    override suspend fun upsertRemoteHistory(entries: List<AuditReceiptEntity>) {
        val merged = receiptsMap.value.toMutableMap()
        entries.forEach { merged[it.actionId] = it }
        receiptsMap.value = merged
    }

    override suspend fun upsertApproval(item: ApprovalEntity) {
        approvalsMap.value = approvalsMap.value + (item.id to item)
    }
}

private class FakeRemoteRelayGateway : RemoteRelayGateway {
    var nextOutcome: (String, DecisionRequestDto) -> RemoteDecisionOutcome = { id, req ->
        RemoteDecisionOutcome.Success(
            DecisionResponseDto(
                approval = ApprovalDto(
                    id = id,
                    workflowName = "Stripe Refund",
                    sourceSystem = "n8n",
                    category = "Finance",
                    title = "$420 Refund",
                    requester = "Acme",
                    riskTier = "CRITICAL",
                    status = "EDITED_AND_APPROVED",
                    proposedAction = "Refund $420",
                    policyLimit = "$50",
                    policyDelta = "+$370",
                    aiRationale = "Valid",
                    proposedReply = "Orig",
                    editedReply = req.editedReply,
                    slaExpiresAt = "2026-12-18T18:00:00Z",
                    createdAt = "2026-12-18T16:00:00Z"
                ),
                receipt = DecisionReceiptDto(
                    receiptId = "rcpt-999",
                    approvalId = id,
                    actionId = req.actionId,
                    action = req.action,
                    status = "EDITED_AND_APPROVED",
                    authMethod = req.authMethod,
                    operatorId = req.operatorId,
                    editedReply = req.editedReply,
                    signature = "t=123,v1=abc",
                    signedAt = "2026-12-18T16:05:00Z",
                    callbackStatus = "DELIVERED"
                )
            )
        )
    }

    override suspend fun checkHealth(settings: RelaySettings) = Result.success(HealthDto("ok", "pocketops"))
    override suspend fun fetchApprovals(settings: RelaySettings) = Result.success(emptyList<ApprovalDto>())
    override suspend fun fetchHistory(settings: RelaySettings) = Result.success(emptyList<HistoryEntryDto>())
    override suspend fun injectSampleEvent(settings: RelaySettings, scenario: String) =
        Result.failure<ApprovalDto>(UnsupportedOperationException())

    override suspend fun sendDecision(
        settings: RelaySettings,
        approvalId: String,
        request: DecisionRequestDto
    ): RemoteDecisionOutcome = nextOutcome(approvalId, request)
}

class SyncRepositoryTest {

    private fun criticalApproval() = ApprovalItem(
        id = "apr-fin-4201",
        workflowName = "Stripe Refund",
        sourceSystem = "n8n",
        category = "Finance",
        title = "$420 Refund",
        requester = "Acme",
        riskTier = RiskTier.CRITICAL,
        status = ApprovalStatus.PENDING,
        proposedAction = "Refund $420",
        policyLimit = "$50",
        policyDelta = "+$370",
        requestedAmount = 420.0,
        policyCapAmount = 50.0,
        currency = "USD",
        aiRationale = "Valid duplicate invoice",
        aiConfidence = 0.91,
        enrichmentSource = "deterministic",
        proposedReply = "Refund issued.",
        editedReply = "",
        slaExpiresAtEpochMs = 2_000_000L,
        slaRemainingSeconds = 600L,
        slaExpired = false,
        createdAtEpochMs = 1_000_000L
    )

    @Test
    fun offlineDecisionQueuesInOutboxThenSyncsIdempotently() = runTest {
        val local = FakeLocalSyncStore()
        val remote = FakeRemoteRelayGateway()
        val repo = SyncRepository(local, remote) { 1_500_000L }
        val item = criticalApproval()
        local.upsertApproval(item.toEntity())

        // 1. Offline decision persists in pending outbox
        val offlineSettings = RelaySettings(simulateOffline = true)
        val offlineRes = repo.submitDecision(
            approval = item,
            action = DecisionAction.EDIT_AND_APPROVE,
            authMethod = AuthMethod.PIN,
            editedReply = "Approved with controller note.",
            reason = "",
            settings = offlineSettings
        )
        assertEquals(SyncState.PENDING_RETRY, offlineRes.getOrThrow())
        assertEquals(1, local.getPendingSyncActions().size)
        assertEquals(SyncState.PENDING_RETRY.name, local.receiptsMap.value.values.first().syncState)

        // 2. Reconnect and flush outbox
        val onlineSettings = RelaySettings(simulateOffline = false)
        val summary = repo.flushPendingActions(onlineSettings)
        assertEquals(1, summary.syncedCount)
        assertEquals(0, summary.remainingPendingCount)
        assertEquals(SyncState.SYNCED.name, local.receiptsMap.value.values.first().syncState)
        assertEquals("t=123,v1=abc", local.receiptsMap.value.values.first().signature)
    }

    @Test
    fun conflictFromServerMarksAuditAsConflictResolved() = runTest {
        val local = FakeLocalSyncStore()
        val remote = FakeRemoteRelayGateway().apply {
            nextOutcome = { _, _ -> RemoteDecisionOutcome.Conflict("Already decided by peer") }
        }
        val repo = SyncRepository(local, remote) { 1_500_000L }
        val item = criticalApproval()
        local.upsertApproval(item.toEntity())

        val res = repo.submitDecision(
            approval = item,
            action = DecisionAction.APPROVE,
            authMethod = AuthMethod.BIOMETRIC,
            editedReply = "",
            reason = "",
            settings = RelaySettings(simulateOffline = false)
        )
        assertEquals(SyncState.CONFLICT_RESOLVED, res.getOrThrow())
        assertEquals(0, local.getPendingSyncActions().size)
        assertEquals(SyncState.CONFLICT_RESOLVED.name, local.receiptsMap.value.values.first().syncState)
    }

    @Test
    fun criticalApprovalRejectsOneTapWithoutPinOrBiometric() = runTest {
        val local = FakeLocalSyncStore()
        val remote = FakeRemoteRelayGateway()
        val repo = SyncRepository(local, remote)
        val item = criticalApproval()

        val res = repo.submitDecision(
            approval = item,
            action = DecisionAction.APPROVE,
            authMethod = AuthMethod.ONE_TAP,
            editedReply = "",
            reason = "",
            settings = RelaySettings()
        )
        assertTrue(res.isFailure)
        assertEquals(0, local.getPendingSyncActions().size)
    }
}
