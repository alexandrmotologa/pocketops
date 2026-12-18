package space.mtlglabs.pocketops.data.remote

import kotlinx.serialization.Serializable

@Serializable
data class HealthDto(
    val status: String,
    val service: String,
    val pendingCount: Int = 0,
    val criticalCount: Int = 0,
    val totalReceipts: Int = 0,
    val authRequired: Boolean = false,
    val timestamp: String = ""
)

@Serializable
data class ApprovalsResponseDto(
    val items: List<ApprovalDto> = emptyList(),
    val count: Int = 0
)

@Serializable
data class ApprovalDto(
    val id: String,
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
    val requestedAmount: Double = 0.0,
    val policyCapAmount: Double = 0.0,
    val currency: String = "USD",
    val aiRationale: String,
    val aiConfidence: Double = 0.85,
    val enrichmentSource: String = "deterministic",
    val proposedReply: String,
    val editedReply: String = "",
    val callbackUrl: String = "",
    val slaExpiresAt: String,
    val slaRemainingSeconds: Long = 0L,
    val slaExpired: Boolean = false,
    val createdAt: String,
    val decidedAt: String? = null,
    val decidedBy: String = ""
)

@Serializable
data class DecisionRequestDto(
    val actionId: String,
    val action: String,
    val authMethod: String,
    val operatorId: String,
    val editedReply: String = "",
    val reason: String = ""
)

@Serializable
data class DecisionReceiptDto(
    val receiptId: String,
    val approvalId: String,
    val actionId: String,
    val action: String,
    val status: String,
    val authMethod: String,
    val operatorId: String,
    val editedReply: String = "",
    val reason: String = "",
    val signature: String = "",
    val signedAt: String = "",
    val idempotentReplay: Boolean = false,
    val callbackStatus: String = "NOT_CONFIGURED",
    val callbackAttempts: Int = 0,
    val callbackLastError: String = ""
)

@Serializable
data class DecisionResponseDto(
    val approval: ApprovalDto,
    val receipt: DecisionReceiptDto,
    val idempotentReplay: Boolean = false
)

@Serializable
data class HistoryEntryDto(
    val receipt: DecisionReceiptDto,
    val workflowName: String,
    val category: String,
    val title: String,
    val riskTier: String,
    val policyDelta: String
)

@Serializable
data class HistoryResponseDto(
    val entries: List<HistoryEntryDto> = emptyList(),
    val count: Int = 0
)

@Serializable
data class InjectEventRequestDto(
    val scenario: String = "random"
)
