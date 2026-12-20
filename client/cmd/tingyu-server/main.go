// Command tingyu-server is the headless HTTP server for the Tingyu music
// library. It reuses the desktop client's internal packages and is intended to
// run on a home router (iStoreOS / OpenWrt) or any Linux host, built with
// -tags tingyu_headless and CGO disabled.
package main

import (
	"context"
	"flag"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/server"
)

var version = "dev"

func envOr(name, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		return value
	}
	return fallback
}

func defaultDataDir() string {
	if dir, err := library.DataDir(); err == nil && strings.TrimSpace(dir) != "" {
		return dir
	}
	return "./tingyu-data"
}

func parseLogLevel(raw string) (slog.Level, error) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "info":
		return slog.LevelInfo, nil
	case "debug":
		return slog.LevelDebug, nil
	case "warn", "warning":
		return slog.LevelWarn, nil
	case "error":
		return slog.LevelError, nil
	default:
		return slog.LevelInfo, fmt.Errorf("未知日志级别 %q（可选 debug/info/warn/error）", raw)
	}
}

func splitMusicDirs(raw string) []string {
	parts := strings.Split(raw, ":")
	out := make([]string, 0, len(parts))
	for _, part := range parts {
		if trimmed := strings.TrimSpace(part); trimmed != "" {
			out = append(out, trimmed)
		}
	}
	return out
}

func main() {
	listenDefault := envOr("TINGYU_LISTEN", server.DefaultListen)
	dataDirDefault := envOr("TINGYU_DATA_DIR", defaultDataDir())
	authTokenDefault := os.Getenv("TINGYU_AUTH_TOKEN")
	secretKeyDefault := os.Getenv("TINGYU_SECRET_KEY")
	musicDirsDefault := os.Getenv("TINGYU_MUSIC_DIRS")
	logLevelDefault := envOr("TINGYU_LOG_LEVEL", "info")

	flagListen := flag.String("listen", listenDefault, "监听地址（默认 TINGYU_LISTEN 或 0.0.0.0:8787）")
	flagDataDir := flag.String("data-dir", dataDirDefault, "数据目录（默认 TINGYU_DATA_DIR 或平台用户数据目录）")
	flagAuthToken := flag.String("auth-token", authTokenDefault, "API 访问令牌（默认 TINGYU_AUTH_TOKEN）")
	flagSecretKey := flag.String("secret-key", secretKeyDefault, "凭据加密密钥（默认 TINGYU_SECRET_KEY；未传时自动使用数据目录内 0600 密钥文件）")
	flagMusicDirs := flag.String("music-dirs", musicDirsDefault, "本地音乐目录，冒号分隔（默认 TINGYU_MUSIC_DIRS）")
	flagLogLevel := flag.String("log-level", logLevelDefault, "日志级别 debug/info/warn/error（默认 TINGYU_LOG_LEVEL）")
	flagVersion := flag.Bool("version", false, "打印版本并退出")
	flag.Parse()

	if *flagVersion {
		fmt.Printf("tingyu-server %s\n", version)
		return
	}
	level, err := parseLogLevel(*flagLogLevel)
	if err != nil {
		fmt.Fprintln(os.Stderr, "tingyu-server:", err)
		os.Exit(2)
	}
	logger := slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: level}))

	if strings.TrimSpace(*flagAuthToken) == "" {
		fmt.Fprintln(os.Stderr, "tingyu-server: 访问令牌为空，请设置 TINGYU_AUTH_TOKEN 或 --auth-token；服务端拒绝启动")
		os.Exit(2)
	}
	cfg := server.Config{
		Listen:    strings.TrimSpace(*flagListen),
		DataDir:   strings.TrimSpace(*flagDataDir),
		AuthToken: strings.TrimSpace(*flagAuthToken),
		SecretKey: *flagSecretKey,
		MusicDirs: splitMusicDirs(*flagMusicDirs),
		LogLevel:  *flagLogLevel,
		ReadOnly:  library.ReadOnly(),
		Version:   version,
		Logger:    logger,
	}
	srv, err := server.New(cfg)
	if err != nil {
		logger.Error("startup failed", "error", err)
		os.Exit(1)
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	listener, err := net.Listen("tcp", cfg.Listen)
	if err != nil {
		logger.Error("listen failed", "addr", cfg.Listen, "error", err)
		_ = srv.Close()
		os.Exit(1)
	}
	httpServer := &http.Server{
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
		// Every request context is derived from the server lifecycle context
		// so cancelling it interrupts active streams and blocking handlers
		// before http.Server.Shutdown waits for them.
		BaseContext: func(net.Listener) context.Context { return srv.Context() },
	}
	serveErr := make(chan error, 1)
	go func() {
		serveErr <- httpServer.Serve(listener)
	}()
	logger.Info("tingyu-server listening",
		"version", version,
		"addr", listener.Addr().String(),
		"data_dir", cfg.DataDir,
		"read_only", cfg.ReadOnly,
		"music_dirs", len(cfg.MusicDirs),
	)

	select {
	case <-ctx.Done():
		logger.Info("tingyu-server shutting down")
		// Cancel first: active streams and blocking requests observe the
		// shutdown signal immediately, then Shutdown gets a short grace period
		// before forceful Close. Total budget stays well under procd's
		// term_timeout (15s) and our own 3s+4s target.
		srv.Cancel()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		if err := httpServer.Shutdown(shutdownCtx); err != nil {
			logger.Warn("http shutdown", "error", err)
			_ = httpServer.Close()
		}
		cancel()
		closeDone := make(chan error, 1)
		go func() { closeDone <- srv.Close() }()
		select {
		case err := <-closeDone:
			if err != nil {
				logger.Warn("server close", "error", err)
			}
		case <-time.After(4 * time.Second):
			logger.Warn("server close timed out")
		}
	case err := <-serveErr:
		if err != nil && err != http.ErrServerClosed {
			logger.Error("http serve failed", "error", err)
			_ = srv.Close()
			os.Exit(1)
		}
		if err := srv.Close(); err != nil {
			logger.Warn("server close", "error", err)
		}
	}
}
