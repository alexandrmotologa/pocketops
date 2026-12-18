package space.mtlglabs.pocketops.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.AuditEntry
import space.mtlglabs.pocketops.domain.AuthMethod
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RiskTier
import space.mtlglabs.pocketops.domain.SyncState

@Entity(tableName = "approvals")
data class ApprovalEntity(
    @PrimaryKey val id: String,
    val workflowName: String,
    val sourceSystem: String,
    val category: String,
    val title: String,
    val requester: String,
    val riskTier: String,
    val status: String,
    val proposedAction: String,
    val policyLimit: String,
    val policyDelta: String,
    val requestedAmount: Double,
    val policyCapAmount: Double,
    val currency: String,
    val aiRationale: String,
    val aiConfidence: Double,
    val enrichmentSource: String,
    val proposedReply: String,
    val editedReply: String,
    val slaExpiresAtEpochMs: Long,
    val slaRemainingSeconds: Long,
    val slaExpired: Boolean,
    val createdAtEpochMs: Long,
    val decidedAtEpochMs: Long?,
    val decidedBy: String,
    val hasPendingLocalSync: Boolean
)

@Entity(tableName = "pending_sync_actions")
data class PendingSyncActionEntity(
    @PrimaryKey val actionId: String,
    val approvalId: String,
    val action: String,
    val authMethod: String,
    val operatorId: String,
    val editedReply: String,
    val reason: String,
    val attempts: Int,
    val lastError: String,
    val createdAtEpochMs: Long
)

@Entity(tableName = "audit_receipts")
data class AuditReceiptEntity(
    @PrimaryKey val actionId: String,
    val receiptId: String,
    val approvalId: String,
    val workflowName: String,
    val category: String,
    val title: String,
    val riskTier: String,
    val policyDelta: String,
    val action: String,
    val status: String,
    val authMethod: String,
    val operatorId: String,
    val editedReply: String,
    val reason: String,
    val signature: String,
    val syncState: String,
    val callbackStatus: String,
    val lastError: String,
    val createdAtEpochMs: Long
)

fun ApprovalEntity.toDomain(): ApprovalItem = ApprovalItem(
    id = id,
    workflowName = workflowName,
    sourceSystem = sourceSystem,
    category = category,
    title = title,
    requester = requester,
    riskTier = runCatching { RiskTier.valueOf(riskTier) }.getOrDefault(RiskTier.STANDARD),
    status = runCatching { ApprovalStatus.valueOf(status) }.getOrDefault(ApprovalStatus.PENDING),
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
    slaExpiresAtEpochMs = slaExpiresAtEpochMs,
    slaRemainingSeconds = slaRemainingSeconds,
    slaExpired = slaExpired,
    createdAtEpochMs = createdAtEpochMs,
    decidedAtEpochMs = decidedAtEpochMs,
    decidedBy = decidedBy,
    hasPendingLocalSync = hasPendingLocalSync
)

fun ApprovalItem.toEntity(): ApprovalEntity = ApprovalEntity(
    id = id,
    workflowName = workflowName,
    sourceSystem = sourceSystem,
    category = category,
    title = title,
    requester = requester,
    riskTier = riskTier.name,
    status = status.name,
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
    slaExpiresAtEpochMs = slaExpiresAtEpochMs,
    slaRemainingSeconds = slaRemainingSeconds,
    slaExpired = slaExpired,
    createdAtEpochMs = createdAtEpochMs,
    decidedAtEpochMs = decidedAtEpochMs,
    decidedBy = decidedBy,
    hasPendingLocalSync = hasPendingLocalSync
)

fun AuditReceiptEntity.toDomain(): AuditEntry = AuditEntry(
    actionId = actionId,
    receiptId = receiptId,
    approvalId = approvalId,
    workflowName = workflowName,
    category = category,
    title = title,
    riskTier = runCatching { RiskTier.valueOf(riskTier) }.getOrDefault(RiskTier.STANDARD),
    policyDelta = policyDelta,
    action = runCatching { DecisionAction.valueOf(action) }.getOrDefault(DecisionAction.APPROVE),
    status = runCatching { ApprovalStatus.valueOf(status) }.getOrDefault(ApprovalStatus.APPROVED),
    authMethod = runCatching { AuthMethod.valueOf(authMethod) }.getOrDefault(AuthMethod.ONE_TAP),
    operatorId = operatorId,
    editedReply = editedReply,
    reason = reason,
    signature = signature,
    syncState = runCatching { SyncState.valueOf(syncState) }.getOrDefault(SyncState.PENDING_RETRY),
    callbackStatus = callbackStatus,
    lastError = lastError,
    createdAtEpochMs = createdAtEpochMs
)
