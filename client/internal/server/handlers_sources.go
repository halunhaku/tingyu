package server

import (
	"context"
	"fmt"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/scan"
	"github.com/halunhaku/tingyu/client/internal/sources"
)

func (s *Server) handleListSources(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	list, err := lib.Sources(r.Context())
	if err != nil {
		s.logger.Error("list sources", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
		return
	}
	items := make([]sourceJSON, 0, len(list))
	for _, source := range list {
		items = append(items, sourceJSONOf(source))
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"items": items,
		"total": len(items),
	})
}

func (s *Server) nextSourceIDLocked(ctx context.Context) (string, error) {
	list, err := s.lib.Sources(ctx)
	if err != nil {
		return "", err
	}
	seen := make(map[string]bool, len(list))
	for _, source := range list {
		seen[source.ID] = true
	}
	for {
		id := newSourceID()
		if !seen[id] {
			return id, nil
		}
		time.Sleep(time.Microsecond)
	}
}

// ensureLocalSource creates or updates the local source for dir. name defaults
// to the directory base name when empty.
func (s *Server) ensureLocalSource(ctx context.Context, dir, name string) (library.Source, bool, error) {
	return s.ensureLocal(ctx, dir, name, true)
}

// ensureLocalMusicDir makes startup idempotent: an existing source keeps its
// name and nothing else changes.
func (s *Server) ensureLocalMusicDir(ctx context.Context, dir string) (library.Source, bool, error) {
	return s.ensureLocal(ctx, dir, "", false)
}

func (s *Server) ensureLocal(ctx context.Context, dir, name string, updateExisting bool) (library.Source, bool, error) {
	clean := filepath.Clean(strings.TrimSpace(dir))
	displayName := strings.TrimSpace(name)
	if displayName == "" {
		displayName = filepath.Base(clean)
	}
	s.sourceMu.Lock()
	defer s.sourceMu.Unlock()
	existing, found, err := s.lib.SourceByFolder(ctx, clean)
	if err != nil {
		return library.Source{}, false, err
	}
	if found {
		if !updateExisting {
			return existing, false, nil
		}
		existing.Name = displayName
		existing.LocalFolderPath = clean
		existing.Kind = sources.KindLocal
		if err := s.lib.UpsertSource(ctx, existing); err != nil {
			return library.Source{}, false, err
		}
		return existing, false, nil
	}
	id, err := s.nextSourceIDLocked(ctx)
	if err != nil {
		return library.Source{}, false, err
	}
	source := library.Source{
		ID:              id,
		Name:            displayName,
		Kind:            sources.KindLocal,
		LocalFolderPath: clean,
		SyncStatus:      "未同步",
		TrackCount:      0,
	}
	if err := s.lib.UpsertSource(ctx, source); err != nil {
		return library.Source{}, false, err
	}
	return source, true, nil
}

func (s *Server) handleAddLocalSource(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Name string `json:"name"`
		Path string `json:"path"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	rawPath := strings.TrimSpace(body.Path)
	if rawPath == "" || !filepath.IsAbs(rawPath) {
		writeError(w, r, http.StatusBadRequest, errValidation, "path 必须是绝对路径")
		return
	}
	clean := filepath.Clean(rawPath)
	info, err := os.Stat(clean)
	if err != nil || !info.IsDir() {
		writeError(w, r, http.StatusBadRequest, errValidation, "path 必须指向已存在的目录")
		return
	}
	if err := s.validateLocalSourcePath(clean); err != nil {
		writeError(w, r, http.StatusBadRequest, errValidation, err.Error())
		return
	}
	source, created, err := s.ensureLocalSource(r.Context(), clean, body.Name)
	if err != nil {
		s.logger.Error("save local source", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存本地来源失败")
		return
	}
	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	writeJSON(w, r, status, sourceJSONOf(source))
}

func (s *Server) handleAddWebDAVSource(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		ID       string `json:"id"`
		Name     string `json:"name"`
		URL      string `json:"url"`
		Username string `json:"username"`
		Password string `json:"password"`
		RootPath string `json:"root_path"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	rootURL := strings.TrimSpace(body.URL)
	parsed, err := url.Parse(rootURL)
	if err != nil || parsed.Host == "" || (parsed.Scheme != "http" && parsed.Scheme != "https") {
		writeError(w, r, http.StatusBadRequest, errValidation, "url 必须是有效的 http/https 地址")
		return
	}
	if parsed.User != nil || parsed.RawQuery != "" || parsed.Fragment != "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "url 不能包含凭据、查询参数或片段")
		return
	}
	rootPath := strings.TrimSpace(body.RootPath)
	if err := validateWebDAVRootPath(rootPath); err != nil {
		writeError(w, r, http.StatusBadRequest, errValidation, err.Error())
		return
	}
	password := strings.TrimSpace(body.Password)
	if password == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "密码不能为空")
		return
	}
	username := strings.TrimSpace(body.Username)
	name := strings.TrimSpace(body.Name)
	if name == "" {
		name = parsed.Host
	}
	editingID := strings.TrimSpace(body.ID)
	var existing library.Source
	isUpdate := false
	if editingID != "" {
		source, found, err := s.lookupSource(r.Context(), editingID)
		if err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
			return
		}
		if !found {
			writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
			return
		}
		if source.Kind != sources.KindWebDAV {
			writeError(w, r, http.StatusBadRequest, errValidation, "指定来源不是 WebDAV 来源")
			return
		}
		existing = source
		isUpdate = true
	}
	adapter, err := sources.NewWebDAV(editingID, sources.WebDAVOptions{
		RootURL:  sources.WebDAVRootURL(rootURL, rootPath),
		Username: username,
		Password: password,
		Logf: func(format string, args ...any) {
			s.logger.Debug("webdav: " + fmt.Sprintf(format, args...))
		},
	})
	if err != nil {
		writeError(w, r, http.StatusBadRequest, errValidation, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	if err := adapter.TestConnection(ctx); err != nil {
		s.writeWebDAVError(w, r, ctx, err)
		return
	}

	s.sourceMu.Lock()
	defer s.sourceMu.Unlock()
	var source library.Source
	if isUpdate {
		source = existing
		source.Name = name
		source.Kind = sources.KindWebDAV
		source.WebDAVURL = rootURL
		source.WebDAVUsername = username
		source.WebDAVRootPath = rootPath
		source.SyncStatus = "未同步"
	} else {
		id, idErr := s.nextSourceIDLocked(r.Context())
		if idErr != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "生成来源 ID 失败")
			return
		}
		source = library.Source{
			ID:             id,
			Name:           name,
			Kind:           sources.KindWebDAV,
			WebDAVURL:      rootURL,
			WebDAVUsername: username,
			WebDAVRootPath: rootPath,
			SyncStatus:     "未同步",
			TrackCount:     0,
		}
	}
	if err := s.creds.SetWebDAVPassword(source.ID, password); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存 WebDAV 凭据失败")
		return
	}
	if err := lib.UpsertSource(r.Context(), source); err != nil {
		if !isUpdate {
			_ = s.creds.DeleteWebDAVPassword(source.ID)
		}
		s.logger.Error("save webdav source", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存来源失败")
		return
	}
	s.manager.Invalidate(source.ID)
	status := http.StatusCreated
	if isUpdate {
		status = http.StatusOK
	}
	writeJSON(w, r, status, sourceJSONOf(source))
}

func (s *Server) writeWebDAVError(w http.ResponseWriter, r *http.Request, ctx context.Context, err error) {
	if isTimeoutError(ctx, err) {
		writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "WebDAV 请求超时")
		return
	}
	switch sources.KindOf(err) {
	case sources.KindAuth:
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, err.Error())
	case sources.KindRateLimited:
		writeError(w, r, http.StatusTooManyRequests, errSourceRateLimited, err.Error())
	case sources.KindNetwork:
		writeError(w, r, http.StatusBadGateway, errSourceUnreachable, err.Error())
	default:
		writeError(w, r, http.StatusBadGateway, errUpstream, err.Error())
	}
}

func (s *Server) lookupSource(ctx context.Context, id string) (library.Source, bool, error) {
	list, err := s.lib.Sources(ctx)
	if err != nil {
		return library.Source{}, false, err
	}
	for _, source := range list {
		if source.ID == id {
			return source, true, nil
		}
	}
	return library.Source{}, false, nil
}

func (s *Server) handleDeleteSource(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	source, found, err := s.lookupSource(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
		return
	}
	// Cancel any scan of this source and wait for an in-flight scan/merge to
	// release the per-source lock before deleting the source row.
	s.jobs.cancelSource(id)
	lock := s.sourceScanLock(id)
	lock.Lock()
	defer lock.Unlock()
	if _, stillExists, lookupErr := s.lookupSource(r.Context(), id); lookupErr != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
		return
	} else if !stillExists {
		writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
		return
	}
	deletion, err := lib.DeleteSource(r.Context(), id)
	if err != nil {
		if strings.Contains(err.Error(), "not found") {
			writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
			return
		}
		s.logger.Error("delete source", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "删除来源失败")
		return
	}
	switch source.Kind {
	case sources.KindWebDAV:
		if err := s.creds.DeleteWebDAVPassword(id); err != nil {
			s.logger.Warn("delete webdav credential", "error", err)
		}
	case sources.KindQuark:
		if err := s.creds.DeleteQuarkCookie(id); err != nil {
			s.logger.Warn("delete quark credential", "error", err)
		}
	}
	s.manager.Invalidate(id)
	coversRemoved := 0
	keep, err := lib.ReferencedCovers(r.Context())
	if err != nil {
		s.logger.Warn("referenced covers", "error", err)
	} else if removed, err := scan.CollectOrphanCovers(s.coversDir, keep); err != nil {
		s.logger.Warn("collect orphan covers", "error", err)
	} else {
		coversRemoved = removed
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"source_id":      id,
		"name":           deletion.Source,
		"tracks":         deletion.Tracks,
		"playlist_items": deletion.PlaylistItems,
		"covers_removed": coversRemoved,
	})
}

func validateWebDAVRootPath(raw string) error {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return nil
	}
	parsed, err := url.Parse(trimmed)
	if err != nil {
		return fmt.Errorf("root_path 无效")
	}
	if parsed.Scheme != "" || parsed.Host != "" || parsed.User != nil || parsed.RawQuery != "" || parsed.Fragment != "" {
		return fmt.Errorf("root_path 必须是相对路径，不能是绝对 URL 或包含查询/片段")
	}
	return nil
}

// validateLocalSourcePath enforces the local source allow-list: when
// TINGYU_MUSIC_DIRS is configured a new source must resolve (after symlinks)
// inside one of those directories; without it the obvious system directories
// are refused.
func (s *Server) validateLocalSourcePath(path string) error {
	resolved, err := filepath.EvalSymlinks(path)
	if err != nil {
		return fmt.Errorf("无法解析目录路径：%v", err)
	}
	resolved = filepath.Clean(resolved)
	var allowed []string
	for _, raw := range s.cfg.MusicDirs {
		raw = strings.TrimSpace(raw)
		if raw == "" || !filepath.IsAbs(raw) {
			continue
		}
		if target, evalErr := filepath.EvalSymlinks(raw); evalErr == nil {
			allowed = append(allowed, filepath.Clean(target))
		} else {
			allowed = append(allowed, filepath.Clean(raw))
		}
	}
	if len(allowed) > 0 {
		for _, root := range allowed {
			if pathWithin(resolved, root) {
				return nil
			}
		}
		return fmt.Errorf("path 必须位于 TINGYU_MUSIC_DIRS 允许的目录或其子目录内")
	}
	blocked := []string{"/", "/etc", "/proc", "/sys", "/dev", "/usr", "/bin", "/sbin", "/lib", "/lib32", "/lib64", "/boot", "/run"}
	for _, root := range blocked {
		if root == "/" {
			if resolved == "/" {
				return fmt.Errorf("path 不能是系统目录：/")
			}
			continue
		}
		if resolved == root || strings.HasPrefix(resolved, root+string(filepath.Separator)) {
			return fmt.Errorf("path 不能位于系统目录：%s", root)
		}
	}
	return nil
}

func pathWithin(path, root string) bool {
	rel, err := filepath.Rel(root, path)
	if err != nil {
		return false
	}
	return rel == "." || (rel != ".." && !strings.HasPrefix(rel, ".."+string(filepath.Separator)) && !filepath.IsAbs(rel))
}

// --- Quark QR login ---------------------------------------------------

const (
	quarkQRTTL        = 180 * time.Second
	quarkQRSessionTTL = 30 * time.Minute
)

type quarkQRSession struct {
	mu          sync.Mutex
	id          string
	sourceID    string
	qr          *sources.QuarkQRSession
	cookie      string
	accountName string
	phase       string // "", "scanned", "expired", "failed"
	message     string
	createdAt   time.Time
	expiresAt   time.Time
}

type quarkQRPollJSON struct {
	SessionID string `json:"session_id"`
	Phase     string `json:"phase"`
	Message   string `json:"message"`
	SourceID  string `json:"source_id"`
}

func (s *Server) cleanupQRSessionsLocked(now time.Time) {
	for id, session := range s.qrSessions {
		if now.Sub(session.createdAt) > quarkQRSessionTTL {
			delete(s.qrSessions, id)
		}
	}
}

func (s *Server) nextQRSessionIDLocked(now time.Time) string {
	value := now.UnixNano()
	for {
		id := fmt.Sprintf("qr-%d", value)
		if _, exists := s.qrSessions[id]; !exists {
			return id
		}
		value++
	}
}

func (s *Server) handleQuarkQRStart(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	if !lib.Writable() {
		writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式：不能登录来源")
		return
	}
	var body struct {
		SourceID string `json:"source_id"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	sourceID := strings.TrimSpace(body.SourceID)
	if sourceID != "" {
		source, found, err := s.lookupSource(r.Context(), sourceID)
		if err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
			return
		}
		if !found {
			writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
			return
		}
		if source.Kind != sources.KindQuark {
			writeError(w, r, http.StatusBadRequest, errValidation, "指定来源不是夸克来源")
			return
		}
	} else {
		s.sourceMu.Lock()
		id, err := s.nextSourceIDLocked(r.Context())
		s.sourceMu.Unlock()
		if err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "生成来源 ID 失败")
			return
		}
		sourceID = id
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	qr, err := s.manager.QRLogin().Start(ctx)
	if err != nil {
		if isTimeoutError(ctx, err) {
			writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "申请二维码超时")
			return
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, "申请二维码失败："+err.Error())
		return
	}
	now := time.Now().UTC()
	s.qrMu.Lock()
	s.cleanupQRSessionsLocked(now)
	sessionID := s.nextQRSessionIDLocked(now)
	s.qrSessions[sessionID] = &quarkQRSession{
		id:        sessionID,
		sourceID:  sourceID,
		qr:        qr,
		createdAt: now,
		expiresAt: now.Add(quarkQRTTL),
	}
	s.qrMu.Unlock()
	writeJSON(w, r, http.StatusOK, map[string]any{
		"session_id":         sessionID,
		"qr_content":         qr.QRContent,
		"expires_in_seconds": int(quarkQRTTL / time.Second),
	})
}

func (s *Server) handleQuarkQRPoll(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	sessionID := r.PathValue("sessionId")
	s.qrMu.Lock()
	s.cleanupQRSessionsLocked(time.Now().UTC())
	session := s.qrSessions[sessionID]
	s.qrMu.Unlock()
	if session == nil {
		writeError(w, r, http.StatusNotFound, errSessionNotFound, "扫码会话不存在或已过期")
		return
	}
	session.mu.Lock()
	defer session.mu.Unlock()
	response := quarkQRPollJSON{SessionID: sessionID}
	switch session.phase {
	case "scanned":
		response.Phase = "scanned"
		response.Message = session.message
		response.SourceID = session.sourceID
		writeJSON(w, r, http.StatusOK, response)
		return
	case "expired":
		response.Phase = "expired"
		response.Message = session.message
		writeJSON(w, r, http.StatusOK, response)
		return
	case "failed":
		response.Phase = "failed"
		response.Message = session.message
		writeJSON(w, r, http.StatusOK, response)
		return
	}
	now := time.Now().UTC()
	if now.After(session.expiresAt) {
		session.phase = "expired"
		session.message = "二维码已过期，请刷新"
		response.Phase = "expired"
		response.Message = session.message
		writeJSON(w, r, http.StatusOK, response)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	poll, err := s.manager.QRLogin().Poll(ctx, session.qr)
	if err != nil {
		if isTimeoutError(ctx, err) {
			writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "查询扫码状态超时")
			return
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, "查询扫码状态失败："+err.Error())
		return
	}
	switch poll.Phase {
	case sources.QuarkQRWaiting:
		response.Phase = "waiting"
		response.Message = poll.Message
		if response.Message == "" {
			response.Message = "等待手机扫码"
		}
	case sources.QuarkQRScanned:
		session.cookie = poll.Cookie
		session.phase = "scanned"
		session.message = "已确认登录，请选择文件夹"
		response.Phase = "scanned"
		response.Message = session.message
		response.SourceID = session.sourceID
	case sources.QuarkQRExpired:
		session.phase = "expired"
		session.message = poll.Message
		response.Phase = "expired"
		response.Message = poll.Message
	case sources.QuarkQRFailed:
		session.phase = "failed"
		session.message = poll.Message
		response.Phase = "failed"
		response.Message = poll.Message
	default:
		response.Phase = "waiting"
		response.Message = poll.Message
	}
	writeJSON(w, r, http.StatusOK, response)
}

// --- Quark Cookie push ------------------------------------------------

type quarkValidated struct {
	cookie      string
	accountName string
}

// validateQuarkCookie checks a pushed Cookie with the shared Quark client and
// maps every outcome onto the documented API error codes.
func (s *Server) validateQuarkCookie(ctx context.Context, cookie string) (quarkValidated, *requestError) {
	session := sources.NewQuarkSession(sources.ParseQuarkCookie(cookie))
	if session.IsEmpty() {
		return quarkValidated{}, &requestError{http.StatusUnprocessableEntity, errSourceAuthFailed, sources.QuarkCookieFormatError}
	}
	check := s.quark.ValidateSession(ctx, session)
	if isTimeoutError(ctx, nil) {
		return quarkValidated{}, &requestError{http.StatusGatewayTimeout, errUpstreamTimeout, "夸克请求超时"}
	}
	switch check.State {
	case sources.QuarkSessionValid:
		accountName := strings.TrimSpace(check.Nickname)
		if accountName == "" {
			accountName = strings.TrimSpace(session.Nickname())
		}
		if accountName == "" {
			accountName = "夸克用户"
		}
		stored := strings.TrimSpace(session.Header())
		if stored == "" {
			stored = cookie
		}
		return quarkValidated{cookie: stored, accountName: accountName}, nil
	case sources.QuarkSessionExpired:
		message := strings.TrimSpace(check.Message)
		if message == "" {
			message = sources.QuarkSessionExpiredMessage
		}
		return quarkValidated{}, &requestError{http.StatusUnprocessableEntity, errSourceAuthFailed, message}
	default:
		message := strings.TrimSpace(check.Message)
		if strings.Contains(message, "429") || strings.Contains(message, "频繁") ||
			strings.Contains(message, sources.QuarkRateLimitedMessage) {
			if message == "" {
				message = sources.QuarkRateLimitedMessage
			}
			return quarkValidated{}, &requestError{http.StatusTooManyRequests, errSourceRateLimited, message}
		}
		if message == "" {
			message = sources.QuarkAuthUnavailableMessage
		}
		return quarkValidated{}, &requestError{http.StatusBadGateway, errSourceUnreachable, message}
	}
}

// handleQuarkCookie accepts a Cookie obtained by the phone's one-tap login /
// in-app WebView and makes it usable by the headless server.
func (s *Server) handleQuarkCookie(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	if !lib.Writable() {
		writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式：不能登录来源")
		return
	}
	var body struct {
		Cookie   string `json:"cookie"`
		SourceID string `json:"source_id"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	cookie := strings.TrimSpace(body.Cookie)
	if cookie == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "cookie 不能为空")
		return
	}
	sourceID := strings.TrimSpace(body.SourceID)
	var existing library.Source
	isUpdate := false
	if sourceID != "" {
		source, found, err := s.lookupSource(r.Context(), sourceID)
		if err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "读取来源失败")
			return
		}
		if !found || source.Kind != sources.KindQuark {
			writeError(w, r, http.StatusNotFound, errSourceNotFound, "来源不存在")
			return
		}
		existing = source
		isUpdate = true
	} else {
		s.sourceMu.Lock()
		id, err := s.nextSourceIDLocked(r.Context())
		s.sourceMu.Unlock()
		if err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "生成来源 ID 失败")
			return
		}
		sourceID = id
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	validated, reqErr := s.validateQuarkCookie(ctx, cookie)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	if isUpdate {
		existing.QuarkAccountName = validated.accountName
		s.sourceMu.Lock()
		oldCookie, hadOldCookie, _ := s.creds.QuarkCookie(sourceID)
		if err := s.creds.SetQuarkCookie(sourceID, validated.cookie); err != nil {
			s.sourceMu.Unlock()
			writeError(w, r, http.StatusInternalServerError, errInternal, "保存登录凭据失败")
			return
		}
		if err := lib.UpsertSource(ctx, existing); err != nil {
			if hadOldCookie {
				_ = s.creds.SetQuarkCookie(sourceID, oldCookie)
			} else {
				_ = s.creds.DeleteQuarkCookie(sourceID)
			}
			s.sourceMu.Unlock()
			s.logger.Error("update quark source", "error", err)
			writeError(w, r, http.StatusInternalServerError, errInternal, "保存来源失败")
			return
		}
		s.sourceMu.Unlock()
		s.manager.Invalidate(sourceID)
		writeJSON(w, r, http.StatusOK, map[string]any{
			"source_id":    sourceID,
			"account_name": validated.accountName,
			"status":       "updated",
		})
		return
	}
	now := time.Now().UTC()
	s.qrMu.Lock()
	s.cleanupQRSessionsLocked(now)
	sessionID := s.nextQRSessionIDLocked(now)
	s.qrSessions[sessionID] = &quarkQRSession{
		id:          sessionID,
		sourceID:    sourceID,
		cookie:      validated.cookie,
		accountName: validated.accountName,
		phase:       "scanned",
		message:     "已确认登录，请选择文件夹",
		createdAt:   now,
		expiresAt:   now.Add(quarkQRSessionTTL),
	}
	s.qrMu.Unlock()
	writeJSON(w, r, http.StatusOK, map[string]any{
		"session_id":   sessionID,
		"source_id":    sourceID,
		"account_name": validated.accountName,
		"status":       "confirmed",
	})
}

// --- Quark folders ----------------------------------------------------

type quarkAccess struct {
	cookie      string
	accountName string
	source      library.Source
	existing    bool
}

// resolveQuarkAccess finds credentials either from an existing quark source or
// from a QR session whose scanned phase returned the preallocated source id.
func (s *Server) resolveQuarkAccess(ctx context.Context, id string) (*quarkAccess, *requestError) {
	source, found, err := s.lookupSource(ctx, id)
	if err != nil {
		return nil, &requestError{http.StatusInternalServerError, errInternal, "读取来源失败"}
	}
	if found {
		if source.Kind != sources.KindQuark {
			return nil, &requestError{http.StatusNotFound, errSourceNotFound, "来源不存在"}
		}
		cookie, ok, err := s.creds.QuarkCookie(id)
		if err != nil {
			return nil, &requestError{http.StatusInternalServerError, errInternal, "读取登录凭据失败"}
		}
		if !ok || strings.TrimSpace(cookie) == "" {
			return nil, &requestError{http.StatusUnprocessableEntity, errSourceAuthFailed, "没有登录凭据，请先重新登录"}
		}
		return &quarkAccess{cookie: cookie, source: source, existing: true}, nil
	}
	s.qrMu.Lock()
	s.cleanupQRSessionsLocked(time.Now().UTC())
	chosenCookie := ""
	chosenAccount := ""
	chosenAt := time.Time{}
	hadSession := false
	for _, session := range s.qrSessions {
		if session.sourceID != id {
			continue
		}
		hadSession = true
		session.mu.Lock()
		scanned := session.phase == "scanned" && strings.TrimSpace(session.cookie) != ""
		created := session.createdAt
		cookie := session.cookie
		accountName := session.accountName
		session.mu.Unlock()
		if scanned && (chosenCookie == "" || created.After(chosenAt)) {
			chosenCookie = cookie
			chosenAccount = accountName
			chosenAt = created
		}
	}
	s.qrMu.Unlock()
	if chosenCookie != "" {
		return &quarkAccess{cookie: chosenCookie, accountName: chosenAccount, existing: false}, nil
	}
	if hadSession {
		return nil, &requestError{http.StatusNotFound, errSessionNotFound, "扫码会话不存在或已过期"}
	}
	return nil, &requestError{http.StatusNotFound, errSourceNotFound, "来源不存在"}
}

func (s *Server) writeQuarkError(w http.ResponseWriter, r *http.Request, ctx context.Context, err error) {
	if isTimeoutError(ctx, err) {
		writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "夸克请求超时")
		return
	}
	switch sources.KindOf(err) {
	case sources.KindAuth:
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, err.Error())
	case sources.KindRateLimited:
		writeError(w, r, http.StatusTooManyRequests, errSourceRateLimited, err.Error())
	case sources.KindNetwork:
		writeError(w, r, http.StatusBadGateway, errSourceUnreachable, err.Error())
	case sources.KindParse:
		writeError(w, r, http.StatusBadGateway, errUpstream, err.Error())
	default:
		writeError(w, r, http.StatusBadGateway, errUpstream, err.Error())
	}
}

func (s *Server) handleQuarkFolders(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	access, reqErr := s.resolveQuarkAccess(r.Context(), id)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	parentFID := strings.TrimSpace(r.URL.Query().Get("parent_fid"))
	if parentFID == "" {
		parentFID = "0"
	}
	session := sources.NewQuarkSession(sources.ParseQuarkCookie(access.cookie))
	if session.IsEmpty() {
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, "夸克登录凭据不可用，请重新登录")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	listing, err := s.quark.ListFolder(ctx, parentFID, session)
	if err != nil {
		s.writeQuarkError(w, r, ctx, err)
		return
	}
	if !listing.Complete {
		message := "文件夹未加载完整，请重试"
		if strings.TrimSpace(listing.IncompleteReason) != "" {
			message += "：" + listing.IncompleteReason
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, message)
		return
	}
	type folderJSON struct {
		FID  string `json:"fid"`
		Name string `json:"name"`
	}
	folders := make([]folderJSON, 0, len(listing.Items))
	for _, item := range listing.Items {
		if item.IsFolder && item.ID != "" && item.ID != parentFID {
			folders = append(folders, folderJSON{FID: item.ID, Name: item.Name})
		}
	}
	sort.SliceStable(folders, func(i, j int) bool { return folders[i].Name < folders[j].Name })
	writeJSON(w, r, http.StatusOK, map[string]any{
		"parent_fid": parentFID,
		"folders":    folders,
	})
}

func (s *Server) handleSaveQuarkFolder(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	var body struct {
		FolderFID  string `json:"folder_fid"`
		FolderPath string `json:"folder_path"`
		Name       string `json:"name"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	folderFID := strings.TrimSpace(body.FolderFID)
	if folderFID == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "folder_fid 不能为空")
		return
	}
	access, reqErr := s.resolveQuarkAccess(r.Context(), id)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	session := sources.NewQuarkSession(sources.ParseQuarkCookie(access.cookie))
	if session.IsEmpty() {
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, "夸克登录凭据不可用，请重新登录")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
	defer cancel()
	listing, err := s.quark.ListFolder(ctx, folderFID, session)
	if err != nil {
		s.writeQuarkError(w, r, ctx, err)
		return
	}
	if !listing.Complete {
		message := "文件夹未加载完整，请重试"
		if strings.TrimSpace(listing.IncompleteReason) != "" {
			message += "：" + listing.IncompleteReason
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, message)
		return
	}
	folderPath := strings.TrimSpace(body.FolderPath)
	if folderPath == "" {
		folderPath = folderFID
	}
	accountName := strings.TrimSpace(access.accountName)
	if accountName == "" {
		accountName = session.Nickname()
	}
	if strings.TrimSpace(accountName) == "" {
		accountName = "夸克用户"
	}
	created := !access.existing
	var source library.Source
	if access.existing {
		source = access.source
		source.QuarkFolderFID = folderFID
		source.QuarkFolderPath = folderPath
		if name := strings.TrimSpace(body.Name); name != "" {
			source.Name = name
		}
		source.QuarkAccountName = accountName
		source.SyncStatus = "未同步"
	} else {
		source = library.Source{
			ID:               id,
			Name:             strings.TrimSpace(body.Name),
			Kind:             sources.KindQuark,
			QuarkFolderFID:   folderFID,
			QuarkFolderPath:  folderPath,
			QuarkAccountName: accountName,
			SyncStatus:       "未同步",
			TrackCount:       0,
		}
		if source.Name == "" {
			source.Name = "夸克网盘"
		}
	}
	s.sourceMu.Lock()
	defer s.sourceMu.Unlock()
	if err := s.creds.SetQuarkCookie(id, access.cookie); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存登录凭据失败")
		return
	}
	if err := lib.UpsertSource(ctx, source); err != nil {
		if created {
			_ = s.creds.DeleteQuarkCookie(id)
		}
		s.logger.Error("save quark source", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存来源失败")
		return
	}
	s.manager.Invalidate(id)
	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	writeJSON(w, r, status, sourceJSONOf(source))
}
