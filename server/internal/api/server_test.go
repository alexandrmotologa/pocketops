package api

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/domain"
	"github.com/alexandrmotologa/pocketops/server/internal/security"
	"github.com/alexandrmotologa/pocketops/server/internal/store"
)

func TestAPI_EndToEndFlowAndSignedCallback(t *testing.T) {
	secret := "0123456789abcdef0123456789abcdef"
	var receivedSig string
	var receivedBody []byte

	callbackSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		receivedSig = r.Header.Get("X-PocketOps-Signature")
		buf := new(bytes.Buffer)
		_, _ = buf.ReadFrom(r.Body)
		receivedBody = buf.Bytes()
		w.WriteHeader(http.StatusOK)
	}))
	defer callbackSrv.Close()

	st, err := store.Open(":memory:", secret)
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	cfg := config.Config{
		HMACSecret:          secret,
		AllowLocalCallbacks: true,
		EnableDemoSink:      true,
		RateLimitRPM:        100,
	}
	srv := NewServer(cfg, st)
	handler := srv.Handler()

	// 1. Inject a new approval pointing to our local callback receiver
	injectBody, _ := json.Marshal(domain.InjectEventRequest{
		WorkflowName:    "n8n: Stripe Refund",
		Category:        domain.CategoryFinance,
		Title:           "$350 Refund Request",
		Requester:       "Vertex Corp",
		ProposedAction:  "Refund $350",
		RequestedAmount: 350,
		PolicyCapAmount: 50,
		Currency:        "USD",
		CallbackURL:     callbackSrv.URL,
	})
	req := httptest.NewRequest(http.MethodPost, "/api/events/inject", bytes.NewReader(injectBody))
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusCreated {
		t.Fatalf("inject status=%d body=%s", rec.Code, rec.Body.String())
	}

	var created domain.ApprovalItem
	if err := json.Unmarshal(rec.Body.Bytes(), &created); err != nil {
		t.Fatalf("unmarshal created: %v", err)
	}
	if created.RiskTier != domain.RiskCritical {
		t.Fatalf("expected CRITICAL risk tier, got %s", created.RiskTier)
	}

	// 2. Decide with PIN authorization
	decideBody, _ := json.Marshal(domain.DecisionRequest{
		ActionID:    "act-e2e-1",
		Action:      domain.ActionEditAndApprove,
		AuthMethod:  domain.AuthPIN,
		OperatorID:  "manager-1",
		EditedReply: "Confirmed $350 refund after controller check.",
	})
	dReq := httptest.NewRequest(http.MethodPost, "/api/approvals/"+created.ID+"/decide", bytes.NewReader(decideBody))
	dRec := httptest.NewRecorder()
	handler.ServeHTTP(dRec, dReq)
	if dRec.Code != http.StatusOK {
		t.Fatalf("decide status=%d body=%s", dRec.Code, dRec.Body.String())
	}

	// 3. Process due outbound callback synchronously and verify HMAC signature
	srv.Dispatcher().ProcessDue(context.Background())
	if receivedSig == "" || len(receivedBody) == 0 {
		t.Fatalf("expected outbound callback delivery, got sig=%q len=%d", receivedSig, len(receivedBody))
	}
	if !security.VerifySignature(secret, receivedSig, receivedBody, time.Minute, time.Now().UTC()) {
		t.Fatalf("callback HMAC signature failed verification: %s", receivedSig)
	}

	// 4. Verify history reflects DELIVERED callback status
	hReq := httptest.NewRequest(http.MethodGet, "/api/history", nil)
	hRec := httptest.NewRecorder()
	handler.ServeHTTP(hRec, hReq)
	if hRec.Code != http.StatusOK {
		t.Fatalf("history status=%d", hRec.Code)
	}
	var histResp struct {
		Entries []domain.HistoryEntry `json:"entries"`
	}
	if err := json.Unmarshal(hRec.Body.Bytes(), &histResp); err != nil || len(histResp.Entries) != 1 {
		t.Fatalf("unexpected history response: %s", hRec.Body.String())
	}
	if histResp.Entries[0].Receipt.CallbackStatus != "DELIVERED" {
		t.Fatalf("expected DELIVERED callback status, got %s", histResp.Entries[0].Receipt.CallbackStatus)
	}
}

func TestAPI_RejectsSSRFCallbackOnInject(t *testing.T) {
	st, err := store.Open(":memory:", "secret")
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	srv := NewServer(config.Config{HMACSecret: "secret", AllowLocalCallbacks: false, RateLimitRPM: 100}, st)
	body, _ := json.Marshal(domain.InjectEventRequest{
		Title:          "SSRF Probe",
		ProposedAction: "Call metadata",
		CallbackURL:    "http://169.254.169.254/latest/meta-data",
	})
	req := httptest.NewRequest(http.MethodPost, "/api/events/inject", bytes.NewReader(body))
	rec := httptest.NewRecorder()
	srv.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusUnprocessableEntity {
		t.Fatalf("expected 422 for metadata SSRF URL, got %d (%s)", rec.Code, rec.Body.String())
	}
}
