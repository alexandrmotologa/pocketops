package webhook

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"log"
	"net/http"
	"strings"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/domain"
	"github.com/alexandrmotologa/pocketops/server/internal/security"
	"github.com/alexandrmotologa/pocketops/server/internal/store"
)

var backoffDurations = []time.Duration{
	1 * time.Second,
	4 * time.Second,
	16 * time.Second,
}

// Dispatcher delivers queued outbound decision callbacks with HMAC-SHA256 signatures and anti-SSRF filtering.
type Dispatcher struct {
	store      *store.Store
	httpClient *http.Client
	allowLocal bool
	hmacSecret string
	notifyCh   chan struct{}
	onUpdate   func(domain.CallbackDelivery)
}

func NewDispatcher(st *store.Store, hmacSecret string, allowLocal bool, onUpdate func(domain.CallbackDelivery)) *Dispatcher {
	return &Dispatcher{
		store:      st,
		httpClient: security.NewSafeHTTPClient(allowLocal, 6*time.Second),
		allowLocal: allowLocal,
		hmacSecret: hmacSecret,
		notifyCh:   make(chan struct{}, 16),
		onUpdate:   onUpdate,
	}
}

func (d *Dispatcher) Trigger() {
	select {
	case d.notifyCh <- struct{}{}:
	default:
	}
}

func (d *Dispatcher) Run(ctx context.Context) {
	ticker := time.NewTicker(1500 * time.Millisecond)
	defer ticker.Stop()

	d.ProcessDue(ctx)
	for {
		select {
		case <-ctx.Done():
			return
		case <-d.notifyCh:
			d.ProcessDue(ctx)
		case <-ticker.C:
			d.ProcessDue(ctx)
		}
	}
}

func (d *Dispatcher) ProcessDue(ctx context.Context) {
	now := time.Now().UTC()
	due, err := d.store.ListDueCallbacks(ctx, now, 20)
	if err != nil {
		log.Printf("callback query error: %v", err)
		return
	}
	for _, item := range due {
		d.deliverOne(ctx, item)
	}
}

func (d *Dispatcher) deliverOne(ctx context.Context, item domain.CallbackDelivery) {
	now := time.Now().UTC()
	item.Attempts++

	if err := security.ValidateCallbackURL(item.TargetURL, d.allowLocal); err != nil {
		item.Status = "BLOCKED_SSRF"
		item.LastError = err.Error()
		_ = d.store.UpdateCallbackDelivery(ctx, item)
		if d.onUpdate != nil {
			d.onUpdate(item)
		}
		return
	}

	ts := now.Unix()
	sig := security.SignPayload(d.hmacSecret, ts, []byte(item.PayloadJSON))

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, item.TargetURL, bytes.NewBufferString(item.PayloadJSON))
	if err != nil {
		d.recordFailure(ctx, item, 0, err.Error(), now)
		return
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "PocketOps-Relay/1.0")
	req.Header.Set("X-PocketOps-Signature", sig)
	req.Header.Set("X-PocketOps-Timestamp", fmt.Sprintf("%d", ts))
	req.Header.Set("X-PocketOps-Action-Id", item.ActionID)
	req.Header.Set("X-PocketOps-Receipt-Id", item.ReceiptID)

	resp, err := d.httpClient.Do(req)
	if err != nil {
		d.recordFailure(ctx, item, 0, err.Error(), now)
		return
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))

	item.LastHTTPStatus = resp.StatusCode
	if resp.StatusCode >= 200 && resp.StatusCode < 300 {
		item.Status = "DELIVERED"
		item.LastError = ""
		item.Signature = sig
		deliveredAt := time.Now().UTC()
		item.DeliveredAt = &deliveredAt
		_ = d.store.UpdateCallbackDelivery(ctx, item)
		if d.onUpdate != nil {
			d.onUpdate(item)
		}
		return
	}

	d.recordFailure(ctx, item, resp.StatusCode, fmt.Sprintf("upstream returned HTTP %d", resp.StatusCode), now)
}

func (d *Dispatcher) recordFailure(ctx context.Context, item domain.CallbackDelivery, statusCode int, errMsg string, now time.Time) {
	item.LastHTTPStatus = statusCode
	item.LastError = strings.TrimSpace(errMsg)
	if item.Attempts >= len(backoffDurations)+1 {
		item.Status = "FAILED"
	} else {
		item.Status = "RETRYING"
		item.NextAttemptAt = now.Add(backoffDurations[item.Attempts-1])
	}
	_ = d.store.UpdateCallbackDelivery(ctx, item)
	if d.onUpdate != nil {
		d.onUpdate(item)
	}
}
