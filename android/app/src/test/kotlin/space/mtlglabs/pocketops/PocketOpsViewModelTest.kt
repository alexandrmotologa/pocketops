package space.mtlglabs.pocketops

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import space.mtlglabs.pocketops.data.local.ApprovalEntity
import space.mtlglabs.pocketops.data.local.AuditReceiptEntity
import space.mtlglabs.pocketops.data.local.PendingSyncActionEntity
import space.mtlglabs.pocketops.data.local.toDomain
import space.mtlglabs.pocketops.data.sync.toEntity as dtoToEntity
import space.mtlglabs.pocketops.data.remote.ApprovalDto
import space.mtlglabs.pocketops.data.remote.DecisionReceiptDto
import space.mtlglabs.pocketops.data.remote.DecisionRequestDto
import space.mtlglabs.pocketops.data.remote.DecisionResponseDto
import space.mtlglabs.pocketops.data.remote.HealthDto
import space.mtlglabs.pocketops.data.remote.HistoryEntryDto
import space.mtlglabs.pocketops.data.security.PinHasher
import space.mtlglabs.pocketops.data.security.PinRecord
import space.mtlglabs.pocketops.data.security.PinStorage
import space.mtlglabs.pocketops.data.sync.LocalSyncStore
import space.mtlglabs.pocketops.data.sync.RemoteDecisionOutcome
import space.mtlglabs.pocketops.data.sync.RemoteRelayGateway
import space.mtlglabs.pocketops.data.sync.SyncRepository
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RelaySettings
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState
import space.mtlglabs.pocketops.ui.PocketOpsViewModel

@OptIn(ExperimentalCoroutinesApi::class)
class PocketOpsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun pinGateUnlocksCriticalApprovalAndUpdatesQueueState() = runTest {
        val pinStorage = object : PinStorage {
            var rec: PinRecord? = null
            override fun loadPinRecord() = rec
            override fun savePinRecord(record: PinRecord) { rec = record }
            override fun clearPinRecord() { rec = null }
        }
        val pinHasher = PinHasher(pinStorage)
        pinHasher.setPin("2580")

        val approvalsFlow = MutableStateFlow(
            listOf(
                ApprovalEntity(
                    id = "apr-crit-1",
                    workflowName = "Stripe Refund",
                    sourceSystem = "n8n",
                    category = "Finance",
                    title = "$420 Refund",
                    requester = "Northstar",
                    riskTier = RiskTier.CRITICAL.name,
                    status = ApprovalStatus.PENDING.name,
                    proposedAction = "Refund $420",
                    policyLimit = "$50",
                    policyDelta = "+$370",
                    requestedAmount = 420.0,
                    policyCapAmount = 50.0,
                    currency = "USD",
                    aiRationale = "Duplicate charge",
                    aiConfidence = 0.92,
                    enrichmentSource = "deterministic",
                    proposedReply = "Approved.",
                    editedReply = "",
                    slaExpiresAtEpochMs = System.currentTimeMillis() + 600_000L,
                    slaRemainingSeconds = 600L,
                    slaExpired = false,
                    createdAtEpochMs = System.currentTimeMillis(),
                    decidedAtEpochMs = null,
                    decidedBy = "",
                    hasPendingLocalSync = false
                )
            )
        )
        val pendingFlow = MutableStateFlow<List<PendingSyncActionEntity>>(emptyList())
        val receiptsFlow = MutableStateFlow<List<AuditReceiptEntity>>(emptyList())

        val local = object : LocalSyncStore {
            override fun observeApprovals() = MutableStateFlow(emptyList<ApprovalItem>()).let {
                kotlinx.coroutines.flow.flow {
                    approvalsFlow.collect { list -> emit(list.map { it.toDomain() }) }
                }
            }
            override fun observeAuditReceipts() = kotlinx.coroutines.flow.flow {
                receiptsFlow.collect { list -> emit(list.map { it.toDomain() }) }
            }
            override fun observePendingCount() = kotlinx.coroutines.flow.flow {
                pendingFlow.collect { emit(it.size) }
            }
            override suspend fun getApprovalById(id: String) = approvalsFlow.value.firstOrNull { it.id == id }
            override suspend fun recordLocalDecision(
                updatedApproval: ApprovalEntity,
                pendingAction: PendingSyncActionEntity,
                auditReceipt: AuditReceiptEntity
            ) {
                approvalsFlow.value = listOf(updatedApproval)
                pendingFlow.value = listOf(pendingAction)
                receiptsFlow.value = listOf(auditReceipt)
            }
            override suspend fun getPendingSyncActions() = pendingFlow.value
            override suspend fun markSyncSuccess(action: PendingSyncActionEntity, response: DecisionResponseDto) {
                pendingFlow.value = emptyList()
                approvalsFlow.value = listOf(response.approval.dtoToEntity(false))
                receiptsFlow.value = receiptsFlow.value.map { it.copy(syncState = SyncState.SYNCED.name) }
            }
            override suspend fun markSyncConflict(action: PendingSyncActionEntity, message: String) {}
            override suspend fun markSyncError(actionId: String, message: String, permanentFailure: Boolean) {}
            override suspend fun replaceRemoteApprovals(items: List<ApprovalEntity>) {}
            override suspend fun upsertRemoteHistory(entries: List<AuditReceiptEntity>) {}
            override suspend fun upsertApproval(item: ApprovalEntity) {}
        }

        val remote = object : RemoteRelayGateway {
            override suspend fun checkHealth(settings: RelaySettings) = Result.success(HealthDto("ok", "pocketops"))
            override suspend fun fetchApprovals(settings: RelaySettings) = Result.success(emptyList<ApprovalDto>())
            override suspend fun fetchHistory(settings: RelaySettings) = Result.success(emptyList<HistoryEntryDto>())
            override suspend fun injectSampleEvent(settings: RelaySettings, scenario: String) =
                Result.failure<ApprovalDto>(UnsupportedOperationException())
            override suspend fun sendDecision(
                settings: RelaySettings,
                approvalId: String,
                request: DecisionRequestDto
            ): RemoteDecisionOutcome {
                val cur = approvalsFlow.value.first()
                return RemoteDecisionOutcome.Success(
                    DecisionResponseDto(
                        approval = ApprovalDto(
                            id = cur.id,
                            workflowName = cur.workflowName,
                            sourceSystem = cur.sourceSystem,
                            category = cur.category,
                            title = cur.title,
                            requester = cur.requester,
                            riskTier = cur.riskTier,
                            status = "APPROVED",
                            proposedAction = cur.proposedAction,
                            policyLimit = cur.policyLimit,
                            policyDelta = cur.policyDelta,
                            aiRationale = cur.aiRationale,
                            proposedReply = cur.proposedReply,
                            slaExpiresAt = "2026-12-18T18:00:00Z",
                            createdAt = "2026-12-18T16:00:00Z"
                        ),
                        receipt = DecisionReceiptDto(
                            receiptId = "rcpt-1",
                            approvalId = cur.id,
                            actionId = request.actionId,
                            action = request.action,
                            status = "APPROVED",
                            authMethod = request.authMethod,
                            operatorId = request.operatorId,
                            signature = "t=1,v1=sig",
                            signedAt = "2026-12-18T16:01:00Z"
                        )
                    )
                )
            }
        }

        val settingsState = MutableStateFlow(RelaySettings(biometricEnabled = false))
        val repo = SyncRepository(local, remote)
        val vm = PocketOpsViewModel(
            repository = repo,
            pinHasher = pinHasher,
            settingsFlow = settingsState,
            updateSettingsAction = { fn -> settingsState.value = fn(settingsState.value) },
            enableLiveSync = false
        )

        // Start collecting stateIn
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        val initialItem = vm.uiState.first { it.approvals.isNotEmpty() }.approvals.first()
        vm.requestDecision(initialItem, DecisionAction.APPROVE, initialItem.proposedReply)
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.pinChallenge)

        // Wrong PIN updates errorMessage and keeps challenge open
        vm.submitPin("1111")
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.pinChallenge?.errorMessage)

        // Correct PIN dismisses challenge and syncs decision
        vm.submitPin("2580")
        advanceUntilIdle()
        assertNull(vm.uiState.value.pinChallenge)
        assertEquals(0, vm.uiState.value.filteredApprovals.size)
        assertEquals(SyncState.SYNCED, vm.uiState.value.auditEntries.first().syncState)

        // Rejects remote cleartext http:// URL without mutating settings
        vm.updateRelayConfig("http://prod.example.com:8088", "", "alex.m@mtlglabs.space")
        advanceUntilIdle()
        assertEquals("http://10.0.2.2:8088", settingsState.value.relayBaseUrl)
        assertNotNull(vm.uiState.value.snackbarMessage)

        collector.cancel()
    }
}
