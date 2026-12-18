package security

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

var (
	ErrInvalidCallbackURL = errors.New("invalid callback URL")
	ErrSSRFBlocked        = errors.New("destination IP blocked by anti-SSRF policy")
)

// ValidateCallbackURL verifies scheme, host, and resolved IP addresses against SSRF rules.
func ValidateCallbackURL(rawURL string, allowLocal bool) error {
	if strings.TrimSpace(rawURL) == "" {
		return nil
	}
	parsed, err := url.Parse(rawURL)
	if err != nil {
		return fmt.Errorf("%w: %v", ErrInvalidCallbackURL, err)
	}
	if parsed.Scheme != "http" && parsed.Scheme != "https" {
		return fmt.Errorf("%w: unsupported scheme %q", ErrInvalidCallbackURL, parsed.Scheme)
	}
	if parsed.User != nil {
		return fmt.Errorf("%w: credentials in URL are not allowed", ErrInvalidCallbackURL)
	}
	host := parsed.Hostname()
	if host == "" {
		return fmt.Errorf("%w: empty hostname", ErrInvalidCallbackURL)
	}

	if ip := net.ParseIP(host); ip != nil {
		return CheckIPAllowed(ip, allowLocal)
	}

	ips, err := net.LookupIP(host)
	if err != nil {
		return fmt.Errorf("%w: DNS lookup failed: %v", ErrInvalidCallbackURL, err)
	}
	if len(ips) == 0 {
		return fmt.Errorf("%w: no IP addresses resolved for host", ErrInvalidCallbackURL)
	}
	for _, ip := range ips {
		if err := CheckIPAllowed(ip, allowLocal); err != nil {
			return err
		}
	}
	return nil
}

// CheckIPAllowed enforces anti-SSRF network boundaries on resolved destination IPs.
func CheckIPAllowed(ip net.IP, allowLocal bool) error {
	if ip == nil {
		return ErrSSRFBlocked
	}
	if ip4 := ip.To4(); ip4 != nil {
		ip = ip4
	}

	// Always block cloud metadata and link-local ranges regardless of local mode.
	if ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified() {
		return fmt.Errorf("%w: %s is link-local or non-routable", ErrSSRFBlocked, ip.String())
	}

	if ip.IsLoopback() {
		if allowLocal {
			return nil
		}
		return fmt.Errorf("%w: loopback %s disallowed", ErrSSRFBlocked, ip.String())
	}

	if ip.IsPrivate() {
		return fmt.Errorf("%w: private network %s disallowed", ErrSSRFBlocked, ip.String())
	}

	// Block CGNAT 100.64.0.0/10
	_, cgnat, _ := net.ParseCIDR("100.64.0.0/10")
	if cgnat != nil && cgnat.Contains(ip) {
		return fmt.Errorf("%w: CGNAT %s disallowed", ErrSSRFBlocked, ip.String())
	}

	return nil
}

// NewSafeHTTPClient returns an HTTP client that checks connected IPs at dial time to mitigate DNS rebinding.
func NewSafeHTTPClient(allowLocal bool, timeout time.Duration) *http.Client {
	dialer := &net.Dialer{
		Timeout: 5 * time.Second,
		Control: func(network, address string, c syscall.RawConn) error {
			host, _, err := net.SplitHostPort(address)
			if err != nil {
				return err
			}
			ip := net.ParseIP(host)
			return CheckIPAllowed(ip, allowLocal)
		},
	}

	transport := &http.Transport{
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			return dialer.DialContext(ctx, network, addr)
		},
		MaxIdleConns:       10,
		IdleConnTimeout:    30 * time.Second,
		DisableCompression: false,
	}

	return &http.Client{
		Timeout:   timeout,
		Transport: transport,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
}

// SignPayload returns a standard timestamped HMAC-SHA256 header value: t=<unix>,v1=<hex>.
func SignPayload(secret string, timestamp int64, body []byte) string {
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(strconv.FormatInt(timestamp, 10)))
	mac.Write([]byte("."))
	mac.Write(body)
	sig := hex.EncodeToString(mac.Sum(nil))
	return fmt.Sprintf("t=%d,v1=%s", timestamp, sig)
}

// VerifySignature validates a t=<unix>,v1=<hex> signature header in constant time.
func VerifySignature(secret, header string, body []byte, maxSkew time.Duration, now time.Time) bool {
	if secret == "" || header == "" {
		return false
	}
	var tsStr, v1Hex string
	for _, part := range strings.Split(header, ",") {
		k, v, ok := strings.Cut(strings.TrimSpace(part), "=")
		if !ok {
			continue
		}
		switch k {
		case "t":
			tsStr = v
		case "v1":
			v1Hex = v
		}
	}
	ts, err := strconv.ParseInt(tsStr, 10, 64)
	if err != nil || v1Hex == "" {
		return false
	}
	diff := now.Sub(time.Unix(ts, 0))
	if diff < 0 {
		diff = -diff
	}
	if maxSkew > 0 && diff > maxSkew {
		return false
	}

	expected := SignPayload(secret, ts, body)
	_, expectedHex, _ := strings.Cut(expected, "v1=")
	actualBytes, err1 := hex.DecodeString(v1Hex)
	expectedBytes, err2 := hex.DecodeString(expectedHex)
	if err1 != nil || err2 != nil || len(actualBytes) != len(expectedBytes) {
		return false
	}
	return hmac.Equal(actualBytes, expectedBytes)
}

// RateLimiter implements a per-IP fixed-window token bucket limiter.
type RateLimiter struct {
	mu      sync.Mutex
	rpm     int
	buckets map[string]*ipBucket
}

type ipBucket struct {
	count   int
	resetAt time.Time
}

func NewRateLimiter(rpm int) *RateLimiter {
	return &RateLimiter{
		rpm:     rpm,
		buckets: make(map[string]*ipBucket),
	}
}

func (rl *RateLimiter) Allow(ip string, now time.Time) bool {
	rl.mu.Lock()
	defer rl.mu.Unlock()

	if len(rl.buckets) > 2048 {
		for k, b := range rl.buckets {
			if now.After(b.resetAt) {
				delete(rl.buckets, k)
			}
		}
	}

	b, ok := rl.buckets[ip]
	if !ok || now.After(b.resetAt) {
		rl.buckets[ip] = &ipBucket{
			count:   1,
			resetAt: now.Add(time.Minute),
		}
		return true
	}
	if b.count >= rl.rpm {
		return false
	}
	b.count++
	return true
}

// ConstantTimeTokenMatch compares Bearer tokens safely.
func ConstantTimeTokenMatch(provided, expected string) bool {
	if expected == "" {
		return true
	}
	if len(provided) != len(expected) {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(provided), []byte(expected)) == 1
}
