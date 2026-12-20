package server

import (
	"embed"
	"io/fs"
	"net/http"
	"path"
	"strconv"
	"strings"
)

// The Web admin UI and mini player are plain static files with no build step.
// They are embedded into the server binary and served from /.
//
//go:embed web/*
var webAssets embed.FS

var webRoot fs.FS

func init() {
	sub, err := fs.Sub(webAssets, "web")
	if err != nil {
		panic("server: embed web assets: " + err.Error())
	}
	webRoot = sub
}

// handleWeb serves the embedded Web UI shell. Unknown /api paths never fall
// back to the shell: they get the unified JSON 404 envelope instead.
func (s *Server) handleWeb(w http.ResponseWriter, r *http.Request) {
	p := r.URL.Path
	if p == "/api" || strings.HasPrefix(p, "/api/") {
		writeError(w, r, http.StatusNotFound, errNotFound, "接口不存在")
		return
	}
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.Header().Set("Allow", "GET, HEAD")
		writeError(w, r, http.StatusMethodNotAllowed, errMethodNotAllowed, "方法不支持")
		return
	}

	name := ""
	switch p {
	case "/", "/index.html":
		name = "index.html"
	case "/style.css":
		name = "style.css"
	case "/app.js":
		name = "app.js"
	case "/favicon.svg":
		name = "favicon.svg"
	default:
		if strings.HasPrefix(p, "/assets/") {
			candidate := strings.TrimPrefix(p, "/assets/")
			if isSafeWebAssetName(candidate) {
				name = candidate
			}
		}
	}
	if name == "" {
		writeError(w, r, http.StatusNotFound, errNotFound, "页面不存在")
		return
	}
	data, err := fs.ReadFile(webRoot, name)
	if err != nil {
		writeError(w, r, http.StatusNotFound, errNotFound, "页面不存在")
		return
	}

	w.Header().Set("Content-Type", webContentType(name))
	w.Header().Set("Content-Length", strconv.Itoa(len(data)))
	// The files ship inside the binary; use no-cache so upgrades take effect
	// immediately without a stale shell pointing at old API assumptions.
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' http: https: data:; media-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self'; frame-ancestors 'none'")
	w.Header().Set("Referrer-Policy", "no-referrer")
	w.Header().Set("X-Frame-Options", "DENY")
	w.WriteHeader(http.StatusOK)
	if r.Method != http.MethodHead {
		_, _ = w.Write(data)
	}
}

// isSafeWebAssetName accepts a single clean file name under the embedded web
// directory, rejecting path separators, traversal and encoded characters.
func isSafeWebAssetName(name string) bool {
	if name == "" || name == "." || name == ".." || len(name) > 64 {
		return false
	}
	for i := 0; i < len(name); i++ {
		c := name[i]
		switch {
		case c >= 'a' && c <= 'z',
			c >= 'A' && c <= 'Z',
			c >= '0' && c <= '9',
			c == '.', c == '_', c == '-':
		default:
			return false
		}
	}
	return !strings.Contains(name, "..")
}

func webContentType(name string) string {
	switch strings.ToLower(path.Ext(name)) {
	case ".html":
		return "text/html; charset=utf-8"
	case ".css":
		return "text/css; charset=utf-8"
	case ".js":
		return "text/javascript; charset=utf-8"
	case ".svg":
		return "image/svg+xml"
	case ".png":
		return "image/png"
	case ".ico":
		return "image/x-icon"
	default:
		return "application/octet-stream"
	}
}

// isStaticWebPath reports whether r is an unauthenticated, read-only request
// for the embedded UI shell. The shell contains no library data or secrets.
func isStaticWebPath(r *http.Request) bool {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		return false
	}
	escaped := r.URL.EscapedPath()
	switch escaped {
	case "/", "/index.html", "/style.css", "/app.js", "/favicon.svg":
		return true
	}
	if strings.HasPrefix(escaped, "/assets/") {
		return isSafeWebAssetName(strings.TrimPrefix(escaped, "/assets/"))
	}
	return false
}
