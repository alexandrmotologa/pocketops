package config

import (
	"bufio"
	"crypto/rand"
	"encoding/hex"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

// Config holds runtime configuration for the PocketOps companion relay server.
type Config struct {
	ListenAddr          string
	DBPath              string
	HMACSecret          string
	EphemeralSecret     bool
	APIToken            string
	AllowLocalCallbacks bool
	EnableDemoSink      bool
	RateLimitRPM        int
	LLMBaseURL          string
	LLMAPIKey           string
	LLMModel            string
}

// Load reads environment variables (and an optional .env file in working or parent dir).
func Load() Config {
	loadDotEnv(".env")
	loadDotEnv(filepath.Join("..", ".env"))

	secret := strings.TrimSpace(os.Getenv("POCKETOPS_HMAC_SECRET"))
	ephemeral := false
	if secret == "" || secret == "replace-with-32-byte-random-hex-secret" {
		buf := make([]byte, 32)
		_, _ = rand.Read(buf)
		secret = hex.EncodeToString(buf)
		ephemeral = true
	}

	rpm := getEnvInt("POCKETOPS_RATE_LIMIT_RPM", 120)
	if rpm <= 0 {
		rpm = 120
	}

	return Config{
		ListenAddr:          getEnv("POCKETOPS_LISTEN_ADDR", "127.0.0.1:8088"),
		DBPath:              getEnv("POCKETOPS_DB_PATH", "./data/pocketops.db"),
		HMACSecret:          secret,
		EphemeralSecret:     ephemeral,
		APIToken:            strings.TrimSpace(os.Getenv("POCKETOPS_API_TOKEN")),
		AllowLocalCallbacks: getEnvBool("POCKETOPS_ALLOW_LOCAL_CALLBACKS", false),
		EnableDemoSink:      getEnvBool("POCKETOPS_ENABLE_DEMO_SINK", true),
		RateLimitRPM:        rpm,
		LLMBaseURL:          strings.TrimSpace(os.Getenv("POCKETOPS_LLM_BASE_URL")),
		LLMAPIKey:           strings.TrimSpace(os.Getenv("POCKETOPS_LLM_API_KEY")),
		LLMModel:            getEnv("POCKETOPS_LLM_MODEL", "gpt-4o-mini"),
	}
}

// DemoCallbackURL returns the normalized loopback callback sink URL when enabled.
func (c Config) DemoCallbackURL() string {
	if !c.EnableDemoSink || !c.AllowLocalCallbacks {
		return ""
	}
	host, port, err := net.SplitHostPort(c.ListenAddr)
	if err != nil {
		return "http://" + c.ListenAddr + "/api/callback-sink"
	}
	if host == "" || host == "0.0.0.0" || host == "::" {
		host = "127.0.0.1"
	}
	return "http://" + net.JoinHostPort(host, port) + "/api/callback-sink"
}

func getEnv(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func getEnvBool(key string, fallback bool) bool {
	v := strings.TrimSpace(strings.ToLower(os.Getenv(key)))
	if v == "" {
		return fallback
	}
	return v == "true" || v == "1" || v == "yes"
}

func getEnvInt(key string, fallback int) int {
	v := strings.TrimSpace(os.Getenv(key))
	if v == "" {
		return fallback
	}
	n, err := strconv.Atoi(v)
	if err != nil {
		return fallback
	}
	return n
}

func loadDotEnv(path string) {
	f, err := os.Open(path)
	if err != nil {
		return
	}
	defer f.Close()

	scanner := bufio.NewScanner(f)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if !ok {
			continue
		}
		k = strings.TrimSpace(k)
		v = strings.Trim(strings.TrimSpace(v), `"'`)
		if k != "" && os.Getenv(k) == "" {
			_ = os.Setenv(k, v)
		}
	}
}
