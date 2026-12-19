package server

import (
	"crypto/subtle"
	"net/http"
	"strings"
	"time"
)

// applyCORS adds permissive CORS headers for local debugging and future web
// clients. Preflight requests are answered without authentication.
func (s *Server) middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS")
		w.Header().Set("Access-Control-Allow-Headers", "Authorization, Content-Type, Range, If-Range, If-None-Match")
		w.Header().Set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges, ETag, Content-Type")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}

		started := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		// Only the static UI shell is public; every API route keeps its strict
		// Bearer-token check below.
		if isStaticWebPath(r) {
			next.ServeHTTP(rec, r)
			s.logRequest(r, rec.status, started)
			return
		}
		if !s.authorized(r) {
			rec.Header().Set("WWW-Authenticate", "Bearer")
			writeError(rec, r, http.StatusUnauthorized, errUnauthorized, "未授权：缺少或无效的访问令牌")
			s.logRequest(r, rec.status, started)
			return
		}
		next.ServeHTTP(rec, r)
		s.logRequest(r, rec.status, started)
	})
}

func (s *Server) logRequest(r *http.Request, status int, started time.Time) {
	if s.logger == nil {
		return
	}
	// Never log the query string: it can carry ?token= or signed URLs.
	path := r.URL.EscapedPath()
	s.logger.Debug("http",
		"method", r.Method,
		"path", path,
		"status", status,
		"duration_ms", time.Since(started).Milliseconds(),
	)
}

// authorized checks the Bearer token, plus ?token= for stream/cover routes.
func (s *Server) authorized(r *http.Request) bool {
	escaped := r.URL.EscapedPath()
	if escaped == "/api/v1/health" && (r.Method == http.MethodGet || r.Method == http.MethodHead) {
		return true
	}
	if tokenFromHeader(r) != "" && tokenEqual(tokenFromHeader(r), s.cfg.AuthToken) {
		return true
	}
	if isMediaPath(escaped) {
		if token := r.URL.Query().Get("token"); token != "" && tokenEqual(token, s.cfg.AuthToken) {
			return true
		}
	}
	return false
}

func tokenFromHeader(r *http.Request) string {
	header := strings.TrimSpace(r.Header.Get("Authorization"))
	const prefix = "Bearer "
	if len(header) >= len(prefix) && strings.EqualFold(header[:len(prefix)], prefix) {
		return strings.TrimSpace(header[len(prefix):])
	}
	return ""
}

func tokenEqual(got, want string) bool {
	if got == "" || want == "" {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(got), []byte(want)) == 1
}

// isMediaPath reports whether escaped path is /api/v1/tracks/{id}/stream or
// /cover. The encoded track id stays one segment, so splitting the escaped
// path is safe.
func isMediaPath(escaped string) bool {
	parts := strings.Split(strings.TrimPrefix(escaped, "/"), "/")
	if len(parts) != 5 {
		return false
	}
	if parts[0] != "api" || parts[1] != "v1" || parts[2] != "tracks" || parts[3] == "" {
		return false
	}
	return parts[4] == "stream" || parts[4] == "cover"
}

type statusRecorder struct {
	http.ResponseWriter
	status int
	wrote  bool
}

func (r *statusRecorder) WriteHeader(code int) {
	if !r.wrote {
		r.status = code
		r.wrote = true
	}
	r.ResponseWriter.WriteHeader(code)
}

func (r *statusRecorder) Write(data []byte) (int, error) {
	if !r.wrote {
		r.wrote = true
		r.status = http.StatusOK
	}
	return r.ResponseWriter.Write(data)
}

func (r *statusRecorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

// methodHandler dispatches one path pattern to per-method handlers and returns
// the unified 405 error for unsupported methods.
type methodHandler map[string]http.HandlerFunc

func (m methodHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if handler, ok := m[r.Method]; ok {
		handler(w, r)
		return
	}
	allowed := make([]string, 0, len(m))
	for method := range m {
		allowed = append(allowed, method)
	}
	sortStrings(allowed)
	w.Header().Set("Allow", strings.Join(allowed, ", "))
	writeError(w, r, http.StatusMethodNotAllowed, errMethodNotAllowed, "方法不支持")
}

func sortStrings(values []string) {
	for i := 1; i < len(values); i++ {
		for j := i; j > 0 && values[j] < values[j-1]; j-- {
			values[j], values[j-1] = values[j-1], values[j]
		}
	}
}
