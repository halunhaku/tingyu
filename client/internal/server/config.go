// Package server implements the headless tingyu-server HTTP API.
//
// It reuses the same library, source, metadata, enrichment and cover packages
// as the desktop client and exposes them under /api/v1 as specified in
// docs/server-api.md. The package has no mygo dependency and builds under the
// tingyu_headless tag with CGO disabled.
package server

import (
	"log/slog"
	"time"
)

// Config configures a Server. Command-line flags and environment variables in
// cmd/tingyu-server populate it.
type Config struct {
	Listen    string
	DataDir   string
	AuthToken string
	SecretKey string
	MusicDirs []string
	LogLevel  string
	ReadOnly  bool
	Version   string
	Logger    *slog.Logger
}

// DefaultListen is the default listen address.
const DefaultListen = "0.0.0.0:8787"

// Metadata request budget shared by the metadata pipeline and cover fetching.
const metadataHTTPTimeout = 20 * time.Second
