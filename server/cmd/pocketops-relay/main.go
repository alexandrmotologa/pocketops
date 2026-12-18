package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/alexandrmotologa/pocketops/server/internal/api"
	"github.com/alexandrmotologa/pocketops/server/internal/config"
	"github.com/alexandrmotologa/pocketops/server/internal/store"
)

func main() {
	cfg := config.Load()
	if cfg.EphemeralSecret {
		log.Printf("POCKETOPS_HMAC_SECRET not provided; generated ephemeral dev signing key")
	}

	st, err := store.Open(cfg.DBPath, cfg.HMACSecret)
	if err != nil {
		log.Fatalf("failed to open store: %v", err)
	}
	defer st.Close()

	demoCallback := ""
	if cfg.EnableDemoSink && cfg.AllowLocalCallbacks {
		demoCallback = "http://" + cfg.ListenAddr + "/api/callback-sink"
	}
	seeded, err := st.SeedIfEmpty(context.Background(), time.Now().UTC(), demoCallback)
	if err != nil {
		log.Fatalf("failed to seed store: %v", err)
	}
	if seeded > 0 {
		log.Printf("seeded %d realistic workflow approvals", seeded)
	}

	srv := api.NewServer(cfg, st)

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go srv.Dispatcher().Run(ctx)

	httpServer := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 5 * time.Second,
	}

	go func() {
		log.Printf("pocketops-relay listening on http://%s (db=%s)", cfg.ListenAddr, cfg.DBPath)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("http server failed: %v", err)
		}
	}()

	<-ctx.Done()
	log.Printf("shutting down pocketops-relay...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = httpServer.Shutdown(shutdownCtx)
}
