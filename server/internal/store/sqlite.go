package store

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	_ "modernc.org/sqlite"

	"github.com/alexandrmotologa/pocketops/server/internal/domain"
	"github.com/alexandrmotologa/pocketops/server/internal/security"
)

var (
	ErrNotFound     = errors.New("approval not found")
	ErrConflict     = errors.New("approval already finalized by another action")
	ErrAuthRequired = errors.New("biometric or PIN verification required for critical approval")
	ErrInvalidInput = errors.New("invalid decision input")
)

type Store struct {
	db         *sql.DB
	writeMu    sync.Mutex
	hmacSecret string
}

type ApprovalFilter struct {
	Category string
	Status   string
	Risk     string
	Query    string
}

type DecideResult struct {
	Approval         domain.ApprovalItem
	Receipt          domain.DecisionReceipt
	IdempotentReplay bool
	Delivery         *domain.CallbackDelivery
}

func Open(dbPath string, hmacSecret string) (*Store, error) {
	if dbPath != ":memory:" {
		dir := filepath.Dir(dbPath)
		if dir != "" && dir != "." {
			if err := os.MkdirAll(dir, 0o755); err != nil {
				return nil, fmt.Errorf("create db directory: %w", err)
			}
		}
	}

	dsn := dbPath
	if dbPath != ":memory:" {
		dsn = fmt.Sprintf("file:%s?_pragma=journal_mode(WAL)&_pragma=busy_timeout(5000)&_pragma=foreign_keys(1)", filepath.ToSlash(dbPath))
	}

	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	db.SetMaxOpenConns(1)

	s := &Store{db: db, hmacSecret: hmacSecret}
	if err := s.migrate(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return s, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func (s *Store) migrate() error {
	schema := `
CREATE TABLE IF NOT EXISTS approvals (
	id TEXT PRIMARY KEY,
	workflow_name TEXT NOT NULL,
	source_system TEXT NOT NULL,
	category TEXT NOT NULL,
	title TEXT NOT NULL,
	requester TEXT NOT NULL,
	risk_tier TEXT NOT NULL,
	status TEXT NOT NULL,
	proposed_action TEXT NOT NULL,
	policy_limit TEXT NOT NULL,
	policy_delta TEXT NOT NULL,
	requested_amount REAL NOT NULL DEFAULT 0,
	policy_cap_amount REAL NOT NULL DEFAULT 0,
	currency TEXT NOT NULL DEFAULT 'USD',
	ai_rationale TEXT NOT NULL,
	ai_confidence REAL NOT NULL,
	enrichment_source TEXT NOT NULL DEFAULT 'deterministic',
	proposed_reply TEXT NOT NULL,
	edited_reply TEXT NOT NULL DEFAULT '',
	callback_url TEXT NOT NULL DEFAULT '',
	sla_expires_at TEXT NOT NULL,
	created_at TEXT NOT NULL,
	decided_at TEXT,
	decided_by TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_approvals_status_risk ON approvals(status, risk_tier, sla_expires_at);

CREATE TABLE IF NOT EXISTS decision_receipts (
	receipt_id TEXT PRIMARY KEY,
	approval_id TEXT NOT NULL REFERENCES approvals(id),
	action_id TEXT NOT NULL UNIQUE,
	action TEXT NOT NULL,
	status TEXT NOT NULL,
	auth_method TEXT NOT NULL,
	operator_id TEXT NOT NULL,
	edited_reply TEXT NOT NULL DEFAULT '',
	reason TEXT NOT NULL DEFAULT '',
	signature TEXT NOT NULL,
	signed_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS callback_deliveries (
	id TEXT PRIMARY KEY,
	approval_id TEXT NOT NULL REFERENCES approvals(id),
	receipt_id TEXT NOT NULL REFERENCES decision_receipts(receipt_id),
	action_id TEXT NOT NULL,
	target_url TEXT NOT NULL,
	payload_json TEXT NOT NULL,
	signature TEXT NOT NULL,
	status TEXT NOT NULL,
	attempts INTEGER NOT NULL DEFAULT 0,
	last_http_status INTEGER NOT NULL DEFAULT 0,
	last_error TEXT NOT NULL DEFAULT '',
	next_attempt_at TEXT NOT NULL,
	delivered_at TEXT
);

CREATE INDEX IF NOT EXISTS idx_callbacks_pending ON callback_deliveries(status, next_attempt_at);
`
	_, err := s.db.Exec(schema)
	return err
}

// SeedIfEmpty populates realistic multi-domain workflow pauses when the database is empty.
func (s *Store) SeedIfEmpty(ctx context.Context, now time.Time, demoCallbackURL string) (int, error) {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()

	var count int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM approvals`).Scan(&count); err != nil {
		return 0, err
	}
	if count > 0 {
		return 0, nil
	}

	seeds := []domain.ApprovalItem{
		{
			ID:               "apr-fin-4201",
			WorkflowName:     "n8n: Stripe Enterprise Refund Guard",
			SourceSystem:     "Stripe Billing + n8n",
			Category:         domain.CategoryFinance,
			Title:            "$420.00 Enterprise Refund vs $50.00 Cap",
			Requester:        "Northstar Logistics (acct_9481)",
			RiskTier:         domain.RiskCritical,
			Status:           domain.StatusPending,
			ProposedAction:   "Issue partial invoice refund of $420.00",
			PolicyLimit:      "USD 50.00 automated refund cap",
			PolicyDelta:      "USD 420.00 requested vs 50.00 cap (+370.00 / 8.4x)",
			RequestedAmount:  420.00,
			PolicyCapAmount:  50.00,
			Currency:         "USD",
			AIRationale:      "Customer reported duplicate seat provisioning after SSO migration. Invoice history shows $1,980 paid over 6 months with zero prior disputes.",
			AIConfidence:     0.91,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Hi Elena, we verified the duplicate SSO seat charge on invoice #INV-8841 and approved a $420.00 refund back to your corporate card.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(18 * time.Minute),
			CreatedAt:        now.Add(-7 * time.Minute),
		},
		{
			ID:               "apr-hr-1850",
			WorkflowName:     "Workday Off-Cycle Payroll Gate",
			SourceSystem:     "Workday HRIS",
			Category:         domain.CategoryHR,
			Title:            "$1,850 Off-Cycle Retention Bonus",
			Requester:        "M. Vance (Platform Engineering)",
			RiskTier:         domain.RiskCritical,
			Status:           domain.StatusPending,
			ProposedAction:   "Release off-cycle payroll adjustment of $1,850.00",
			PolicyLimit:      "USD 500.00 manager discretionary cap",
			PolicyDelta:      "USD 1850.00 exception vs 500.00 manager cap (+1350.00)",
			RequestedAmount:  1850.00,
			PolicyCapAmount:  500.00,
			Currency:         "USD",
			AIRationale:      "On-call incident recovery bonus approved by VP Engineering in Jira HR-412, exceeding automated payroll cap by 3.7x.",
			AIConfidence:     0.86,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Off-cycle adjustment of $1,850.00 approved for Friday payroll run under Jira reference HR-412.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(42 * time.Minute),
			CreatedAt:        now.Add(-14 * time.Minute),
		},
		{
			ID:               "apr-ops-9012",
			WorkflowName:     "PagerDuty Production Cutover Bot",
			SourceSystem:     "GitHub Actions + Terraform",
			Category:         domain.CategoryOps,
			Title:            "Promote EU-Central Read Replica & IAM Role",
			Requester:        "deploy-bot (release-v2.18.4)",
			RiskTier:         domain.RiskCritical,
			Status:           domain.StatusPending,
			ProposedAction:   "Execute production database failover and grant temporary db_admin role",
			PolicyLimit:      "Change freeze outside 02:00-05:00 UTC window",
			PolicyDelta:      "Production infrastructure change outside standard maintenance window",
			RequestedAmount:  0,
			PolicyCapAmount:  0,
			Currency:         "USD",
			AIRationale:      "Primary eu-central-1 replica lag exceeded 4.2s p99. Canary health checks passed 14/14 probes; temporary IAM elevation auto-revokes in 30 minutes.",
			AIConfidence:     0.89,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Authorized emergency failover for release-v2.18.4. Verify replication lag returns below 150ms within 5 minutes.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(11 * time.Minute),
			CreatedAt:        now.Add(-3 * time.Minute),
		},
		{
			ID:               "apr-sup-3104",
			WorkflowName:     "Zendesk VIP Escalation Router",
			SourceSystem:     "Zendesk + n8n",
			Category:         domain.CategorySupport,
			Title:            "12% Annual Renewal Courtesy Credit",
			Requester:        "Apex Health Systems (Enterprise)",
			RiskTier:         domain.RiskStandard,
			Status:           domain.StatusPending,
			ProposedAction:   "Apply 12% loyalty credit ($144.00) to renewal quote",
			PolicyLimit:      "15.0% VIP retention credit allowance",
			PolicyDelta:      "Within 15.0% VIP retention cap (12.0% requested)",
			RequestedAmount:  12.0,
			PolicyCapAmount:  15.0,
			Currency:         "PCT",
			AIRationale:      "Account NPS dropped after Tuesday webhook latency spike. Applying 12% credit preserves $18,000 ARR renewal without crossing the 15% threshold.",
			AIConfidence:     0.94,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Hi Marcus, thank you for flagging Tuesday's latency window. We applied a 12% courtesy credit to your upcoming renewal invoice.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(95 * time.Minute),
			CreatedAt:        now.Add(-22 * time.Minute),
		},
		{
			ID:               "apr-fin-2209",
			WorkflowName:     "Brex Vendor Seat Expansion",
			SourceSystem:     "Brex + Slack Workflow",
			Category:         domain.CategoryFinance,
			Title:            "$180.00 Figma Dev Seat Expansion",
			Requester:        "Design Systems Team",
			RiskTier:         domain.RiskStandard,
			Status:           domain.StatusPending,
			ProposedAction:   "Provision 4 quarterly Figma Dev seats ($180.00)",
			PolicyLimit:      "USD 200.00 departmental software cap",
			PolicyDelta:      "Within USD 200.00 cap (90% utilization)",
			RequestedAmount:  180.00,
			PolicyCapAmount:  200.00,
			Currency:         "USD",
			AIRationale:      "Four new contractors onboarded to sprint Q4-UI. Monthly software budget has $640 remaining.",
			AIConfidence:     0.95,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Approved 4 Figma Dev seats for Design Systems under Q4 tooling allocation.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(140 * time.Minute),
			CreatedAt:        now.Add(-35 * time.Minute),
		},
		{
			ID:               "apr-sup-1190",
			WorkflowName:     "Linear Hardware RMA Dispatch",
			SourceSystem:     "Linear + Shippo",
			Category:         domain.CategorySupport,
			Title:            "$42.00 Overnight Replacement Scanner",
			Requester:        "Harbor Freight Depot #14",
			RiskTier:         domain.RiskStandard,
			Status:           domain.StatusPending,
			ProposedAction:   "Dispatch overnight replacement barcode scanner ($42.00 shipping)",
			PolicyLimit:      "USD 50.00 RMA courier cap",
			PolicyDelta:      "Within USD 50.00 RMA courier cap",
			RequestedAmount:  42.00,
			PolicyCapAmount:  50.00,
			Currency:         "USD",
			AIRationale:      "Hardware telemetry confirms battery fault under warranty. Overnight shipping keeps warehouse dock operational tomorrow morning.",
			AIConfidence:     0.93,
			EnrichmentSource: "deterministic",
			ProposedReply:    "Replacement scanner dispatched via overnight air. Tracking number will follow in ticket RMA-1190.",
			CallbackURL:      demoCallbackURL,
			SLAExpiresAt:     now.Add(55 * time.Minute),
			CreatedAt:        now.Add(-19 * time.Minute),
		},
	}

	for _, item := range seeds {
		if err := s.insertApprovalLocked(ctx, item); err != nil {
			return 0, err
		}
	}
	return len(seeds), nil
}

func (s *Store) InsertApproval(ctx context.Context, item domain.ApprovalItem) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()
	return s.insertApprovalLocked(ctx, item)
}

func (s *Store) insertApprovalLocked(ctx context.Context, item domain.ApprovalItem) error {
	_, err := s.db.ExecContext(ctx, `
INSERT INTO approvals (
	id, workflow_name, source_system, category, title, requester,
	risk_tier, status, proposed_action, policy_limit, policy_delta,
	requested_amount, policy_cap_amount, currency, ai_rationale,
	ai_confidence, enrichment_source, proposed_reply, edited_reply,
	callback_url, sla_expires_at, created_at, decided_at, decided_by
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, '')`,
		item.ID, item.WorkflowName, item.SourceSystem, string(item.Category),
		item.Title, item.Requester, string(item.RiskTier), string(item.Status),
		item.ProposedAction, item.PolicyLimit, item.PolicyDelta,
		item.RequestedAmount, item.PolicyCapAmount, item.Currency,
		item.AIRationale, item.AIConfidence, item.EnrichmentSource,
		item.ProposedReply, item.EditedReply, item.CallbackURL,
		item.SLAExpiresAt.UTC().Format(time.RFC3339Nano),
		item.CreatedAt.UTC().Format(time.RFC3339Nano),
	)
	return err
}

func (s *Store) ListApprovals(ctx context.Context, f ApprovalFilter, now time.Time) ([]domain.ApprovalItem, error) {
	var clauses []string
	var args []any

	if f.Category != "" && !strings.EqualFold(f.Category, "All") {
		clauses = append(clauses, "category = ?")
		args = append(args, f.Category)
	}
	if f.Status != "" && !strings.EqualFold(f.Status, "ALL") {
		clauses = append(clauses, "status = ?")
		args = append(args, strings.ToUpper(f.Status))
	}
	if f.Risk != "" && !strings.EqualFold(f.Risk, "ALL") {
		clauses = append(clauses, "risk_tier = ?")
		args = append(args, strings.ToUpper(f.Risk))
	}
	if q := strings.TrimSpace(f.Query); q != "" {
		clauses = append(clauses, "(LOWER(title) LIKE ? OR LOWER(workflow_name) LIKE ? OR LOWER(requester) LIKE ? OR LOWER(proposed_action) LIKE ?)")
		pat := "%" + strings.ToLower(q) + "%"
		args = append(args, pat, pat, pat, pat)
	}

	query := `
SELECT id, workflow_name, source_system, category, title, requester,
       risk_tier, status, proposed_action, policy_limit, policy_delta,
       requested_amount, policy_cap_amount, currency, ai_rationale,
       ai_confidence, enrichment_source, proposed_reply, edited_reply,
       callback_url, sla_expires_at, created_at, decided_at, decided_by
FROM approvals`
	if len(clauses) > 0 {
		query += " WHERE " + strings.Join(clauses, " AND ")
	}
	query += " ORDER BY CASE WHEN status = 'PENDING' THEN 0 ELSE 1 END, CASE WHEN risk_tier = 'CRITICAL' THEN 0 ELSE 1 END, sla_expires_at ASC"

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var items []domain.ApprovalItem
	for rows.Next() {
		item, err := scanApproval(rows, now)
		if err != nil {
			return nil, err
		}
		items = append(items, item)
	}
	if items == nil {
		items = []domain.ApprovalItem{}
	}
	return items, rows.Err()
}

func (s *Store) GetApproval(ctx context.Context, id string, now time.Time) (domain.ApprovalItem, error) {
	row := s.db.QueryRowContext(ctx, `
SELECT id, workflow_name, source_system, category, title, requester,
       risk_tier, status, proposed_action, policy_limit, policy_delta,
       requested_amount, policy_cap_amount, currency, ai_rationale,
       ai_confidence, enrichment_source, proposed_reply, edited_reply,
       callback_url, sla_expires_at, created_at, decided_at, decided_by
FROM approvals WHERE id = ?`, id)

	item, err := scanApproval(row, now)
	if errors.Is(err, sql.ErrNoRows) {
		return domain.ApprovalItem{}, ErrNotFound
	}
	return item, err
}

// DecideApproval atomically records an approval or rejection with idempotent actionId replay protection.
func (s *Store) DecideApproval(ctx context.Context, approvalID string, req domain.DecisionRequest, now time.Time) (DecideResult, error) {
	if strings.TrimSpace(req.ActionID) == "" {
		return DecideResult{}, fmt.Errorf("%w: actionId is required", ErrInvalidInput)
	}
	switch req.Action {
	case domain.ActionApprove, domain.ActionEditAndApprove, domain.ActionReject:
	default:
		return DecideResult{}, fmt.Errorf("%w: unsupported action %q", ErrInvalidInput, req.Action)
	}
	if req.Action == domain.ActionEditAndApprove && strings.TrimSpace(req.EditedReply) == "" {
		return DecideResult{}, fmt.Errorf("%w: editedReply is required for EDIT_AND_APPROVE", ErrInvalidInput)
	}
	if strings.TrimSpace(req.OperatorID) == "" {
		req.OperatorID = "mobile-approver"
	}

	s.writeMu.Lock()
	defer s.writeMu.Unlock()

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return DecideResult{}, err
	}
	defer func() { _ = tx.Rollback() }()

	// 1. Check idempotent replay by actionId first.
	existingReceipt, err := getReceiptByActionIDTx(ctx, tx, req.ActionID)
	if err == nil {
		if existingReceipt.ApprovalID != approvalID {
			return DecideResult{}, fmt.Errorf("%w: actionId bound to another approval", ErrConflict)
		}
		item, err := getApprovalTx(ctx, tx, approvalID, now)
		if err != nil {
			return DecideResult{}, err
		}
		existingReceipt.IdempotentReplay = true
		return DecideResult{
			Approval:         item,
			Receipt:          existingReceipt,
			IdempotentReplay: true,
		}, nil
	} else if !errors.Is(err, sql.ErrNoRows) {
		return DecideResult{}, err
	}

	// 2. Load target approval.
	item, err := getApprovalTx(ctx, tx, approvalID, now)
	if errors.Is(err, sql.ErrNoRows) {
		return DecideResult{}, ErrNotFound
	}
	if err != nil {
		return DecideResult{}, err
	}

	// 3. Reject competing decisions when already finalized.
	if item.Status != domain.StatusPending {
		return DecideResult{Approval: item}, ErrConflict
	}

	// 4. Enforce biometric/PIN gating for CRITICAL or SLA-expired approvals (Reject remains one-tap).
	requiresStrongAuth := item.RiskTier == domain.RiskCritical || item.SLAExpired
	if req.Action != domain.ActionReject && requiresStrongAuth {
		if req.AuthMethod != domain.AuthBiometric && req.AuthMethod != domain.AuthPIN {
			return DecideResult{}, ErrAuthRequired
		}
	}
	if req.AuthMethod == "" {
		req.AuthMethod = domain.AuthOneTap
	}

	nextStatus := domain.StatusApproved
	editedReply := item.EditedReply
	switch req.Action {
	case domain.ActionEditAndApprove:
		nextStatus = domain.StatusEditedAndApproved
		editedReply = strings.TrimSpace(req.EditedReply)
	case domain.ActionReject:
		nextStatus = domain.StatusRejected
	}

	receiptID := "rcpt-" + uuid.NewString()[:12]
	ts := now.UTC()
	payloadForSig := map[string]any{
		"receiptId":   receiptID,
		"approvalId":  item.ID,
		"actionId":    req.ActionID,
		"action":      req.Action,
		"status":      nextStatus,
		"authMethod":  req.AuthMethod,
		"operatorId":  req.OperatorID,
		"editedReply": editedReply,
		"reason":      req.Reason,
		"signedAt":    ts.Format(time.RFC3339),
	}
	rawSigBody, err := json.Marshal(payloadForSig)
	if err != nil {
		return DecideResult{}, err
	}
	signature := security.SignPayload(s.hmacSecret, ts.Unix(), rawSigBody)

	_, err = tx.ExecContext(ctx, `
UPDATE approvals
SET status = ?, edited_reply = ?, decided_at = ?, decided_by = ?
WHERE id = ?`,
		string(nextStatus), editedReply, ts.Format(time.RFC3339Nano), req.OperatorID, item.ID,
	)
	if err != nil {
		return DecideResult{}, err
	}

	_, err = tx.ExecContext(ctx, `
INSERT INTO decision_receipts (
	receipt_id, approval_id, action_id, action, status, auth_method,
	operator_id, edited_reply, reason, signature, signed_at
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		receiptID, item.ID, req.ActionID, string(req.Action), string(nextStatus),
		string(req.AuthMethod), req.OperatorID, editedReply, req.Reason,
		signature, ts.Format(time.RFC3339Nano),
	)
	if err != nil {
		return DecideResult{}, err
	}

	var delivery *domain.CallbackDelivery
	callbackStatus := "NOT_CONFIGURED"
	if strings.TrimSpace(item.CallbackURL) != "" {
		callbackStatus = "QUEUED"
		delID := "cb-" + uuid.NewString()[:12]
		del := domain.CallbackDelivery{
			ID:            delID,
			ApprovalID:    item.ID,
			ReceiptID:     receiptID,
			ActionID:      req.ActionID,
			TargetURL:     item.CallbackURL,
			PayloadJSON:   string(rawSigBody),
			Signature:     signature,
			Status:        "PENDING",
			Attempts:      0,
			NextAttemptAt: ts,
		}
		_, err = tx.ExecContext(ctx, `
INSERT INTO callback_deliveries (
	id, approval_id, receipt_id, action_id, target_url, payload_json,
	signature, status, attempts, last_http_status, last_error, next_attempt_at
) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, '', ?)`,
			del.ID, del.ApprovalID, del.ReceiptID, del.ActionID, del.TargetURL,
			del.PayloadJSON, del.Signature, del.Status, ts.Format(time.RFC3339Nano),
		)
		if err != nil {
			return DecideResult{}, err
		}
		delivery = &del
	}

	if err := tx.Commit(); err != nil {
		return DecideResult{}, err
	}

	item.Status = nextStatus
	item.EditedReply = editedReply
	item.DecidedAt = &ts
	item.DecidedBy = req.OperatorID

	receipt := domain.DecisionReceipt{
		ReceiptID:      receiptID,
		ApprovalID:     item.ID,
		ActionID:       req.ActionID,
		Action:         req.Action,
		Status:         nextStatus,
		AuthMethod:     req.AuthMethod,
		OperatorID:     req.OperatorID,
		EditedReply:    editedReply,
		Reason:         req.Reason,
		Signature:      signature,
		SignedAt:       ts,
		CallbackStatus: callbackStatus,
	}

	return DecideResult{
		Approval: item,
		Receipt:  receipt,
		Delivery: delivery,
	}, nil
}

func (s *Store) ListHistory(ctx context.Context, limit int) ([]domain.HistoryEntry, error) {
	if limit <= 0 || limit > 200 {
		limit = 50
	}
	rows, err := s.db.QueryContext(ctx, `
SELECT r.receipt_id, r.approval_id, r.action_id, r.action, r.status,
       r.auth_method, r.operator_id, r.edited_reply, r.reason, r.signature, r.signed_at,
       COALESCE(c.status, 'NOT_CONFIGURED'), COALESCE(c.attempts, 0), COALESCE(c.last_error, ''),
       a.workflow_name, a.category, a.title, a.risk_tier, a.policy_delta
FROM decision_receipts r
JOIN approvals a ON a.id = r.approval_id
LEFT JOIN callback_deliveries c ON c.receipt_id = r.receipt_id
ORDER BY r.signed_at DESC
LIMIT ?`, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var entries []domain.HistoryEntry
	for rows.Next() {
		var e domain.HistoryEntry
		var signedAtStr string
		err := rows.Scan(
			&e.Receipt.ReceiptID, &e.Receipt.ApprovalID, &e.Receipt.ActionID,
			&e.Receipt.Action, &e.Receipt.Status, &e.Receipt.AuthMethod,
			&e.Receipt.OperatorID, &e.Receipt.EditedReply, &e.Receipt.Reason,
			&e.Receipt.Signature, &signedAtStr,
			&e.Receipt.CallbackStatus, &e.Receipt.CallbackAttempts, &e.Receipt.CallbackLastError,
			&e.WorkflowName, &e.Category, &e.Title, &e.RiskTier, &e.PolicyDelta,
		)
		if err != nil {
			return nil, err
		}
		e.Receipt.SignedAt, _ = time.Parse(time.RFC3339Nano, signedAtStr)
		entries = append(entries, e)
	}
	if entries == nil {
		entries = []domain.HistoryEntry{}
	}
	return entries, rows.Err()
}

func (s *Store) ListDueCallbacks(ctx context.Context, now time.Time, limit int) ([]domain.CallbackDelivery, error) {
	if limit <= 0 {
		limit = 20
	}
	rows, err := s.db.QueryContext(ctx, `
SELECT id, approval_id, receipt_id, action_id, target_url, payload_json,
       signature, status, attempts, last_http_status, last_error, next_attempt_at
FROM callback_deliveries
WHERE status IN ('PENDING', 'RETRYING') AND next_attempt_at <= ?
ORDER BY next_attempt_at ASC
LIMIT ?`, now.UTC().Format(time.RFC3339Nano), limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var list []domain.CallbackDelivery
	for rows.Next() {
		var d domain.CallbackDelivery
		var nextStr string
		err := rows.Scan(
			&d.ID, &d.ApprovalID, &d.ReceiptID, &d.ActionID, &d.TargetURL,
			&d.PayloadJSON, &d.Signature, &d.Status, &d.Attempts,
			&d.LastHTTPStatus, &d.LastError, &nextStr,
		)
		if err != nil {
			return nil, err
		}
		d.NextAttemptAt, _ = time.Parse(time.RFC3339Nano, nextStr)
		list = append(list, d)
	}
	return list, rows.Err()
}

func (s *Store) UpdateCallbackDelivery(ctx context.Context, d domain.CallbackDelivery) error {
	s.writeMu.Lock()
	defer s.writeMu.Unlock()

	var deliveredAt any
	if d.DeliveredAt != nil {
		deliveredAt = d.DeliveredAt.UTC().Format(time.RFC3339Nano)
	}
	_, err := s.db.ExecContext(ctx, `
UPDATE callback_deliveries
SET status = ?, attempts = ?, last_http_status = ?, last_error = ?,
    next_attempt_at = ?, delivered_at = ?
WHERE id = ?`,
		d.Status, d.Attempts, d.LastHTTPStatus, d.LastError,
		d.NextAttemptAt.UTC().Format(time.RFC3339Nano), deliveredAt, d.ID,
	)
	return err
}

func (s *Store) Stats(ctx context.Context) (pending int, criticalPending int, totalReceipts int, err error) {
	err = s.db.QueryRowContext(ctx, `
SELECT
  COALESCE(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END), 0),
  COALESCE(SUM(CASE WHEN status = 'PENDING' AND risk_tier = 'CRITICAL' THEN 1 ELSE 0 END), 0)
FROM approvals`).Scan(&pending, &criticalPending)
	if err != nil {
		return 0, 0, 0, err
	}
	err = s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM decision_receipts`).Scan(&totalReceipts)
	return
}

type scanner interface {
	Scan(dest ...any) error
}

func scanApproval(row scanner, now time.Time) (domain.ApprovalItem, error) {
	var item domain.ApprovalItem
	var slaStr, createdStr string
	var decidedStr sql.NullString
	err := row.Scan(
		&item.ID, &item.WorkflowName, &item.SourceSystem, &item.Category,
		&item.Title, &item.Requester, &item.RiskTier, &item.Status,
		&item.ProposedAction, &item.PolicyLimit, &item.PolicyDelta,
		&item.RequestedAmount, &item.PolicyCapAmount, &item.Currency,
		&item.AIRationale, &item.AIConfidence, &item.EnrichmentSource,
		&item.ProposedReply, &item.EditedReply, &item.CallbackURL,
		&slaStr, &createdStr, &decidedStr, &item.DecidedBy,
	)
	if err != nil {
		return domain.ApprovalItem{}, err
	}
	item.SLAExpiresAt, _ = time.Parse(time.RFC3339Nano, slaStr)
	item.CreatedAt, _ = time.Parse(time.RFC3339Nano, createdStr)
	if decidedStr.Valid && decidedStr.String != "" {
		t, err := time.Parse(time.RFC3339Nano, decidedStr.String)
		if err == nil {
			item.DecidedAt = &t
		}
	}
	rem := int64(item.SLAExpiresAt.Sub(now).Seconds())
	if rem <= 0 {
		item.SLARemainingSeconds = 0
		item.SLAExpired = item.Status == domain.StatusPending
	} else {
		item.SLARemainingSeconds = rem
	}
	return item, nil
}

func getApprovalTx(ctx context.Context, tx *sql.Tx, id string, now time.Time) (domain.ApprovalItem, error) {
	row := tx.QueryRowContext(ctx, `
SELECT id, workflow_name, source_system, category, title, requester,
       risk_tier, status, proposed_action, policy_limit, policy_delta,
       requested_amount, policy_cap_amount, currency, ai_rationale,
       ai_confidence, enrichment_source, proposed_reply, edited_reply,
       callback_url, sla_expires_at, created_at, decided_at, decided_by
FROM approvals WHERE id = ?`, id)
	return scanApproval(row, now)
}

func getReceiptByActionIDTx(ctx context.Context, tx *sql.Tx, actionID string) (domain.DecisionReceipt, error) {
	var r domain.DecisionReceipt
	var signedAtStr string
	err := tx.QueryRowContext(ctx, `
SELECT r.receipt_id, r.approval_id, r.action_id, r.action, r.status,
       r.auth_method, r.operator_id, r.edited_reply, r.reason, r.signature, r.signed_at,
       COALESCE(c.status, 'NOT_CONFIGURED'), COALESCE(c.attempts, 0), COALESCE(c.last_error, '')
FROM decision_receipts r
LEFT JOIN callback_deliveries c ON c.receipt_id = r.receipt_id
WHERE r.action_id = ?`, actionID).Scan(
		&r.ReceiptID, &r.ApprovalID, &r.ActionID, &r.Action, &r.Status,
		&r.AuthMethod, &r.OperatorID, &r.EditedReply, &r.Reason, &r.Signature, &signedAtStr,
		&r.CallbackStatus, &r.CallbackAttempts, &r.CallbackLastError,
	)
	if err != nil {
		return domain.DecisionReceipt{}, err
	}
	r.SignedAt, _ = time.Parse(time.RFC3339Nano, signedAtStr)
	return r, nil
}
