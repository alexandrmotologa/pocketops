package api

import (
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/domain"
	"github.com/alexandrmotologa/pocketops/server/internal/policy"
	"github.com/alexandrmotologa/pocketops/server/internal/security"
	"github.com/alexandrmotologa/pocketops/server/internal/store"
	"github.com/alexandrmotologa/pocketops/server/internal/webhook"
)

const maxBodyBytes = 1 << 20 // 1 MiB

type Server struct {
	cfg        config.Config
	store      *store.Store
	dispatcher *webhook.Dispatcher
	limiter    *security.RateLimiter
	hub        *sseHub
	sinkMu     sync.Mutex
	sinkLog    []SinkRecord
}

type SinkRecord struct {
	ReceivedAt string `json:"receivedAt"`
	Signature  string `json:"signature"`
	Verified   bool   `json:"verified"`
	ActionID   string `json:"actionId"`
	ReceiptID  string `json:"receiptId"`
	Payload    string `json:"payload"`
}

func NewServer(cfg config.Config, st *store.Store) *Server {
	hub := newSSEHub()
	s := &Server{
		cfg:     cfg,
		store:   st,
		limiter: security.NewRateLimiter(cfg.RateLimitRPM),
		hub:     hub,
	}
	s.dispatcher = webhook.NewDispatcher(st, cfg.HMACSecret, cfg.AllowLocalCallbacks, func(del domain.CallbackDelivery) {
		hub.Broadcast(domain.StreamEvent{
			Type:      "callback_updated",
			Receipt:   del,
			Timestamp: time.Now().UTC().Format(time.RFC3339),
		})
	})
	return s
}

func (s *Server) Dispatcher() *webhook.Dispatcher {
	return s.dispatcher
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/health", s.handleHealth)
	mux.HandleFunc("GET /api/approvals", s.withAuth(s.handleListApprovals))
	mux.HandleFunc("GET /api/approvals/{id}", s.withAuth(s.handleGetApproval))
	mux.HandleFunc("POST /api/approvals/{id}/decide", s.withAuth(s.withRateLimit(s.handleDecideApproval)))
	mux.HandleFunc("GET /api/history", s.withAuth(s.handleHistory))
	mux.HandleFunc("POST /api/events/inject", s.withAuth(s.withRateLimit(s.handleInjectEvent)))
	mux.HandleFunc("GET /api/events/stream", s.withAuth(s.handleStream))

	if s.cfg.EnableDemoSink {
		mux.HandleFunc("POST /api/callback-sink", s.handleCallbackSink)
		mux.HandleFunc("GET /api/callback-sink", s.withAuth(s.handleListCallbackSink))
	}

	return s.withCORS(mux)
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	pending, criticalPending, totalReceipts, err := s.store.Stats(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "database health check failed")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"status":              "ok",
		"service":             "pocketops-relay",
		"pendingCount":        pending,
		"criticalCount":       criticalPending,
		"totalReceipts":       totalReceipts,
		"authRequired":        s.cfg.APIToken != "",
		"allowLocalCallbacks": s.cfg.AllowLocalCallbacks,
		"demoSinkEnabled":     s.cfg.EnableDemoSink,
		"timestamp":           time.Now().UTC().Format(time.RFC3339),
	})
}

func (s *Server) handleListApprovals(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	items, err := s.store.ListApprovals(r.Context(), store.ApprovalFilter{
		Category: q.Get("category"),
		Status:   q.Get("status"),
		Risk:     q.Get("risk"),
		Query:    q.Get("q"),
	}, time.Now().UTC())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load approvals")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"items": items,
		"count": len(items),
	})
}

func (s *Server) handleGetApproval(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.PathValue("id"))
	item, err := s.store.GetApproval(r.Context(), id, time.Now().UTC())
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "approval not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to fetch approval")
		return
	}
	writeJSON(w, http.StatusOK, item)
}

func (s *Server) handleDecideApproval(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.PathValue("id"))
	var req domain.DecisionRequest
	if err := decodeJSONBody(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	res, err := s.store.DecideApproval(r.Context(), id, req, time.Now().UTC())
	switch {
	case errors.Is(err, store.ErrNotFound):
		writeError(w, http.StatusNotFound, "approval not found")
		return
	case errors.Is(err, store.ErrInvalidInput):
		writeError(w, http.StatusBadRequest, err.Error())
		return
	case errors.Is(err, store.ErrAuthRequired):
		writeError(w, http.StatusForbidden, err.Error())
		return
	case errors.Is(err, store.ErrConflict):
		writeJSON(w, http.StatusConflict, map[string]any{
			"error":    err.Error(),
			"approval": res.Approval,
		})
		return
	case err != nil:
		writeError(w, http.StatusInternalServerError, "failed to record decision")
		return
	}

	if res.Delivery != nil && !res.IdempotentReplay {
		s.dispatcher.Trigger()
	}
	if !res.IdempotentReplay {
		s.hub.Broadcast(domain.StreamEvent{
			Type:      "approval_decided",
			Approval:  res.Approval,
			Receipt:   res.Receipt,
			Timestamp: time.Now().UTC().Format(time.RFC3339),
		})
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"approval":         res.Approval,
		"receipt":          res.Receipt,
		"idempotentReplay": res.IdempotentReplay,
	})
}

func (s *Server) handleHistory(w http.ResponseWriter, r *http.Request) {
	entries, err := s.store.ListHistory(r.Context(), 100)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "failed to load audit history")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"entries": entries,
		"count":   len(entries),
	})
}

func (s *Server) handleInjectEvent(w http.ResponseWriter, r *http.Request) {
	var req domain.InjectEventRequest
	if err := decodeJSONBody(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	req = fillScenarioDefaults(req, s.demoCallbackURL())
	if strings.TrimSpace(req.Title) == "" || strings.TrimSpace(req.ProposedAction) == "" {
		writeError(w, http.StatusBadRequest, "title and proposedAction are required")
		return
	}

	if err := security.ValidateCallbackURL(req.CallbackURL, s.cfg.AllowLocalCallbacks); err != nil {
		writeError(w, http.StatusUnprocessableEntity, err.Error())
		return
	}

	eval := policy.Evaluate(r.Context(), s.cfg, req)
	now := time.Now().UTC()
	slaMins := req.SLAMinutes
	if slaMins <= 0 {
		if eval.RiskTier == domain.RiskCritical {
			slaMins = 20
		} else {
			slaMins = 60
		}
	}

	item := domain.ApprovalItem{
		ID:               "apr-" + strings.ToLower(string(req.Category)) + "-" + uuid.NewString()[:6],
		WorkflowName:     req.WorkflowName,
		SourceSystem:     req.SourceSystem,
		Category:         req.Category,
		Title:            req.Title,
		Requester:        req.Requester,
		RiskTier:         eval.RiskTier,
		Status:           domain.StatusPending,
		ProposedAction:   req.ProposedAction,
		PolicyLimit:      eval.PolicyLimit,
		PolicyDelta:      eval.PolicyDelta,
		RequestedAmount:  req.RequestedAmount,
		PolicyCapAmount:  req.PolicyCapAmount,
		Currency:         req.Currency,
		AIRationale:      eval.AIRationale,
		AIConfidence:     eval.AIConfidence,
		EnrichmentSource: eval.EnrichmentSource,
		ProposedReply:    eval.ProposedReply,
		CallbackURL:      req.CallbackURL,
		SLAExpiresAt:     now.Add(time.Duration(slaMins) * time.Minute),
		SLARemainingSeconds: int64(slaMins * 60),
		CreatedAt:        now,
	}

	if err := s.store.InsertApproval(r.Context(), item); err != nil {
		writeError(w, http.StatusInternalServerError, "failed to store approval event")
		return
	}

	s.hub.Broadcast(domain.StreamEvent{
		Type:      "approval_created",
		Approval:  item,
		Timestamp: now.Format(time.RFC3339),
	})

	writeJSON(w, http.StatusCreated, item)
}

func (s *Server) handleStream(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeError(w, http.StatusInternalServerError, "streaming unsupported")
		return
	}

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")

	ch, unsub := s.hub.Subscribe()
	defer unsub()

	initPayload, _ := json.Marshal(domain.StreamEvent{
		Type:      "connected",
		Timestamp: time.Now().UTC().Format(time.RFC3339),
	})
	_, _ = fmt.Fprintf(w, "event: connected\ndata: %s\n\n", initPayload)
	flusher.Flush()

	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()

	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-ch:
			data, _ := json.Marshal(ev)
			_, _ = fmt.Fprintf(w, "event: %s\ndata: %s\n\n", ev.Type, data)
			flusher.Flush()
		case <-heartbeat.C:
			_, _ = fmt.Fprintf(w, ": heartbeat %s\n\n", time.Now().UTC().Format(time.RFC3339))
			flusher.Flush()
		}
	}
}

func (s *Server) handleCallbackSink(w http.ResponseWriter, r *http.Request) {
	raw, err := io.ReadAll(io.LimitReader(r.Body, maxBodyBytes))
	if err != nil {
		writeError(w, http.StatusBadRequest, "failed to read callback payload")
		return
	}
	sig := r.Header.Get("X-PocketOps-Signature")
	verified := security.VerifySignature(s.cfg.HMACSecret, sig, raw, 5*time.Minute, time.Now().UTC())

	rec := SinkRecord{
		ReceivedAt: time.Now().UTC().Format(time.RFC3339),
		Signature:  sig,
		Verified:   verified,
		ActionID:   r.Header.Get("X-PocketOps-Action-Id"),
		ReceiptID:  r.Header.Get("X-PocketOps-Receipt-Id"),
		Payload:    string(raw),
	}

	s.sinkMu.Lock()
	s.sinkLog = append([]SinkRecord{rec}, s.sinkLog...)
	if len(s.sinkLog) > 50 {
		s.sinkLog = s.sinkLog[:50]
	}
	s.sinkMu.Unlock()

	if !verified {
		writeError(w, http.StatusUnauthorized, "invalid HMAC signature")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"verified": true, "receiptId": rec.ReceiptID})
}

func (s *Server) handleListCallbackSink(w http.ResponseWriter, r *http.Request) {
	s.sinkMu.Lock()
	defer s.sinkMu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{"deliveries": s.sinkLog})
}

func (s *Server) demoCallbackURL() string {
	if !s.cfg.EnableDemoSink || !s.cfg.AllowLocalCallbacks {
		return ""
	}
	return "http://" + s.cfg.ListenAddr + "/api/callback-sink"
}

func (s *Server) withAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.cfg.APIToken != "" {
			auth := strings.TrimSpace(r.Header.Get("Authorization"))
			token := strings.TrimPrefix(auth, "Bearer ")
			if auth == token || !security.ConstantTimeTokenMatch(token, s.cfg.APIToken) {
				writeError(w, http.StatusUnauthorized, "missing or invalid bearer token")
				return
			}
		}
		next(w, r)
	}
}

func (s *Server) withRateLimit(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ip, _, err := net.SplitHostPort(r.RemoteAddr)
		if err != nil {
			ip = r.RemoteAddr
		}
		if !s.limiter.Allow(ip, time.Now().UTC()) {
			writeError(w, http.StatusTooManyRequests, "rate limit exceeded")
			return
		}
		next(w, r)
	}
}

func (s *Server) withCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func decodeJSONBody(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, maxBodyBytes)
	dec := json.NewDecoder(r.Body)
	dec.DisallowUnknownFields()
	if err := dec.Decode(dst); err != nil {
		return fmt.Errorf("invalid JSON body: %w", err)
	}
	if err := dec.Decode(&struct{}{}); err != io.EOF {
		return errors.New("request body must contain a single JSON object")
	}
	return nil
}

func writeJSON(w http.ResponseWriter, status int, data any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(data)
}

func writeError(w http.ResponseWriter, status int, message string) {
	writeJSON(w, status, map[string]string{"error": message})
}

type sseHub struct {
	mu   sync.Mutex
	subs map[chan domain.StreamEvent]struct{}
}

func newSSEHub() *sseHub {
	return &sseHub{subs: make(map[chan domain.StreamEvent]struct{})}
}

func (h *sseHub) Subscribe() (chan domain.StreamEvent, func()) {
	ch := make(chan domain.StreamEvent, 16)
	h.mu.Lock()
	h.subs[ch] = struct{}{}
	h.mu.Unlock()
	return ch, func() {
		h.mu.Lock()
		delete(h.subs, ch)
		close(ch)
		h.mu.Unlock()
	}
}

func (h *sseHub) Broadcast(ev domain.StreamEvent) {
	h.mu.Lock()
	defer h.mu.Unlock()
	for ch := range h.subs {
		select {
		case ch <- ev:
		default:
		}
	}
}

func fillScenarioDefaults(req domain.InjectEventRequest, defaultCallback string) domain.InjectEventRequest {
	if req.Title == "" && req.Scenario != "" {
		samples := []domain.InjectEventRequest{
			{
				WorkflowName:    "n8n: Wire Transfer Anomaly Gate",
				SourceSystem:    "Mercury + n8n",
				Category:        domain.CategoryFinance,
				Title:           "$680.00 Expedited Supplier Wire vs $150.00 Cap",
				Requester:       "Kestrel Components Ltd.",
				ProposedAction:  "Release expedited supplier wire transfer of $680.00",
				RequestedAmount: 680.00,
				PolicyCapAmount: 150.00,
				Currency:        "USD",
				AIConfidence:    0.88,
				ProposedReply:   "Wire transfer #WR-7721 for $680.00 approved. Remittance advice sent to Kestrel billing.",
				SLAMinutes:      15,
			},
			{
				WorkflowName:    "GitHub Production Hotfix Deploy",
				SourceSystem:    "GitHub Actions",
				Category:        domain.CategoryOps,
				Title:           "Production Checkout Hotfix v3.4.9",
				Requester:       "ci-release-bot",
				ProposedAction:  "Deploy hotfix build v3.4.9 to production EU/US clusters",
				AIConfidence:    0.92,
				ProposedReply:   "Approved production hotfix v3.4.9 rollout. Auto-rollback armed at 1% 5xx threshold.",
				SLAMinutes:      12,
				ForceCritical:   true,
			},
			{
				WorkflowName:    "Zendesk SLA Tier Exception",
				SourceSystem:    "Zendesk AI Triage",
				Category:        domain.CategorySupport,
				Title:           "10% Invoice Credit for Delayed Export",
				Requester:       "Boreal Analytics",
				ProposedAction:  "Issue 10% service credit on October statement",
				RequestedAmount: 10.0,
				PolicyCapAmount: 15.0,
				Currency:        "PCT",
				AIConfidence:    0.95,
				ProposedReply:   "Hi Jordan, we added a 10% service credit to your October statement following the delayed CSV export.",
				SLAMinutes:      45,
			},
			{
				WorkflowName:    "Rippling Contractor Stipend Gate",
				SourceSystem:    "Rippling HRIS",
				Category:        domain.CategoryHR,
				Title:           "$740.00 Home Office Equipment Exception",
				Requester:       "D. Kowalski (Security)",
				ProposedAction:  "Approve $740.00 hardware reimbursement above $500 standard cap",
				RequestedAmount: 740.0,
				PolicyCapAmount: 500.0,
				Currency:        "USD",
				AIConfidence:    0.85,
				ProposedReply:   "Approved $740.00 hardware stipend exception for YubiKey + monitor arm setup.",
				SLAMinutes:      30,
			},
		}

		idx := 0
		switch strings.ToLower(req.Scenario) {
		case "finance":
			idx = 0
		case "ops":
			idx = 1
		case "support":
			idx = 2
		case "hr":
			idx = 3
		default:
			n, err := rand.Int(rand.Reader, big.NewInt(int64(len(samples))))
			if err == nil {
				idx = int(n.Int64())
			}
		}
		picked := samples[idx]
		if req.CallbackURL != "" {
			picked.CallbackURL = req.CallbackURL
		}
		req = picked
	}

	if req.WorkflowName == "" {
		req.WorkflowName = "n8n: Custom Approval Hook"
	}
	if req.SourceSystem == "" {
		req.SourceSystem = "n8n Webhook"
	}
	if req.Category == "" {
		req.Category = domain.CategoryOps
	}
	if req.Requester == "" {
		req.Requester = "Automation Runner"
	}
	if req.Currency == "" {
		req.Currency = "USD"
	}
	if req.CallbackURL == "" {
		req.CallbackURL = defaultCallback
	}
	return req
}
