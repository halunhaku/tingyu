package server

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/enrich"
	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/metadata"
)

const aiAPIKeySecretKey = "tingyu_ai_api_key"

type storedAISettingsJSON struct {
	Enabled bool   `json:"isEnabled"`
	Preset  string `json:"preset"`
	BaseURL string `json:"baseUrl"`
	Model   string `json:"model"`
}

type aiSettingsJSON struct {
	Enabled   bool   `json:"enabled"`
	Preset    string `json:"preset"`
	BaseURL   string `json:"base_url"`
	Model     string `json:"model"`
	HasAPIKey bool   `json:"has_api_key"`
}

func maskedAISettings(settings metadata.AISettings) aiSettingsJSON {
	return aiSettingsJSON{
		Enabled:   settings.Enabled,
		Preset:    settings.Preset,
		BaseURL:   settings.BaseURL,
		Model:     settings.Model,
		HasAPIKey: strings.TrimSpace(settings.APIKey) != "",
	}
}

func (s *Server) settingsPath() string {
	return filepath.Join(s.dataDir, "server-settings.json")
}

// loadAISettings returns the stored configuration with the API key read from
// the encrypted secret store. A missing file yields metadata.DefaultAISettings.
func (s *Server) loadAISettings() metadata.AISettings {
	settings := metadata.DefaultAISettings()
	if data, err := os.ReadFile(s.settingsPath()); err == nil && len(strings.TrimSpace(string(data))) > 0 {
		if parsed, parseErr := metadata.ParseAISettings(string(data)); parseErr == nil {
			settings = parsed
		} else {
			s.logger.Warn("read ai settings", "error", parseErr)
		}
	} else if err != nil && !os.IsNotExist(err) {
		s.logger.Warn("read ai settings", "error", err)
	}
	if s.secret != nil {
		if raw, found, err := s.secret.Get(aiAPIKeySecretKey); err != nil {
			s.logger.Warn("read ai api key", "error", err)
		} else if found {
			settings.APIKey = strings.TrimSpace(string(raw))
		}
	}
	return settings
}

func (s *Server) saveAISettings(settings metadata.AISettings) error {
	payload, err := json.MarshalIndent(storedAISettingsJSON{
		Enabled: settings.Enabled,
		Preset:  settings.Preset,
		BaseURL: settings.BaseURL,
		Model:   settings.Model,
	}, "", "  ")
	if err != nil {
		return err
	}
	payload = append(payload, '\n')
	if err := atomicWriteFile(s.settingsPath(), payload, 0o600); err != nil {
		return err
	}
	key := strings.TrimSpace(settings.APIKey)
	if key == "" {
		return s.secret.Delete(aiAPIKeySecretKey)
	}
	return s.secret.Set(aiAPIKeySecretKey, []byte(key))
}

func atomicWriteFile(path string, data []byte, mode os.FileMode) error {
	dir := filepath.Dir(path)
	tmp, err := os.CreateTemp(dir, "."+filepath.Base(path)+".tmp-*")
	if err != nil {
		return err
	}
	name := tmp.Name()
	renamed := false
	defer func() {
		if !renamed {
			_ = os.Remove(name)
		}
	}()
	if err := tmp.Chmod(mode); err != nil {
		_ = tmp.Close()
		return err
	}
	if _, err := tmp.Write(data); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(name, path); err != nil {
		return err
	}
	renamed = true
	if directory, err := os.Open(dir); err == nil {
		_ = directory.Sync()
		_ = directory.Close()
	}
	return nil
}

func (s *Server) currentAISettings() metadata.AISettings {
	s.settingsMu.Lock()
	defer s.settingsMu.Unlock()
	return s.loadAISettings()
}

func (s *Server) handleGetAISettings(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, r, http.StatusOK, maskedAISettings(s.currentAISettings()))
}

func (s *Server) handlePutAISettings(w http.ResponseWriter, r *http.Request) {
	if s.lib != nil && !s.lib.Writable() {
		writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式：不能修改 AI 配置")
		return
	}
	var body struct {
		Enabled *bool   `json:"enabled"`
		Preset  *string `json:"preset"`
		BaseURL *string `json:"base_url"`
		Model   *string `json:"model"`
		APIKey  *string `json:"api_key"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	s.settingsMu.Lock()
	defer s.settingsMu.Unlock()
	next := s.loadAISettings()
	if body.Enabled != nil {
		next.Enabled = *body.Enabled
	}
	if body.Preset != nil {
		if preset := strings.TrimSpace(*body.Preset); preset != "" {
			next.Preset = preset
		}
	}
	if body.BaseURL != nil {
		next.BaseURL = strings.TrimSpace(*body.BaseURL)
	}
	if body.Model != nil {
		next.Model = strings.TrimSpace(*body.Model)
	}
	if body.APIKey != nil {
		next.APIKey = strings.TrimSpace(*body.APIKey)
	}
	if next.Preset == "" {
		next.Preset = metadata.DefaultAISettings().Preset
	}
	if err := metadata.ValidateAISettings(next); err != nil {
		writeError(w, r, http.StatusBadRequest, errValidation, err.Error())
		return
	}
	if err := s.saveAISettings(next); err != nil {
		s.logger.Error("save ai settings", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存 AI 配置失败")
		return
	}
	if next.Ready() {
		s.enricher.SetAI(metadata.NewAIClient(next, s.aiHTTP))
	} else {
		s.enricher.SetAI(nil)
	}
	writeJSON(w, r, http.StatusOK, maskedAISettings(next))
}

type aiSuggestionJSON struct {
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album"`
}

type enrichFieldsJSON struct {
	Title        string `json:"title"`
	Artist       string `json:"artist"`
	Album        string `json:"album"`
	Lyrics       string `json:"lyrics"`
	CoverArtPath string `json:"cover_art_path"`
	CoverArtURL  string `json:"cover_art_url"`
	DurationMs   int64  `json:"duration_ms"`
}

type enrichResultJSON struct {
	TrackID string           `json:"track_id"`
	Title   string           `json:"title"`
	Changed bool             `json:"changed"`
	Offline bool             `json:"offline"`
	Skipped bool             `json:"skipped"`
	Sources []string         `json:"sources"`
	Fields  enrichFieldsJSON `json:"fields"`
	Message string           `json:"message"`
}

func enrichResultJSONOf(result enrich.Result) enrichResultJSON {
	sources := result.Sources
	if sources == nil {
		sources = []string{}
	}
	message := ""
	if result.Err != nil {
		message = metadata.AIErrorMessage(result.Err)
	}
	return enrichResultJSON{
		TrackID: result.TrackID,
		Title:   result.Title,
		Changed: result.Changed,
		Offline: result.Offline,
		Skipped: result.Skipped,
		Sources: sources,
		Fields: enrichFieldsJSON{
			Title:        result.Fields.Title,
			Artist:       result.Fields.Artist,
			Album:        result.Fields.Album,
			Lyrics:       result.Fields.Lyrics,
			CoverArtPath: result.Fields.CoverArtPath,
			CoverArtURL:  result.Fields.CoverArtURL,
			DurationMs:   durationMs(result.Fields.Duration),
		},
		Message: message,
	}
}

func isTimeoutError(ctx context.Context, err error) bool {
	if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, os.ErrDeadlineExceeded) {
		return true
	}
	if ctx != nil && ctx.Err() == context.DeadlineExceeded {
		return true
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		return true
	}
	return false
}

func (s *Server) handleEnrichAI(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Apply *bool `json:"apply"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	apply := true
	if body.Apply != nil {
		apply = *body.Apply
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	if apply && !lib.Writable() {
		writeError(w, r, http.StatusForbidden, errReadOnly, "只读模式：不能写回曲库")
		return
	}
	settings := s.currentAISettings()
	if !settings.Ready() || metadata.ValidateAISettings(settings) != nil {
		writeError(w, r, http.StatusUnprocessableEntity, errAINotConfigured, "AI 配置未启用或缺少接口地址/模型")
		return
	}
	client := metadata.NewAIClient(settings, s.aiHTTP)
	if client == nil {
		writeError(w, r, http.StatusUnprocessableEntity, errAINotConfigured, "AI 配置不可用")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
	defer cancel()
	input := strings.Join([]string{track.Title, track.Artist, track.Album}, " | ")
	hits, err := client.CleanFilenames(ctx, []metadata.AIInput{{ID: "1", Filename: input}})
	if err != nil {
		if isTimeoutError(ctx, err) {
			writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "AI 识别超时")
			return
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, "AI 识别失败："+metadata.AIErrorMessage(err))
		return
	}
	if isTimeoutError(ctx, nil) {
		writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "AI 识别超时")
		return
	}
	hit, ok := hits["1"]
	if !ok || strings.TrimSpace(hit.Title) == "" {
		writeError(w, r, http.StatusUnprocessableEntity, errAINotRecognized, "AI 未能识别出该曲目")
		return
	}
	suggestion := aiSuggestionJSON{
		Title:  strings.TrimSpace(hit.Title),
		Artist: strings.TrimSpace(hit.Artist),
		Album:  strings.TrimSpace(hit.Album),
	}
	if !apply {
		writeJSON(w, r, http.StatusOK, map[string]any{
			"track_id":   id,
			"suggestion": suggestion,
			"applied":    false,
			"result":     nil,
		})
		return
	}
	outcome := s.enrichSvc.EnrichRecognized(ctx, track, metadata.AIResult{
		Title:  suggestion.Title,
		Artist: suggestion.Artist,
		Album:  suggestion.Album,
	})
	if outcome.Err != nil {
		if isTimeoutError(ctx, outcome.Err) {
			writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "AI 补全超时")
			return
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, metadata.AIErrorMessage(outcome.Err))
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track_id":   id,
		"suggestion": suggestion,
		"applied":    true,
		"result":     enrichResultJSONOf(outcome),
	})
}

type aiBatchResultJSON struct {
	Total        int    `json:"total"`
	Recognized   int    `json:"recognized"`
	Unrecognized int    `json:"unrecognized"`
	Applied      int    `json:"applied"`
	Changed      int    `json:"changed"`
	Failed       int    `json:"failed"`
	Lyrics       int    `json:"lyrics"`
	Covers       int    `json:"covers"`
	Message      string `json:"message"`
}

func (s *Server) handleEnrichAIBatch(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		TagsOnly bool `json:"tags_only"`
		Limit    int  `json:"limit"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	if body.Limit < 0 {
		writeError(w, r, http.StatusBadRequest, errValidation, "limit 不能为负数")
		return
	}
	settings := s.currentAISettings()
	if !settings.Ready() || metadata.ValidateAISettings(settings) != nil {
		writeError(w, r, http.StatusUnprocessableEntity, errAINotConfigured, "AI 配置未启用或缺少接口地址/模型")
		return
	}
	rec, reqErr := s.jobs.create("ai_enrich_batch", &requestError{
		http.StatusConflict, errJobConflict, "已有 AI 批量补全任务在运行",
	})
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	snapshot := s.jobs.snapshot(rec)
	writeJSON(w, r, http.StatusAccepted, map[string]any{"job": snapshot})
	s.jobs.spawn(func() {
		s.runAIBatchJob(rec, body.TagsOnly, body.Limit, settings)
	})
}

func (s *Server) runAIBatchJob(rec *jobRecord, tagsOnly bool, limit int, settings metadata.AISettings) {
	if !s.jobs.markRunning(rec) {
		return
	}
	ctx := rec.ctx
	result := aiBatchResultJSON{}
	targets, err := s.lib.EnrichmentTargets(ctx, 0)
	if err != nil {
		result.Message = "读取待补全曲目失败"
		if ctx.Err() != nil {
			result.Message = "已停止；已写入的结果保留"
			s.jobs.finish(rec, jobCancelled, result, nil)
		} else {
			s.jobs.finish(rec, jobFailed, result, &jobErrorJSON{Code: errInternal, Message: result.Message})
		}
		return
	}
	tracks := make([]library.Track, 0, len(targets))
	for _, target := range targets {
		if tagsOnly && !target.NeedsTags {
			continue
		}
		if !target.NeedsTags && !target.NeedsCover && !target.NeedsLyrics {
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
	client := metadata.NewAIClient(settings, s.aiHTTP)
	if client == nil {
		result.Message = "AI 配置不可用"
		s.jobs.finish(rec, jobFailed, result, &jobErrorJSON{Code: errAINotConfigured, Message: result.Message})
		return
	}
	done := 0
	for start := 0; start < len(tracks); start += 8 {
		if ctx.Err() != nil {
			break
		}
		end := start + 8
		if end > len(tracks) {
			end = len(tracks)
		}
		batch := tracks[start:end]
		inputs := make([]metadata.AIInput, 0, len(batch))
		for _, track := range batch {
			inputs = append(inputs, metadata.AIInput{
				ID:       track.ID,
				Filename: strings.Join([]string{track.Title, track.Artist, track.Album}, " | "),
			})
		}
		s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
			p.Done = done
			p.Total = len(tracks)
			p.Current = fmt.Sprintf("正在识别第 %d–%d 首", start+1, end)
		})
		batchCtx, cancel := context.WithTimeout(ctx, 60*time.Second)
		hits, callErr := client.CleanFilenames(batchCtx, inputs)
		cancel()
		if ctx.Err() != nil {
			break
		}
		for _, track := range batch {
			if ctx.Err() != nil {
				break
			}
			s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
				p.Done = done
				p.Total = len(tracks)
				p.Current = track.Title
			})
			if callErr != nil {
				result.Failed++
				done++
				continue
			}
			hit, ok := hits[track.ID]
			if !ok || strings.TrimSpace(hit.Title) == "" {
				result.Unrecognized++
				done++
				continue
			}
			current, found, readErr := s.lib.Track(ctx, track.ID)
			if readErr != nil || !found {
				result.Failed++
				done++
				continue
			}
			if current.Title != track.Title || current.Artist != track.Artist || current.Album != track.Album {
				result.Failed++
				done++
				continue
			}
			result.Recognized++
			outcome := s.enrichSvc.EnrichRecognized(ctx, current, hit)
			if outcome.Err != nil {
				if ctx.Err() != nil {
					break
				}
				result.Failed++
			} else {
				result.Applied++
				if outcome.Changed {
					result.Changed++
				}
				if outcome.Fields.Lyrics != "" {
					result.Lyrics++
				}
				if outcome.Fields.CoverArtPath != "" {
					result.Covers++
				}
			}
			done++
		}
		s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
			p.Done = done
			p.Total = len(tracks)
			p.Current = ""
		})
	}
	if ctx.Err() != nil {
		result.Message = "已停止；已写入的结果保留"
		s.jobs.finish(rec, jobCancelled, result, nil)
		return
	}
	result.Message = fmt.Sprintf("批量 AI 补全完成：识别 %d / %d 首，写入 %d 首",
		result.Recognized, result.Total, result.Changed)
	s.jobs.finish(rec, jobSucceeded, result, nil)
}
