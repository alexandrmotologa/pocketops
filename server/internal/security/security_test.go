package security

import (
	"testing"
	"time"
)

func TestValidateCallbackURL_AntiSSRF(t *testing.T) {
	tests := []struct {
		name       string
		url        string
		allowLocal bool
		wantErr    bool
	}{
		{"empty allowed", "", false, false},
		{"https public IP", "https://8.8.8.8/hook", false, false},
		{"metadata IP always blocked", "http://169.254.169.254/latest/meta-data", false, true},
		{"metadata IP blocked even with allowLocal", "http://169.254.169.254/latest/meta-data", true, true},
		{"private RFC1918 blocked", "http://10.0.0.5:8080/hook", false, true},
		{"private 192.168 blocked", "http://192.168.1.10/hook", true, true},
		{"loopback blocked by default", "http://127.0.0.1:8088/api/callback-sink", false, true},
		{"loopback allowed when opted in", "http://127.0.0.1:8088/api/callback-sink", true, false},
		{"ftp scheme rejected", "ftp://8.8.8.8/file", false, true},
		{"embedded credentials rejected", "https://user:pass@8.8.8.8/hook", false, true},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			err := ValidateCallbackURL(tc.url, tc.allowLocal)
			if (err != nil) != tc.wantErr {
				t.Fatalf("ValidateCallbackURL(%q, %v) err=%v, wantErr=%v", tc.url, tc.allowLocal, err, tc.wantErr)
			}
		})
	}
}

func TestSignAndVerifyPayload(t *testing.T) {
	secret := "0123456789abcdef0123456789abcdef"
	body := []byte(`{"approvalId":"apr-1","status":"APPROVED"}`)
	now := time.Unix(1750000000, 0).UTC()

	sig := SignPayload(secret, now.Unix(), body)
	if !VerifySignature(secret, sig, body, 5*time.Minute, now.Add(30*time.Second)) {
		t.Fatal("expected valid signature within skew window")
	}
	if VerifySignature(secret, sig, []byte(`{"tampered":true}`), 5*time.Minute, now) {
		t.Fatal("expected tampered body to fail verification")
	}
	if VerifySignature(secret, sig, body, 5*time.Minute, now.Add(10*time.Minute)) {
		t.Fatal("expected expired timestamp to fail verification")
	}
}

func TestRateLimiter(t *testing.T) {
	rl := NewRateLimiter(2)
	now := time.Unix(1750000000, 0)
	if !rl.Allow("10.0.0.1", now) {
		t.Fatal("1st request should pass")
	}
	if !rl.Allow("10.0.0.1", now.Add(10*time.Second)) {
		t.Fatal("2nd request should pass")
	}
	if rl.Allow("10.0.0.1", now.Add(20*time.Second)) {
		t.Fatal("3rd request in same minute should be blocked")
	}
	if !rl.Allow("10.0.0.1", now.Add(61*time.Second)) {
		t.Fatal("request after window reset should pass")
	}
}
