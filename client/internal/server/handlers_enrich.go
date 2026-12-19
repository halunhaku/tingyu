package server

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
)

// handleEnrichTrack runs the no-AI multi-source match (QQ 音乐 / 网易云 / 酷狗 /
// iTunes / LRCLIB) for one track and writes whatever it found back to the
// library. Optional title/artist/album overrides let the UI search with the
// names currently typed in the edit dialog before they are saved.
func (s *Server) handleEnrichTrack(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Title  *string `json:"title"`
		Artist *string `json:"artist"`
		Album  *string `json:"album"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		s.logger.Error("enrich track lookup", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	if s.enrichSvc == nil {
		writeError(w, r, http.StatusServiceUnavailable, errLibraryUnavailable, "补全服务不可用")
		return
	}
	if body.Title != nil {
		track.Title = strings.TrimSpace(*body.Title)
	}
	if body.Artist != nil {
		track.Artist = strings.TrimSpace(*body.Artist)
	}
	if body.Album != nil {
		track.Album = strings.TrimSpace(*body.Album)
	}
	ctx, cancel := context.WithTimeout(r.Context(), 60*time.Second)
	defer cancel()
	outcome := s.enrichSvc.EnrichTrack(ctx, track)
	if outcome.Err != nil {
		if isTimeoutError(ctx, outcome.Err) || errors.Is(outcome.Err, context.DeadlineExceeded) {
			writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "多源匹配超时")
			return
		}
		if errors.Is(outcome.Err, context.Canceled) {
			writeError(w, r, http.StatusBadGateway, errUpstream, "多源匹配已取消")
			return
		}
		s.logger.Error("enrich track", "id", id, "error", outcome.Err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "多源匹配失败："+metadata.AIErrorMessage(outcome.Err))
		return
	}
	updated, ok, reloadErr := lib.Track(r.Context(), id)
	if reloadErr != nil {
		s.logger.Error("enrich track reload", "error", reloadErr)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !ok {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track":  trackJSONOf(updated, true),
		"result": enrichResultJSONOf(outcome),
	})
}

type enrichBatchResultJSON struct {
	Total     int    `json:"total"`
	Attempted int    `json:"attempted"`
	Changed   int    `json:"changed"`
	Covers    int    `json:"covers"`
	Lyrics    int    `json:"lyrics"`
	Skipped   int    `json:"skipped"`
	Failed    int    `json:"failed"`
	Offline   int    `json:"offline"`
	Message   string `json:"message"`
}

func (s *Server) handleEnrichBatch(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Limit    int    `json:"limit"`
		SourceID string `json:"source_id"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	if body.Limit < 0 {
		writeError(w, r, http.StatusBadRequest, errValidation, "limit 不能为负数")
		return
	}
	if s.enrichSvc == nil {
		writeError(w, r, http.StatusServiceUnavailable, errLibraryUnavailable, "补全服务不可用")
		return
	}
	rec, reqErr := s.jobs.create("enrich_batch", &requestError{
		http.StatusConflict, errJobConflict, "已有批量补全任务在运行",
	})
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	snapshot := s.jobs.snapshot(rec)
	writeJSON(w, r, http.StatusAccepted, map[string]any{"job": snapshot})
	sourceID := strings.TrimSpace(body.SourceID)
	s.jobs.spawn(func() {
		s.runEnrichBatchJob(rec, sourceID, body.Limit)
	})
}

func (s *Server) runEnrichBatchJob(rec *jobRecord, sourceID string, limit int) {
	if !s.jobs.markRunning(rec) {
		return
	}
	ctx := rec.ctx
	result := enrichBatchResultJSON{}
	if s.enrichSvc == nil || s.lib == nil {
		result.Message = "补全服务不可用"
		s.jobs.finish(rec, jobFailed, result, &jobErrorJSON{Code: errInternal, Message: result.Message})
		return
	}
	targets, err := s.lib.EnrichmentTargets(ctx, 0)
	if err != nil {
		if ctx.Err() != nil {
			result.Message = "已停止；已写入的结果保留"
			s.jobs.finish(rec, jobCancelled, result, nil)
			return
		}
		s.logger.Error("enrich batch targets", "error", err)
		result.Message = "读取待补全曲目失败"
		s.jobs.finish(rec, jobFailed, result, &jobErrorJSON{Code: errInternal, Message: result.Message})
		return
	}
	tracks := make([]library.Track, 0, len(targets))
	for _, target := range targets {
		if sourceID != "" && target.Track.SourceID != sourceID {
			continue
		}
		tracks = append(tracks, target.Track)
	}
	if limit > 0 && len(tracks) > limit {
		tracks = tracks[:limit]
	}
	result.Total = len(tracks)
	s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
		p.Done = 0
		p.Total = len(tracks)
		p.Current = ""
	})
	done := 0
	for _, track := range tracks {
		if ctx.Err() != nil {
			break
		}
		s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
			p.Done = done
			p.Total = len(tracks)
			p.Current = track.Title
		})
		outcome := s.enrichSvc.EnrichTrack(ctx, track)
		if outcome.Err != nil && ctx.Err() != nil {
			break
		}
		result.Attempted++
		switch {
		case outcome.Err != nil:
			result.Failed++
		default:
			if outcome.Changed {
				result.Changed++
				if outcome.Fields.CoverArtPath != "" {
					result.Covers++
				}
				if outcome.Fields.Lyrics != "" {
					result.Lyrics++
				}
			}
			if outcome.Offline {
				result.Offline++
			} else if !outcome.Changed {
				result.Skipped++
			}
		}
		done++
		s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
			p.Done = done
			p.Total = len(tracks)
			p.Current = track.Title
		})
	}
	s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
		p.Done = done
		p.Total = len(tracks)
		p.Current = ""
	})
	if ctx.Err() != nil {
		result.Message = fmt.Sprintf("已停止：已处理 %d / %d 首，补全 %d 首（封面 %d / 歌词 %d）；已写入的结果保留",
			result.Attempted, result.Total, result.Changed, result.Covers, result.Lyrics)
		s.jobs.finish(rec, jobCancelled, result, nil)
		return
	}
	result.Message = fmt.Sprintf("共处理 %d 首，补全 %d 首（封面 %d / 歌词 %d）",
		result.Attempted, result.Changed, result.Covers, result.Lyrics)
	if result.Failed > 0 {
		result.Message += fmt.Sprintf("，失败 %d 首", result.Failed)
	}
	s.jobs.finish(rec, jobSucceeded, result, nil)
}

// handlePatchTrack is the manual metadata editor: the supplied fields overwrite
// the row directly (including non-empty values), unlike ApplyEnrichment's
// minimal-write rule.
func (s *Server) handlePatchTrack(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Title       *string `json:"title"`
		Artist      *string `json:"artist"`
		Album       *string `json:"album"`
		CoverArtURL *string `json:"cover_art_url"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	if body.Title != nil && strings.TrimSpace(*body.Title) == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "歌名不能为空")
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Track(r.Context(), id); err != nil {
		s.logger.Error("patch track lookup", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	_, err := lib.UpdateTrackMetadata(r.Context(), id, library.TrackMetadataPatch{
		Title:       body.Title,
		Artist:      body.Artist,
		Album:       body.Album,
		CoverArtURL: body.CoverArtURL,
	})
	if err != nil {
		if errors.Is(err, library.ErrEmptyTitle) {
			writeError(w, r, http.StatusBadRequest, errValidation, "歌名不能为空")
			return
		}
		s.logger.Error("patch track metadata", "id", id, "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存歌曲信息失败")
		return
	}
	updated, found, err := lib.Track(r.Context(), id)
	if err != nil || !found {
		if err != nil {
			s.logger.Error("patch track reload", "error", err)
		}
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	writeJSON(w, r, http.StatusOK, trackJSONOf(updated, true))
}
