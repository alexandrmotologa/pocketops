package webhook

import (
	"context"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/domain"
	"github.com/alexandrmotologa/pocketops/server/internal/store"
)

func TestDispatcher_RetryDeliveredAndSSRFBlock(t *testing.T) {
	secret := "0123456789abcdef0123456789abcdef"
	st, err := store.Open(":memory:", secret)
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	var hits atomic.Int32
	flakySrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if hits.Add(1) == 1 {
			w.WriteHeader(http.StatusBadGateway)
			return
		}
		w.WriteHeader(http.StatusOK)
	}))
	defer flakySrv.Close()

	ctx := context.Background()
	now := time.Now().UTC()

	// 1. Insert approval with flaky callback and decide it
	err = st.InsertApproval(ctx, domain.ApprovalItem{
		ID:             "apr-cb-1",
		WorkflowName:   "n8n Hook",
		SourceSystem:   "n8n",
		Category:       domain.CategorySupport,
		Title:          "Standard RMA",
		Requester:      "Depot",
		RiskTier:       domain.RiskStandard,
		Status:         domain.StatusPending,
		ProposedAction: "Ship part",
		PolicyLimit:    "USD 50",
		PolicyDelta:    "Within cap",
		AIRationale:    "Warranty",
		AIConfidence:   0.9,
		ProposedReply:  "Shipped.",
		CallbackURL:    flakySrv.URL,
		SLAExpiresAt:   now.Add(time.Hour),
		CreatedAt:      now,
	})
	if err != nil {
		t.Fatalf("insert approval: %v", err)
	}

	_, err = st.DecideApproval(ctx, "apr-cb-1", domain.DecisionRequest{
		ActionID:   "act-cb-1",
		Action:     domain.ActionApprove,
		AuthMethod: domain.AuthOneTap,
	}, now)
	if err != nil {
		t.Fatalf("decide: %v", err)
	}

	disp := NewDispatcher(st, secret, true, nil)

	// Attempt 1 -> 502 -> RETRYING
	disp.ProcessDue(ctx)
	hist, err := st.ListHistory(ctx, 10)
	if err != nil || len(hist) != 1 {
		t.Fatalf("history err=%v len=%d", err, len(hist))
	}
	if hist[0].Receipt.CallbackStatus != "RETRYING" {
		t.Fatalf("expected RETRYING after 502, got %s", hist[0].Receipt.CallbackStatus)
	}

	// Wait past 1s backoff and attempt 2 -> 200 -> DELIVERED
	time.Sleep(1100 * time.Millisecond)
	disp.ProcessDue(ctx)
	hist, _ = st.ListHistory(ctx, 10)
	if hist[0].Receipt.CallbackStatus != "DELIVERED" || hist[0].Receipt.CallbackAttempts != 2 {
		t.Fatalf("expected DELIVERED on attempt 2, got status=%s attempts=%d", hist[0].Receipt.CallbackStatus, hist[0].Receipt.CallbackAttempts)
	}

	// 2. Insert approval targeting metadata IP directly in DB and confirm BLOCKED_SSRF
	err = st.InsertApproval(ctx, domain.ApprovalItem{
		ID:             "apr-cb-ssrf",
		WorkflowName:   "SSRF Hook",
		SourceSystem:   "n8n",
		Category:       domain.CategorySupport,
		Title:          "Metadata Probe",
		Requester:      "Attacker",
		RiskTier:       domain.RiskStandard,
		Status:         domain.StatusPending,
		ProposedAction: "Probe",
		PolicyLimit:    "USD 50",
		PolicyDelta:    "Within cap",
		AIRationale:    "Test",
		AIConfidence:   0.9,
		ProposedReply:  "Ok",
		CallbackURL:    "http://169.254.169.254/latest/meta-data",
		SLAExpiresAt:   now.Add(time.Hour),
		CreatedAt:      now,
	})
	if err != nil {
		t.Fatalf("insert ssrf approval: %v", err)
	}
	_, err = st.DecideApproval(ctx, "apr-cb-ssrf", domain.DecisionRequest{
		ActionID:   "act-cb-ssrf",
		Action:     domain.ActionApprove,
		AuthMethod: domain.AuthOneTap,
	}, now)
	if err != nil {
		t.Fatalf("decide ssrf: %v", err)
	}

	disp.ProcessDue(ctx)
	hist, _ = st.ListHistory(ctx, 10)
	var ssrfStatus string
	for _, h := range hist {
		if h.Receipt.ApprovalID == "apr-cb-ssrf" {
			ssrfStatus = h.Receipt.CallbackStatus
		}
	}
	if ssrfStatus != "BLOCKED_SSRF" {
		t.Fatalf("expected BLOCKED_SSRF, got %s", ssrfStatus)
	}

	// 3. Verify DemoCallbackURL normalizes 0.0.0.0
	cfg := config.Config{
		ListenAddr:          "0.0.0.0:8088",
		AllowLocalCallbacks: true,
		EnableDemoSink:      true,
	}
	if got := cfg.DemoCallbackURL(); got != "http://127.0.0.1:8088/api/callback-sink" {
		t.Fatalf("unexpected DemoCallbackURL: %s", got)
	}
}
