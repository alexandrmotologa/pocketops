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
