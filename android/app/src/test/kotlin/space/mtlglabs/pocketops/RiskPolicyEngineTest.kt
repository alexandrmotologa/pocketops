package space.mtlglabs.pocketops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import space.mtlglabs.pocketops.domain.ApprovalItem
import space.mtlglabs.pocketops.domain.ApprovalStatus
import space.mtlglabs.pocketops.domain.DecisionAction
import space.mtlglabs.pocketops.domain.RiskPolicyEngine
import space.mtlglabs.pocketops.domain.RiskTier

class RiskPolicyEngineTest {

    private fun sampleItem(risk: RiskTier, expired: Boolean = false) = ApprovalItem(
        id = "apr-1",
        workflowName = "Stripe Refund",
        sourceSystem = "n8n",
        category = "Finance",
        title = "$420 Refund",
        requester = "Acme",
        riskTier = risk,
        status = ApprovalStatus.PENDING,
        proposedAction = "Refund $420",
        policyLimit = "$50 cap",
        policyDelta = "+$370 (8.4x)",
        requestedAmount = 420.0,
        policyCapAmount = 50.0,
        currency = "USD",
        aiRationale = "Verified duplicate charge",
        aiConfidence = 0.91,
        enrichmentSource = "deterministic",
        proposedReply = "Approved your refund.",
        editedReply = "",
        slaExpiresAtEpochMs = 1_000_000L,
        slaRemainingSeconds = if (expired) 0L else 600L,
        slaExpired = expired,
        createdAtEpochMs = 500_000L
    )

    @Test
    fun criticalApprovalRequiresStrongAuth_butRejectDoesNot() {
        val critical = sampleItem(RiskTier.CRITICAL)
        assertTrue(RiskPolicyEngine.evaluateGate(critical, DecisionAction.APPROVE).requiresStrongAuth)
        assertTrue(RiskPolicyEngine.evaluateGate(critical, DecisionAction.EDIT_AND_APPROVE).requiresStrongAuth)
        assertFalse(RiskPolicyEngine.evaluateGate(critical, DecisionAction.REJECT).requiresStrongAuth)
    }

    @Test
    fun expiredStandardItemEscalatesToStrongAuth() {
        val standardFresh = sampleItem(RiskTier.STANDARD, expired = false)
        val standardExpired = sampleItem(RiskTier.STANDARD, expired = true)

        assertFalse(RiskPolicyEngine.evaluateGate(standardFresh, DecisionAction.APPROVE).requiresStrongAuth)
        assertTrue(RiskPolicyEngine.evaluateGate(standardExpired, DecisionAction.APPROVE).requiresStrongAuth)
    }

    @Test
    fun resolveActionDetectsEditedReply() {
        assertEquals(
            DecisionAction.APPROVE,
            RiskPolicyEngine.resolveAction("Hello world", " Hello world ")
        )
        assertEquals(
            DecisionAction.EDIT_AND_APPROVE,
            RiskPolicyEngine.resolveAction("Hello world", "Hello world with note.")
        )
    }

    @Test
    fun formatSlaAndCurrency() {
        assertEquals("SLA EXPIRED", RiskPolicyEngine.formatSlaRemaining(0, true))
        assertEquals("09m 05s", RiskPolicyEngine.formatSlaRemaining(545, false))
        assertEquals("$420.00", RiskPolicyEngine.formatMetricValue(420.0, "USD"))
        assertEquals("12.0%", RiskPolicyEngine.formatMetricValue(12.0, "PCT"))
    }
}
