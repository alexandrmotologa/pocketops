package policy

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"net/http"
	"strings"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/domain"
)

// EvaluationResult holds deterministic risk classification and rationale output.
type EvaluationResult struct {
	RiskTier         domain.RiskTier
	PolicyLimit      string
	PolicyDelta      string
	AIRationale      string
	AIConfidence     float64
	ProposedReply    string
	EnrichmentSource string
}

type llmEnrichmentResponse struct {
	Rationale      string  `json:"rationale"`
	Confidence     float64 `json:"confidence"`
	SuggestedReply string  `json:"suggestedReply"`
}

// Evaluate applies deterministic policy boundaries and optional schema-validated LLM enrichment.
func Evaluate(ctx context.Context, cfg config.Config, req domain.InjectEventRequest) EvaluationResult {
	currency := strings.TrimSpace(req.Currency)
	if currency == "" {
		currency = "USD"
	}

	risk := domain.RiskStandard
	policyLimit := strings.TrimSpace(req.PolicyLimit)
	delta := "Within standard tolerance"

	if req.ForceCritical {
		risk = domain.RiskCritical
	}

	switch req.Category {
	case domain.CategoryFinance:
		if req.PolicyCapAmount > 0 && req.RequestedAmount > req.PolicyCapAmount {
			over := req.RequestedAmount - req.PolicyCapAmount
			ratio := req.RequestedAmount / req.PolicyCapAmount
			delta = fmt.Sprintf("%s %.2f requested vs %.2f cap (+%.2f / %.1fx)", currency, req.RequestedAmount, req.PolicyCapAmount, over, ratio)
			if req.RequestedAmount >= 250 || ratio >= 2.0 {
				risk = domain.RiskCritical
			}
			if policyLimit == "" {
				policyLimit = fmt.Sprintf("%s %.2f auto-refund cap", currency, req.PolicyCapAmount)
			}
		} else if req.RequestedAmount >= 250 {
			risk = domain.RiskCritical
			delta = fmt.Sprintf("%s %.2f exceeds high-value threshold (250.00)", currency, req.RequestedAmount)
		} else if req.PolicyCapAmount > 0 && req.RequestedAmount > 0 {
			pct := (req.RequestedAmount / req.PolicyCapAmount) * 100
			delta = fmt.Sprintf("Within %s %.2f cap (%.0f%% utilization)", currency, req.PolicyCapAmount, pct)
		}
	case domain.CategoryHR:
		if req.PolicyCapAmount > 0 && req.RequestedAmount > req.PolicyCapAmount {
			over := req.RequestedAmount - req.PolicyCapAmount
			delta = fmt.Sprintf("%s %.2f exception vs %.2f manager cap (+%.2f)", currency, req.RequestedAmount, req.PolicyCapAmount, over)
			risk = domain.RiskCritical
		} else if strings.Contains(strings.ToLower(req.Title+req.ProposedAction), "payroll") ||
			strings.Contains(strings.ToLower(req.Title+req.ProposedAction), "salary") {
			risk = domain.RiskCritical
			delta = "Payroll override requires dual-factor manager sign-off"
		} else if req.PolicyCapAmount > 0 && req.RequestedAmount > 0 {
			pct := (req.RequestedAmount / req.PolicyCapAmount) * 100
			delta = fmt.Sprintf("Within %s %.2f cap (%.0f%% utilization)", currency, req.PolicyCapAmount, pct)
		}
	case domain.CategoryOps:
		lower := strings.ToLower(req.Title + " " + req.ProposedAction)
		if strings.Contains(lower, "prod") || strings.Contains(lower, "failover") || strings.Contains(lower, "iam") || strings.Contains(lower, "deploy") {
			risk = domain.RiskCritical
			delta = "Production infrastructure change outside standard maintenance window"
		}
	case domain.CategorySupport:
		isPct := strings.EqualFold(currency, "PCT")
		if req.PolicyCapAmount > 0 && req.RequestedAmount > req.PolicyCapAmount {
			over := req.RequestedAmount - req.PolicyCapAmount
			if isPct {
				delta = fmt.Sprintf("%.1f%% credit vs %.1f%% cap (+%.1f%%)", req.RequestedAmount, req.PolicyCapAmount, over)
				if over >= 5.0 || req.RequestedAmount >= 20 {
					risk = domain.RiskCritical
				}
			} else {
				ratio := req.RequestedAmount / req.PolicyCapAmount
				delta = fmt.Sprintf("%s %.2f requested vs %.2f cap (+%.2f / %.1fx)", currency, req.RequestedAmount, req.PolicyCapAmount, over, ratio)
				if req.RequestedAmount >= 250 || ratio >= 2.0 {
					risk = domain.RiskCritical
				}
			}
		} else if req.PolicyCapAmount > 0 && req.RequestedAmount > 0 {
			if isPct {
				delta = fmt.Sprintf("Within %.1f%% retention cap (%.1f%% requested)", req.PolicyCapAmount, req.RequestedAmount)
			} else {
				pct := (req.RequestedAmount / req.PolicyCapAmount) * 100
				delta = fmt.Sprintf("Within %s %.2f cap (%.0f%% utilization)", currency, req.PolicyCapAmount, pct)
			}
		}
	}

	if policyLimit == "" {
		if req.PolicyCapAmount > 0 {
			if strings.EqualFold(currency, "PCT") {
				policyLimit = fmt.Sprintf("%.1f%% credit allowance", req.PolicyCapAmount)
			} else {
				policyLimit = fmt.Sprintf("%s %.2f policy ceiling", currency, req.PolicyCapAmount)
			}
		} else {
			policyLimit = "Standard departmental approval threshold"
		}
	}

	confidence := req.AIConfidence
	if confidence <= 0 || confidence > 1.0 {
		confidence = 0.87
	}
	confidence = math.Round(confidence*100) / 100

	rationale := strings.TrimSpace(req.AIRationale)
	if rationale == "" {
		rationale = buildDeterministicRationale(req, risk, delta)
	}

	reply := strings.TrimSpace(req.ProposedReply)
	if reply == "" {
		reply = buildDeterministicReply(req)
	}

	source := "deterministic"
	if cfg.LLMAPIKey != "" && cfg.LLMBaseURL != "" {
		if llmOut, err := enrichWithLLM(ctx, cfg, req, delta); err == nil {
			rationale = llmOut.Rationale
			confidence = math.Round(llmOut.Confidence*100) / 100
			if strings.TrimSpace(llmOut.SuggestedReply) != "" {
				reply = llmOut.SuggestedReply
			}
			source = "llm_validated"
		}
	}

	return EvaluationResult{
		RiskTier:         risk,
		PolicyLimit:      policyLimit,
		PolicyDelta:      delta,
		AIRationale:      rationale,
		AIConfidence:     confidence,
		ProposedReply:    reply,
		EnrichmentSource: source,
	}
}

func buildDeterministicRationale(req domain.InjectEventRequest, risk domain.RiskTier, delta string) string {
	return fmt.Sprintf(
		"Workflow %s flagged %s for %s review (%s). Policy check: %s.",
		req.WorkflowName,
		req.ProposedAction,
		strings.ToLower(string(risk)),
		req.Category,
		delta,
	)
}

func buildDeterministicReply(req domain.InjectEventRequest) string {
	switch req.Category {
	case domain.CategoryFinance:
		return fmt.Sprintf("Approved request from %s regarding %s. Finance ledger reference will update automatically.", req.Requester, req.Title)
	case domain.CategoryHR:
		return fmt.Sprintf("Reviewed exception for %s (%s). Payroll team may proceed with the scheduled cycle.", req.Requester, req.Title)
	case domain.CategoryOps:
		return fmt.Sprintf("Authorized change window for %s. Monitor error budgets for 15 minutes post-execution.", req.Title)
	default:
		return fmt.Sprintf("Thank you for your patience, %s. We have approved the resolution for %s.", req.Requester, req.Title)
	}
}

func enrichWithLLM(ctx context.Context, cfg config.Config, req domain.InjectEventRequest, delta string) (llmEnrichmentResponse, error) {
	cctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()

	endpoint := strings.TrimRight(cfg.LLMBaseURL, "/") + "/chat/completions"
	prompt := fmt.Sprintf(
		"Return strict JSON with keys rationale (string, <=280 chars), confidence (number 0..1), suggestedReply (string, <=400 chars) for workflow=%q category=%q action=%q delta=%q.",
		req.WorkflowName, req.Category, req.ProposedAction, delta,
	)

	payload := map[string]any{
		"model": cfg.LLMModel,
		"messages": []map[string]string{
			{"role": "system", "content": "Output valid JSON only."},
			{"role": "user", "content": prompt},
		},
		"response_format": map[string]string{"type": "json_object"},
		"temperature":     0.1,
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return llmEnrichmentResponse{}, err
	}

	httpReq, err := http.NewRequestWithContext(cctx, http.MethodPost, endpoint, bytes.NewReader(raw))
	if err != nil {
		return llmEnrichmentResponse{}, err
	}
	httpReq.Header.Set("Authorization", "Bearer "+cfg.LLMAPIKey)
	httpReq.Header.Set("Content-Type", "application/json")

	client := &http.Client{Timeout: 4 * time.Second}
	resp, err := client.Do(httpReq)
	if err != nil {
		return llmEnrichmentResponse{}, err
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return llmEnrichmentResponse{}, fmt.Errorf("llm status %d", resp.StatusCode)
	}

	var envelope struct {
		Choices []struct {
			Message struct {
				Content string `json:"content"`
			} `json:"message"`
		} `json:"choices"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&envelope); err != nil || len(envelope.Choices) == 0 {
		return llmEnrichmentResponse{}, errors.New("invalid llm envelope")
	}

	var out llmEnrichmentResponse
	if err := json.Unmarshal([]byte(envelope.Choices[0].Message.Content), &out); err != nil {
		return llmEnrichmentResponse{}, err
	}
	out.Rationale = strings.TrimSpace(out.Rationale)
	out.SuggestedReply = strings.TrimSpace(out.SuggestedReply)
	if out.Rationale == "" || len(out.Rationale) > 280 || len(out.SuggestedReply) > 400 || out.Confidence <= 0 || out.Confidence > 1.0 {
		return llmEnrichmentResponse{}, errors.New("llm schema validation failed")
	}
	return out, nil
}
