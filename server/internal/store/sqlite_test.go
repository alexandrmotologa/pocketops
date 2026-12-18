package store

import (
	"context"
	"errors"
	"testing"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/domain"
)

func TestStore_IdempotencyConflictAndCriticalGate(t *testing.T) {
	st, err := Open(":memory:", "test-secret-32-bytes-long-123456")
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	now := time.Now().UTC()
	ctx := context.Background()
	seeded, err := st.SeedIfEmpty(ctx, now, "")
	if err != nil || seeded != 6 {
		t.Fatalf("seed got (%d, %v), want (6, nil)", seeded, err)
	}

	// 1. Critical approval rejects ONE_TAP without biometric/PIN
	_, err = st.DecideApproval(ctx, "apr-fin-4201", domain.DecisionRequest{
		ActionID:   "act-1",
		Action:     domain.ActionApprove,
		AuthMethod: domain.AuthOneTap,
	}, now)
	if !errors.Is(err, ErrAuthRequired) {
		t.Fatalf("expected ErrAuthRequired for critical item, got %v", err)
	}

	// 2. Edit & Approve with PIN succeeds
	res1, err := st.DecideApproval(ctx, "apr-fin-4201", domain.DecisionRequest{
		ActionID:    "act-2",
		Action:      domain.ActionEditAndApprove,
		AuthMethod:  domain.AuthPIN,
		OperatorID:  "alex.m",
		EditedReply: "Refund approved for $420 with controller review note.",
	}, now)
	if err != nil {
		t.Fatalf("expected critical PIN approval to succeed, got %v", err)
	}
	if res1.Approval.Status != domain.StatusEditedAndApproved {
		t.Fatalf("got status %s, want EDITED_AND_APPROVED", res1.Approval.Status)
	}

	// 3. Replaying same actionId returns idempotent receipt without error
	resReplay, err := st.DecideApproval(ctx, "apr-fin-4201", domain.DecisionRequest{
		ActionID:    "act-2",
		Action:      domain.ActionEditAndApprove,
		AuthMethod:  domain.AuthPIN,
		OperatorID:  "alex.m",
		EditedReply: "Refund approved for $420 with controller review note.",
	}, now.Add(5*time.Second))
	if err != nil {
		t.Fatalf("replay failed: %v", err)
	}
	if !resReplay.IdempotentReplay || resReplay.Receipt.ReceiptID != res1.Receipt.ReceiptID {
		t.Fatalf("expected idempotent replay with matching receiptId")
	}

	// 4. Different actionId on already finalized approval returns ErrConflict
	_, err = st.DecideApproval(ctx, "apr-fin-4201", domain.DecisionRequest{
		ActionID:   "act-3",
		Action:     domain.ActionReject,
		AuthMethod: domain.AuthOneTap,
	}, now.Add(10*time.Second))
	if !errors.Is(err, ErrConflict) {
		t.Fatalf("expected ErrConflict, got %v", err)
	}
}

func TestStore_ExpiredStandardRequiresStrongAuth(t *testing.T) {
	st, err := Open(":memory:", "test-secret-32-bytes-long-123456")
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	now := time.Now().UTC()
	ctx := context.Background()
	err = st.InsertApproval(ctx, domain.ApprovalItem{
		ID:             "apr-expired-1",
		WorkflowName:   "Support RMA",
		SourceSystem:   "Zendesk",
		Category:       domain.CategorySupport,
		Title:          "Expired Standard Credit",
		Requester:      "Client",
		RiskTier:       domain.RiskStandard,
		Status:         domain.StatusPending,
		ProposedAction: "Credit $25",
		PolicyLimit:    "$50",
		PolicyDelta:    "Within cap",
		AIRationale:    "Standard warranty",
		AIConfidence:   0.9,
		ProposedReply:  "Approved.",
		SLAExpiresAt:   now.Add(-5 * time.Minute),
		CreatedAt:      now.Add(-65 * time.Minute),
	})
	if err != nil {
		t.Fatalf("insert failed: %v", err)
	}

	_, err = st.DecideApproval(ctx, "apr-expired-1", domain.DecisionRequest{
		ActionID:   "act-exp-1",
		Action:     domain.ActionApprove,
		AuthMethod: domain.AuthOneTap,
	}, now)
	if !errors.Is(err, ErrAuthRequired) {
		t.Fatalf("expected ErrAuthRequired for expired standard approval, got %v", err)
	}

	res, err := st.DecideApproval(ctx, "apr-expired-1", domain.DecisionRequest{
		ActionID:   "act-exp-2",
		Action:     domain.ActionApprove,
		AuthMethod: domain.AuthBiometric,
	}, now)
	if err != nil || res.Approval.Status != domain.StatusApproved {
		t.Fatalf("expected biometric approval on expired standard item, got (%v, %v)", res.Approval.Status, err)
	}
}
