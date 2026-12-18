package domain

import "time"

type RiskTier string

const (
	RiskStandard RiskTier = "STANDARD"
	RiskCritical RiskTier = "CRITICAL"
)

type ApprovalStatus string

const (
	StatusPending           ApprovalStatus = "PENDING"
	StatusApproved          ApprovalStatus = "APPROVED"
	StatusEditedAndApproved ApprovalStatus = "EDITED_AND_APPROVED"
	StatusRejected          ApprovalStatus = "REJECTED"
)

type DecisionAction string

const (
	ActionApprove        DecisionAction = "APPROVE"
	ActionEditAndApprove DecisionAction = "EDIT_AND_APPROVE"
	ActionReject         DecisionAction = "REJECT"
)

type AuthMethod string

const (
	AuthNone      AuthMethod = "NONE"
	AuthOneTap    AuthMethod = "ONE_TAP"
	AuthBiometric AuthMethod = "BIOMETRIC"
	AuthPIN       AuthMethod = "PIN"
)

type Category string

const (
	CategoryFinance Category = "Finance"
	CategorySupport Category = "Support"
	CategoryHR      Category = "HR"
	CategoryOps     Category = "Ops"
)

// ApprovalItem represents a paused AI or n8n workflow action waiting for mobile review.
type ApprovalItem struct {
	ID                  string         `json:"id"`
	WorkflowName        string         `json:"workflowName"`
	SourceSystem        string         `json:"sourceSystem"`
	Category            Category       `json:"category"`
	Title               string         `json:"title"`
	Requester           string         `json:"requester"`
	RiskTier            RiskTier       `json:"riskTier"`
	Status              ApprovalStatus `json:"status"`
	ProposedAction      string         `json:"proposedAction"`
	PolicyLimit         string         `json:"policyLimit"`
	PolicyDelta         string         `json:"policyDelta"`
	RequestedAmount     float64        `json:"requestedAmount"`
	PolicyCapAmount     float64        `json:"policyCapAmount"`
	Currency            string         `json:"currency"`
	AIRationale         string         `json:"aiRationale"`
	AIConfidence        float64        `json:"aiConfidence"`
	EnrichmentSource    string         `json:"enrichmentSource"`
	ProposedReply       string         `json:"proposedReply"`
	EditedReply         string         `json:"editedReply,omitempty"`
	CallbackURL         string         `json:"callbackUrl,omitempty"`
	SLAExpiresAt        time.Time      `json:"slaExpiresAt"`
	SLARemainingSeconds int64          `json:"slaRemainingSeconds"`
	SLAExpired          bool           `json:"slaExpired"`
	CreatedAt           time.Time      `json:"createdAt"`
	DecidedAt           *time.Time     `json:"decidedAt,omitempty"`
	DecidedBy           string         `json:"decidedBy,omitempty"`
}

// DecisionRequest is submitted by the Android app when confirming or rejecting an approval.
type DecisionRequest struct {
	ActionID    string         `json:"actionId"`
	Action      DecisionAction `json:"action"`
	AuthMethod  AuthMethod     `json:"authMethod"`
	OperatorID  string         `json:"operatorId"`
	EditedReply string         `json:"editedReply,omitempty"`
	Reason      string         `json:"reason,omitempty"`
	ClientTime  *time.Time     `json:"clientTime,omitempty"`
}

// DecisionReceipt records an idempotent mobile authorization decision.
type DecisionReceipt struct {
	ReceiptID         string         `json:"receiptId"`
	ApprovalID        string         `json:"approvalId"`
	ActionID          string         `json:"actionId"`
	Action            DecisionAction `json:"action"`
	Status            ApprovalStatus `json:"status"`
	AuthMethod        AuthMethod     `json:"authMethod"`
	OperatorID        string         `json:"operatorId"`
	EditedReply       string         `json:"editedReply,omitempty"`
	Reason            string         `json:"reason,omitempty"`
	Signature         string         `json:"signature"`
	SignedAt          time.Time      `json:"signedAt"`
	IdempotentReplay  bool           `json:"idempotentReplay,omitempty"`
	CallbackStatus    string         `json:"callbackStatus"`
	CallbackAttempts  int            `json:"callbackAttempts"`
	CallbackLastError string         `json:"callbackLastError,omitempty"`
}

// HistoryEntry joins a decision receipt with its approval context for mobile audit history.
type HistoryEntry struct {
	Receipt      DecisionReceipt `json:"receipt"`
	WorkflowName string          `json:"workflowName"`
	Category     Category        `json:"category"`
	Title        string          `json:"title"`
	RiskTier     RiskTier        `json:"riskTier"`
	PolicyDelta  string          `json:"policyDelta"`
}

// InjectEventRequest simulates or ingests a paused workflow event into the relay.
type InjectEventRequest struct {
	Scenario        string   `json:"scenario,omitempty"`
	WorkflowName    string   `json:"workflowName,omitempty"`
	SourceSystem    string   `json:"sourceSystem,omitempty"`
	Category        Category `json:"category,omitempty"`
	Title           string   `json:"title,omitempty"`
	Requester       string   `json:"requester,omitempty"`
	ProposedAction  string   `json:"proposedAction,omitempty"`
	PolicyLimit     string   `json:"policyLimit,omitempty"`
	RequestedAmount float64  `json:"requestedAmount,omitempty"`
	PolicyCapAmount float64  `json:"policyCapAmount,omitempty"`
	Currency        string   `json:"currency,omitempty"`
	AIRationale     string   `json:"aiRationale,omitempty"`
	AIConfidence    float64  `json:"aiConfidence,omitempty"`
	ProposedReply   string   `json:"proposedReply,omitempty"`
	CallbackURL     string   `json:"callbackUrl,omitempty"`
	SLAMinutes      int      `json:"slaMinutes,omitempty"`
	ForceCritical   bool     `json:"forceCritical,omitempty"`
}

// CallbackDelivery tracks outbound HMAC-signed webhook dispatches.
type CallbackDelivery struct {
	ID             string     `json:"id"`
	ApprovalID     string     `json:"approvalId"`
	ReceiptID      string     `json:"receiptId"`
	ActionID       string     `json:"actionId"`
	TargetURL      string     `json:"targetUrl"`
	PayloadJSON    string     `json:"payloadJson"`
	Signature      string     `json:"signature"`
	Status         string     `json:"status"`
	Attempts       int        `json:"attempts"`
	LastHTTPStatus int        `json:"lastHttpStatus"`
	LastError      string     `json:"lastError,omitempty"`
	NextAttemptAt  time.Time  `json:"nextAttemptAt"`
	DeliveredAt    *time.Time `json:"deliveredAt,omitempty"`
}

// StreamEvent is broadcast over Server-Sent Events to connected mobile clients.
type StreamEvent struct {
	Type      string `json:"type"`
	Approval  any    `json:"approval,omitempty"`
	Receipt   any    `json:"receipt,omitempty"`
	Timestamp string `json:"timestamp"`
}
