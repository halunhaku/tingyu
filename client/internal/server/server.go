package server

import (
	"context"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/halunhaku/tingyu/client/internal/enrich"
	"github.com/halunhaku/tingyu/client/internal/images"
	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
	"github.com/halunhaku/tingyu/client/internal/sources"
)

// Server is the HTTP service.
type Server struct {
	cfg          Config
	logger       *slog.Logger
	dataDir      string
	coversDir    string
	lib          *library.Library
	secret       *sources.FileSecretStore
	creds        *sources.Credentials
	manager      *sources.Manager
	syncer       *sources.Syncer
	quark        *sources.QuarkClient
	enricher     *metadata.Enricher
	enrichSvc    *enrich.Service
	covers       *images.Store
	fetcher      *images.Fetcher
	browser      *metadata.LyricBrowser
	metadataHTTP *metadata.HTTP
	mediaHTTP    *http.Client
	managerHTTP  *http.Client
	aiHTTP       *http.Client
	jobs         *jobManager
	mux          *http.ServeMux
	handler      http.Handler

	ctx    context.Context
	cancel context.CancelFunc

	sourceMu      sync.Mutex
	sourceLocksMu sync.Mutex
	sourceLocks   map[string]*sync.Mutex
	settingsMu    sync.Mutex
	qrMu          sync.Mutex
	qrSessions    map[string]*quarkQRSession

	closeOnce sync.Once
	closeErr  error
}

// New opens the library in cfg.DataDir, builds the source/metadata layers and
// prepares the HTTP handler. It fails if AuthToken is empty (the server must
// never run unauthenticated) or the library cannot be opened.
func New(cfg Config) (*Server, error) {
	if strings.TrimSpace(cfg.AuthToken) == "" {
		return nil, fmt.Errorf("server: auth token is empty; set TINGYU_AUTH_TOKEN or --auth-token")
	}
	if strings.TrimSpace(cfg.DataDir) == "" {
		return nil, fmt.Errorf("server: data dir is empty")
	}
	dataDir := filepath.Clean(cfg.DataDir)
	if err := os.MkdirAll(dataDir, 0o700); err != nil {
		return nil, fmt.Errorf("server: create data dir: %w", err)
	}
	if err := os.Chmod(dataDir, 0o700); err != nil {
		// Best effort: keep going on filesystems that reject chmod, the
		// directory was created/kept private where the OS allows it.
	}
	logger := cfg.Logger
	if logger == nil {
		logger = slog.New(slog.NewTextHandler(io.Discard, &slog.HandlerOptions{Level: slog.LevelError}))
	}
	logf := func(format string, args ...any) {
		logger.Debug(fmt.Sprintf(format, args...))
	}

	baseCtx, cancel := context.WithCancel(context.Background())
	libPath := library.Path(dataDir)
	if _, err := os.Stat(libPath); err != nil {
		if os.IsNotExist(err) {
			if cfg.ReadOnly {
				cancel()
				return nil, fmt.Errorf("server: library %s does not exist in read-only mode", libPath)
			}
			if err := library.Create(baseCtx, libPath); err != nil {
				cancel()
				return nil, fmt.Errorf("server: create library: %w", err)
			}
		} else {
			cancel()
			return nil, fmt.Errorf("server: stat library: %w", err)
		}
	}
	var lib *library.Library
	var err error
	if cfg.ReadOnly {
		lib, err = library.Open(baseCtx, libPath)
	} else {
		lib, err = library.OpenWritable(baseCtx, libPath)
	}
	if err != nil {
		cancel()
		return nil, fmt.Errorf("server: open library: %w", err)
	}

	coversDir := library.CoversDir(dataDir)
	if !cfg.ReadOnly {
		if err := os.MkdirAll(coversDir, 0o700); err != nil {
			_ = lib.Close()
			cancel()
			return nil, fmt.Errorf("server: create covers dir: %w", err)
		}
	}

	credPath := filepath.Join(dataDir, "credentials.enc")
	secretOpts := sources.FileSecretStoreOptions{}
	if strings.TrimSpace(cfg.SecretKey) != "" {
		secretOpts.Passphrase = cfg.SecretKey
	} else {
		secretOpts.KeyPath = filepath.Join(dataDir, "credentials.key")
	}
	secretStore, err := sources.NewFileSecretStore(credPath, secretOpts)
	if err != nil {
		_ = lib.Close()
		cancel()
		return nil, fmt.Errorf("server: open secret store: %w", err)
	}
	creds := sources.NewCredentials(secretStore)

	metadataClient := sources.NewHTTPClient(metadataHTTPTimeout)
	metadataHTTP := &metadata.HTTP{Client: metadataClient, UA: metadata.DefaultUserAgent}
	qq := metadata.NewQQMusic(metadataHTTP)
	kugou := metadata.NewKugou(metadataHTTP)
	netease := metadata.NewNetEase(metadataHTTP)
	lrclib := metadata.NewLRCLIB(metadataHTTP)
	itunes := metadata.NewITunes(metadataHTTP)
	enricher := &metadata.Enricher{
		Primary:        qq,
		Fallback:       netease,
		Lyrics:         lrclib,
		FallbackLyrics: netease,
		Cover:          itunes,
		MoreLyrics: []metadata.LyricSource{
			{Searcher: qq, Lyrics: qq},
			{Searcher: kugou, Lyrics: kugou},
		},
		Log: logf,
	}
	coverStore := &images.Store{Dir: coversDir}
	fetcher := &images.Fetcher{Store: coverStore, Client: metadataClient, Log: logf}
	enrichSvc := &enrich.Service{
		Library:  lib,
		Enricher: enricher,
		Covers:   coverStore,
		Fetcher:  fetcher,
		Log:      logf,
	}
	browser := &metadata.LyricBrowser{
		LRCLIB: lrclib,
		Sources: []metadata.LyricSource{
			{Searcher: netease, Lyrics: netease},
			{Searcher: qq, Lyrics: qq},
			{Searcher: kugou, Lyrics: kugou},
		},
	}

	managerHTTP := sources.NewHTTPClient(60 * time.Second)
	manager, err := sources.NewManager(lib, creds, sources.ManagerOptions{
		HTTP: managerHTTP,
		Logf: logf,
	})
	if err != nil {
		_ = lib.Close()
		cancel()
		return nil, fmt.Errorf("server: source manager: %w", err)
	}
	syncer := &sources.Syncer{Lib: lib, Manager: manager, Logf: logf}

	s := &Server{
		cfg:          cfg,
		logger:       logger,
		dataDir:      dataDir,
		coversDir:    coversDir,
		lib:          lib,
		secret:       secretStore,
		creds:        creds,
		manager:      manager,
		syncer:       syncer,
		quark:        manager.QuarkClient(),
		enricher:     enricher,
		enrichSvc:    enrichSvc,
		covers:       coverStore,
		fetcher:      fetcher,
		browser:      browser,
		metadataHTTP: metadataHTTP,
		mediaHTTP:    newMediaHTTPClient(),
		managerHTTP:  managerHTTP,
		aiHTTP:       sources.NewHTTPClient(0),
		jobs:         newJobManager(baseCtx),
		mux:          http.NewServeMux(),
		ctx:          baseCtx,
		cancel:       cancel,
		qrSessions:   map[string]*quarkQRSession{},
		sourceLocks:  map[string]*sync.Mutex{},
	}
	syncer.Shutdown = baseCtx

	if settings := s.loadAISettings(); settings.Ready() && metadata.ValidateAISettings(settings) == nil {
		enricher.SetAI(metadata.NewAIClient(settings, s.aiHTTP))
	}

	s.registerRoutes()
	s.handler = s.middleware(s.mux)

	if !cfg.ReadOnly {
		for _, dir := range cfg.MusicDirs {
			dir = strings.TrimSpace(dir)
			if dir == "" {
				continue
			}
			if !filepath.IsAbs(dir) {
				logger.Warn("music dir is not absolute; skipped", "dir", dir)
				continue
			}
			info, statErr := os.Stat(dir)
			if statErr != nil || !info.IsDir() {
				logger.Warn("music dir does not exist; skipped", "dir", dir)
				continue
			}
			if _, _, ensureErr := s.ensureLocalMusicDir(baseCtx, dir); ensureErr != nil {
				logger.Warn("ensure local source failed", "dir", dir, "error", ensureErr)
			} else {
				logger.Info("music dir ensured", "dir", dir)
			}
		}
	}
	return s, nil
}

// Handler returns the authenticated HTTP handler.
func (s *Server) Handler() http.Handler { return s.handler }

// Library exposes the opened library (used by cmd for logging and tests).
func (s *Server) Library() *library.Library { return s.lib }

// Context returns the server lifecycle context. HTTP servers bind BaseContext
// to it so a shutdown signal cancels every in-flight request/stream.
func (s *Server) Context() context.Context { return s.ctx }

// Cancel cancels the server lifecycle context without closing the library yet.
// The command calls it before http.Server.Shutdown so long-lived streams and
// blocking handlers observe cancellation immediately.
func (s *Server) Cancel() { s.cancel() }

func newMediaHTTPClient() *http.Client {
	client := sources.NewHTTPClient(0) // Timeout 0: long audio streams must not be cut off.
	if transport, ok := client.Transport.(*http.Transport); ok {
		cloned := transport.Clone()
		cloned.ResponseHeaderTimeout = 30 * time.Second
		client.Transport = cloned
	}
	return client
}

// Close cancels background jobs, waits for their bounded cleanup, closes idle
// HTTP connections and finally closes the library. The whole sequence is
// budgeted under 4 seconds so procd's term_timeout is never exhausted.
func (s *Server) Close() error {
	s.closeOnce.Do(func() {
		s.cancel()
		done := make(chan struct{})
		go func() {
			s.jobs.shutdown(3500 * time.Millisecond)
			close(done)
		}()
		select {
		case <-done:
		case <-time.After(3800 * time.Millisecond):
		}
		s.closeHTTPIdle()
		if s.lib != nil {
			s.closeErr = s.lib.Close()
		}
	})
	return s.closeErr
}

func (s *Server) closeHTTPIdle() {
	closeClient := func(client *http.Client) {
		if client != nil {
			if transport, ok := client.Transport.(interface{ CloseIdleConnections() }); ok {
				transport.CloseIdleConnections()
			}
		}
	}
	if s.metadataHTTP != nil {
		closeClient(s.metadataHTTP.Client)
	}
	closeClient(s.mediaHTTP)
	closeClient(s.aiHTTP)
	closeClient(s.managerHTTP)
}

func (s *Server) sourceScanLock(sourceID string) *sync.Mutex {
	s.sourceLocksMu.Lock()
	defer s.sourceLocksMu.Unlock()
	if s.sourceLocks == nil {
		s.sourceLocks = map[string]*sync.Mutex{}
	}
	lock, ok := s.sourceLocks[sourceID]
	if !ok {
		lock = &sync.Mutex{}
		s.sourceLocks[sourceID] = lock
	}
	return lock
}

// registerRoutes registers every /api/v1 endpoint with a method dispatcher so
// unsupported methods return the unified JSON 405 body.
func (s *Server) registerRoutes() {
	h := func(methods map[string]http.HandlerFunc) http.HandlerFunc {
		dispatcher := methodHandler(methods)
		return dispatcher.ServeHTTP
	}
	s.mux.HandleFunc("/api/v1/health", h(map[string]http.HandlerFunc{"GET": s.handleHealth, "HEAD": s.handleHealth}))
	s.mux.HandleFunc("/api/v1/info", h(map[string]http.HandlerFunc{"GET": s.handleInfo}))

	s.mux.HandleFunc("/api/v1/tracks", h(map[string]http.HandlerFunc{"GET": s.handleListTracks}))
	s.mux.HandleFunc("/api/v1/tracks/{id}", h(map[string]http.HandlerFunc{"GET": s.handleTrackDetail, "PATCH": s.handlePatchTrack}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/stream", h(map[string]http.HandlerFunc{"GET": s.handleStream, "HEAD": s.handleStream}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/cover", h(map[string]http.HandlerFunc{"GET": s.handleCover, "HEAD": s.handleCover}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/played", h(map[string]http.HandlerFunc{"POST": s.handlePlayed}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/lyrics", h(map[string]http.HandlerFunc{"GET": s.handleGetLyrics, "PUT": s.handlePutLyrics}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/lyrics/match", h(map[string]http.HandlerFunc{"POST": s.handleMatchLyrics}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/enrich", h(map[string]http.HandlerFunc{"POST": s.handleEnrichTrack}))
	s.mux.HandleFunc("/api/v1/tracks/{id}/enrich/ai", h(map[string]http.HandlerFunc{"POST": s.handleEnrichAI}))

	s.mux.HandleFunc("/api/v1/albums", h(map[string]http.HandlerFunc{"GET": s.handleListAlbums}))
	s.mux.HandleFunc("/api/v1/albums/tracks", h(map[string]http.HandlerFunc{"GET": s.handleAlbumTracks}))
	s.mux.HandleFunc("/api/v1/artists", h(map[string]http.HandlerFunc{"GET": s.handleListArtists}))
	s.mux.HandleFunc("/api/v1/artists/tracks", h(map[string]http.HandlerFunc{"GET": s.handleArtistTracks}))
	s.mux.HandleFunc("/api/v1/search", h(map[string]http.HandlerFunc{"GET": s.handleSearch}))

	s.mux.HandleFunc("/api/v1/favorites/{trackId}", h(map[string]http.HandlerFunc{"POST": s.handleAddFavorite, "DELETE": s.handleRemoveFavorite}))

	s.mux.HandleFunc("/api/v1/playlists", h(map[string]http.HandlerFunc{"GET": s.handleListPlaylists, "POST": s.handleCreatePlaylist}))
	s.mux.HandleFunc("/api/v1/playlists/{id}", h(map[string]http.HandlerFunc{"GET": s.handleGetPlaylist, "PATCH": s.handlePatchPlaylist, "DELETE": s.handleDeletePlaylist}))
	s.mux.HandleFunc("/api/v1/playlists/{id}/tracks", h(map[string]http.HandlerFunc{"POST": s.handleAddPlaylistTracks}))
	s.mux.HandleFunc("/api/v1/playlists/{id}/tracks/{trackId}", h(map[string]http.HandlerFunc{"DELETE": s.handleRemovePlaylistTrack}))
	s.mux.HandleFunc("/api/v1/playlists/{id}/order", h(map[string]http.HandlerFunc{"PUT": s.handleReorderPlaylist}))

	s.mux.HandleFunc("/api/v1/lyrics/search", h(map[string]http.HandlerFunc{"GET": s.handleLyricsSearch}))
	s.mux.HandleFunc("/api/v1/settings/ai", h(map[string]http.HandlerFunc{"GET": s.handleGetAISettings, "PUT": s.handlePutAISettings}))
	s.mux.HandleFunc("/api/v1/enrich/batch", h(map[string]http.HandlerFunc{"POST": s.handleEnrichBatch}))
	s.mux.HandleFunc("/api/v1/enrich/ai/batch", h(map[string]http.HandlerFunc{"POST": s.handleEnrichAIBatch}))

	s.mux.HandleFunc("/api/v1/sources", h(map[string]http.HandlerFunc{"GET": s.handleListSources}))
	s.mux.HandleFunc("/api/v1/sources/local", h(map[string]http.HandlerFunc{"POST": s.handleAddLocalSource}))
	s.mux.HandleFunc("/api/v1/sources/webdav", h(map[string]http.HandlerFunc{"POST": s.handleAddWebDAVSource}))
	s.mux.HandleFunc("/api/v1/sources/quark/qr/start", h(map[string]http.HandlerFunc{"POST": s.handleQuarkQRStart}))
	s.mux.HandleFunc("/api/v1/sources/quark/cookie", h(map[string]http.HandlerFunc{"POST": s.handleQuarkCookie}))
	s.mux.HandleFunc("/api/v1/sources/quark/qr/{sessionId}", h(map[string]http.HandlerFunc{"GET": s.handleQuarkQRPoll}))
	s.mux.HandleFunc("/api/v1/sources/{id}", h(map[string]http.HandlerFunc{"DELETE": s.handleDeleteSource}))
	s.mux.HandleFunc("/api/v1/sources/{id}/quark/folders", h(map[string]http.HandlerFunc{"GET": s.handleQuarkFolders, "PUT": s.handleSaveQuarkFolder}))
	s.mux.HandleFunc("/api/v1/sources/{id}/scan", h(map[string]http.HandlerFunc{"POST": s.handleScanSource}))
	s.mux.HandleFunc("/api/v1/scan", h(map[string]http.HandlerFunc{"POST": s.handleScanAll}))

	s.mux.HandleFunc("/api/v1/jobs", h(map[string]http.HandlerFunc{"GET": s.handleListJobs}))
	s.mux.HandleFunc("/api/v1/jobs/{id}", h(map[string]http.HandlerFunc{"GET": s.handleGetJob}))
	s.mux.HandleFunc("/api/v1/jobs/{id}/cancel", h(map[string]http.HandlerFunc{"POST": s.handleCancelJob}))

	// Unknown /api paths always stay JSON 404s; the embedded Web UI is served
	// for the shell paths and never shadows /api.
	s.mux.HandleFunc("/api/", func(w http.ResponseWriter, r *http.Request) {
		writeError(w, r, http.StatusNotFound, errNotFound, "接口不存在")
	})
	s.mux.HandleFunc("/", s.handleWeb)
}

// requireLibrary returns the open library and writes 503 when unavailable.
func (s *Server) requireLibrary(w http.ResponseWriter, r *http.Request) *library.Library {
	if s.lib == nil {
		writeError(w, r, http.StatusServiceUnavailable, errLibraryUnavailable, "曲库未打开或不可用")
		return nil
	}
	return s.lib
}

// requireWritable returns the writable library or writes 403/503.
func (s *Server) requireWritable(w http.ResponseWriter, r *http.Request) *library.Library {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return nil
	}
	if !lib.Writable() {
		writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式：服务端以只读方式打开曲库，写操作被拒绝")
		return nil
	}
	return lib
}

func newSourceID() string {
	return fmt.Sprintf("src-%d", time.Now().UnixMicro())
}
