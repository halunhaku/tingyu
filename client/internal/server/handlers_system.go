package server

import (
	"net/http"
)

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, r, http.StatusOK, map[string]string{"status": "ok"})
}

func (s *Server) handleInfo(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	counts, err := lib.Counts(r.Context())
	if err != nil {
		s.logger.Error("info counts", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲库统计失败")
		return
	}
	version := s.cfg.Version
	if version == "" {
		version = "dev"
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"version": version,
		"counts": map[string]int{
			"tracks":    counts.Tracks,
			"albums":    counts.Albums,
			"artists":   counts.Artists,
			"playlists": counts.Playlists,
			"sources":   counts.Sources,
		},
		"active_jobs": s.jobs.activeCount(),
	})
}
