package policy

import (
	"context"
	"strings"
	"testing"

	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/domain"
)

func TestEvaluate_DeterministicRules(t *testing.T) {
	cfg := config.Config{} // no LLM key -> deterministic fallback

	t.Run("finance over cap becomes critical", func(t *testing.T) {
		res := Evaluate(context.Background(), cfg, domain.InjectEventRequest{
			WorkflowName:    "Stripe Refund",
			Category:        domain.CategoryFinance,
			Title:           "Enterprise Refund",
			Requester:       "Acme",
			ProposedAction:  "Refund $420",
			RequestedAmount: 420,
			PolicyCapAmount: 50,
			Currency:        "USD",
		})
		if res.RiskTier != domain.RiskCritical {
			t.Fatalf("got risk %s, want CRITICAL", res.RiskTier)
		}
		if !strings.Contains(res.PolicyDelta, "420.00") || !strings.Contains(res.PolicyDelta, "50.00") {
			t.Fatalf("unexpected policy delta: %s", res.PolicyDelta)
		}
		if res.EnrichmentSource != "deterministic" {
			t.Fatalf("expected deterministic enrichment, got %s", res.EnrichmentSource)
		}
	})

	t.Run("support within cap stays standard", func(t *testing.T) {
		res := Evaluate(context.Background(), cfg, domain.InjectEventRequest{
			WorkflowName:    "Zendesk Credit",
			Category:        domain.CategorySupport,
			Title:           "10% Loyalty Credit",
			Requester:       "Beta Corp",
			ProposedAction:  "Apply 10% credit",
			RequestedAmount: 10,
			PolicyCapAmount: 15,
			Currency:        "PCT",
		})
		if res.RiskTier != domain.RiskStandard {
			t.Fatalf("got risk %s, want STANDARD", res.RiskTier)
		}
		if !strings.Contains(res.PolicyDelta, "10.0%") {
			t.Fatalf("expected percentage utilization delta, got %q", res.PolicyDelta)
		}
	})

	t.Run("support USD RMA formats currency instead of percent", func(t *testing.T) {
		res := Evaluate(context.Background(), cfg, domain.InjectEventRequest{
			WorkflowName:    "Linear RMA",
			Category:        domain.CategorySupport,
			Title:           "Expedited Hardware RMA",
			Requester:       "Depot #9",
			ProposedAction:  "Ship replacement scanner",
			RequestedAmount: 120,
			PolicyCapAmount: 50,
			Currency:        "USD",
		})
		if res.RiskTier != domain.RiskCritical {
			t.Fatalf("got risk %s, want CRITICAL (2.4x cap)", res.RiskTier)
		}
		if strings.Contains(res.PolicyDelta, "%") || !strings.Contains(res.PolicyDelta, "USD 120.00") {
			t.Fatalf("expected USD formatting, got %q", res.PolicyDelta)
		}
	})

	t.Run("ops production deploy escalates to critical", func(t *testing.T) {
		res := Evaluate(context.Background(), cfg, domain.InjectEventRequest{
			WorkflowName:   "GH Deploy",
			Category:       domain.CategoryOps,
			Title:          "Production Failover",
			Requester:      "deploy-bot",
			ProposedAction: "Promote production read replica",
		})
		if res.RiskTier != domain.RiskCritical {
			t.Fatalf("got risk %s, want CRITICAL", res.RiskTier)
		}
	})
}
