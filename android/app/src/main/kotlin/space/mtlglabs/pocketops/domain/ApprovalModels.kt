package space.mtlglabs.pocketops.domain

enum class RiskTier {
    STANDARD,
    CRITICAL
}

enum class ApprovalStatus {
    PENDING,
    APPROVED,
    EDITED_AND_APPROVED,
    REJECTED
}

enum class DecisionAction {
    APPROVE,
    EDIT_AND_APPROVE,
    REJECT
}

enum class AuthMethod {
    NONE,
    ONE_TAP,
    BIOMETRIC,
    PIN
}

enum class SyncState {
    SYNCED,
    PENDING_RETRY,
    CONFLICT_RESOLVED,
    FAILED
}

data class ApprovalItem(
    val id: String,
    val workflowName: String,
    val sourceSystem: String,
    val category: String,
    val title: String,
    val requester: String,
    val riskTier: RiskTier,
    val status: ApprovalStatus,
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
    val decidedAtEpochMs: Long? = null,
    val decidedBy: String = "",
    val hasPendingLocalSync: Boolean = false
)

data class AuditEntry(
    val actionId: String,
    val receiptId: String,
    val approvalId: String,
    val workflowName: String,
    val category: String,
    val title: String,
    val riskTier: RiskTier,
    val policyDelta: String,
    val action: DecisionAction,
    val status: ApprovalStatus,
    val authMethod: AuthMethod,
    val operatorId: String,
    val editedReply: String,
    val reason: String,
    val signature: String,
    val syncState: SyncState,
    val callbackStatus: String,
    val lastError: String,
    val createdAtEpochMs: Long
)

data class RelaySettings(
    val relayBaseUrl: String = "http://10.0.2.2:8088",
    val apiToken: String = "",
    val operatorName: String = "alex.m@mtlglabs.space",
    val biometricEnabled: Boolean = true,
    val simulateOffline: Boolean = false,
    val hasConfiguredPin: Boolean = false
)

data class GateRequirement(
    val requiresStrongAuth: Boolean,
    val reason: String
)
