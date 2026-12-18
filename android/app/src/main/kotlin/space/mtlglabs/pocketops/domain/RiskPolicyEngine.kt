package space.mtlglabs.pocketops.domain

import java.util.Locale
import kotlin.math.abs

/**
 * Deterministic client-side policy evaluator mirroring Go relay risk gating rules.
 */
object RiskPolicyEngine {

    fun evaluateGate(item: ApprovalItem, action: DecisionAction): GateRequirement {
        if (action == DecisionAction.REJECT) {
            return GateRequirement(
                requiresStrongAuth = false,
                reason = "Rejection does not authorize external payout or mutation."
            )
        }
        if (item.riskTier == RiskTier.CRITICAL) {
            return GateRequirement(
                requiresStrongAuth = true,
                reason = "Critical risk tier requires Biometric or 4-digit PIN confirmation."
            )
        }
        if (item.slaExpired) {
            return GateRequirement(
                requiresStrongAuth = true,
                reason = "SLA window expired; elevated to Biometric or PIN verification."
            )
        }
        return GateRequirement(
            requiresStrongAuth = false,
            reason = "Within policy cap; eligible for one-tap confirmation."
        )
    }

    fun resolveAction(originalReply: String, draftReply: String): DecisionAction {
        return if (draftReply.trim() != originalReply.trim() && draftReply.isNotBlank()) {
            DecisionAction.EDIT_AND_APPROVE
        } else {
            DecisionAction.APPROVE
        }
    }

    fun formatSlaRemaining(seconds: Long, expired: Boolean): String {
        if (expired || seconds <= 0L) return "SLA EXPIRED"
        val mins = seconds / 60
        val secs = seconds % 60
        return if (mins >= 60) {
            val hrs = mins / 60
            val remMins = mins % 60
            String.format(Locale.US, "%dh %02dm", hrs, remMins)
        } else {
            String.format(Locale.US, "%02dm %02ds", mins, secs)
        }
    }

    fun formatMetricValue(amount: Double, currency: String): String {
        if (amount <= 0.0) return "Policy Gate"
        return when (currency.uppercase(Locale.US)) {
            "PCT" -> String.format(Locale.US, "%.1f%%", amount)
            "USD" -> String.format(Locale.US, "$%.2f", amount)
            else -> String.format(Locale.US, "%s %.2f", currency, amount)
        }
    }

    fun computeOverCapRatio(requested: Double, cap: Double): String? {
        if (cap <= 0.0 || requested <= cap) return null
        val ratio = requested / cap
        val diff = abs(requested - cap)
        return String.format(Locale.US, "+%.2f (%.1fx cap)", diff, ratio)
    }
}
