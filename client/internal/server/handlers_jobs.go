package server

import (
	"context"
	"fmt"
	"net/http"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/scan"
	"github.com/halunhaku/tingyu/client/internal/sources"
)

type sourceScanResultJSON struct {
	SourceID         string `json:"source_id"`
	SourceName       string `json:"source_name"`
	Status           string `json:"status"`
	Scanned          int    `json:"scanned"`
	Skipped          int    `json:"skipped"`
	Cancelled        bool   `json:"cancelled"`
	Truncated        bool   `json:"truncated"`
	TruncationReason string `json:"truncation_reason"`
	Authoritative    bool   `json:"authoritative"`
	Added            int    `json:"added"`
	Updated          int    `json:"updated"`
	Removed          int    `json:"removed"`
	TrackCount       int64  `json:"track_count"`
	NeedLogin        bool   `json:"need_login"`
	Message          string `json:"message"`
}

func localScanStatus(result scan.Result, merge library.MergeResult, reason string) string {
	converted := sources.ScanResult{
		Tracks:           result.Tracks,
		Cancelled:        result.Cancelled,
		Truncated:        result.Truncated,
		TruncationReason: reason,
	}
	if result.Authoritative() || result.Cancelled || result.Truncated {
		return sources.SyncStatus(converted, merge)
	}
	skipped := result.UnreadableFiles + result.UnreadableDirs
	return fmt.Sprintf("部分同步（跳过 %d 项；保留未扫描曲目；新增 %d / 更新 %d）",
		skipped, merge.Added, merge.Updated)
}

func (s *Server) handleScanSource(w http.ResponseWriter, r *http.Request) {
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
	rec, reqErr := s.jobs.create("scan", &requestError{
		http.StatusConflict, errScanInProgress, "已有扫描或同步任务在进行",
	})
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	s.jobs.setSource(rec, id)
	snapshot := s.jobs.snapshot(rec)
	writeJSON(w, r, http.StatusAccepted, map[string]any{"job": snapshot})
	s.jobs.spawn(func() {
		s.runScanJob(rec, []library.Source{source})
	})
}

func (s *Server) handleScanAll(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	rec, reqErr := s.jobs.create("scan", &requestError{
		http.StatusConflict, errScanInProgress, "已有扫描或同步任务在进行",
	})
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	snapshot := s.jobs.snapshot(rec)
	writeJSON(w, r, http.StatusAccepted, map[string]any{"job": snapshot})
	s.jobs.spawn(func() {
		s.runScanJob(rec, nil)
	})
}

func (s *Server) runScanJob(rec *jobRecord, fixedSources []library.Source) {
	if !s.jobs.markRunning(rec) {
		return
	}
	ctx := rec.ctx
	var list []library.Source
	if fixedSources != nil {
		list = fixedSources
	} else {
		sourcesList, err := s.lib.Sources(ctx)
		if err != nil {
			if ctx.Err() != nil {
				s.jobs.finish(rec, jobCancelled, struct {
					Sources []sourceScanResultJSON `json:"sources"`
				}{Sources: []sourceScanResultJSON{}}, nil)
			} else {
				s.jobs.finish(rec, jobFailed, struct {
					Sources []sourceScanResultJSON `json:"sources"`
				}{Sources: []sourceScanResultJSON{}}, &jobErrorJSON{Code: errInternal, Message: "读取来源失败"})
			}
			return
		}
		list = sourcesList
	}
	results := make([]sourceScanResultJSON, 0, len(list))
	failed := false
	var firstErr error
	for _, source := range list {
		if ctx.Err() != nil {
			break
		}
		result, err := s.scanOneSource(rec, source)
		results = append(results, result)
		if err != nil {
			failed = true
			if firstErr == nil {
				firstErr = err
			}
		}
	}
	resultObject := struct {
		Sources []sourceScanResultJSON `json:"sources"`
	}{Sources: results}
	if ctx.Err() != nil {
		s.jobs.finish(rec, jobCancelled, resultObject, nil)
		return
	}
	if failed {
		message := "扫描失败"
		if firstErr != nil && firstErr.Error() != "" {
			message = firstErr.Error()
		}
		s.jobs.finish(rec, jobFailed, resultObject, &jobErrorJSON{Code: errScanFailed, Message: message})
		return
	}
	s.jobs.finish(rec, jobSucceeded, resultObject, nil)
}

func (s *Server) scanOneSource(rec *jobRecord, source library.Source) (sourceScanResultJSON, error) {
	// Per-source mutex: a delete waits for an in-flight scan/merge to finish
	// before removing the source row, and a queued scan that was cancelled by
	// the delete observes ctx.Err and exits before touching the library.
	lock := s.sourceScanLock(source.ID)
	lock.Lock()
	defer lock.Unlock()
	if rec.ctx.Err() != nil {
		return sourceScanResultJSON{
			SourceID: source.ID, SourceName: source.Name, Status: "已取消", Cancelled: true,
		}, nil
	}
	if source.Kind == sources.KindLocal {
		return s.scanLocalSource(rec, source)
	}
	return s.scanRemoteSource(rec, source)
}

// scanMergeContext bounds the scan write phase. Normally it gets the full 30s
// detached from user cancellation (so a cancelled scan still persists what it
// found); during server shutdown it is cancelled after a 3s grace period so the
// merge ends before lib.Close().
func (s *Server) scanMergeContext(jobCtx context.Context) (context.Context, context.CancelFunc) {
	ctx, cancel := context.WithTimeout(context.WithoutCancel(jobCtx), 30*time.Second)
	stop := context.AfterFunc(s.ctx, func() {
		timer := time.NewTimer(3 * time.Second)
		defer timer.Stop()
		select {
		case <-timer.C:
			cancel()
		case <-ctx.Done():
		}
	})
	return ctx, func() {
		stop()
		cancel()
	}
}

func (s *Server) scanLocalSource(rec *jobRecord, source library.Source) (sourceScanResultJSON, error) {
	result := sourceScanResultJSON{SourceID: source.ID, SourceName: source.Name}
	known, err := s.lib.FileFacts(rec.ctx, source.ID)
	if err != nil {
		result.Status = "扫描失败"
		result.Message = err.Error()
		return result, err
	}
	scanned := scan.Scan(source.LocalFolderPath, scan.Options{
		CoversDir: s.coversDir,
		Known:     known,
		Progress: func(done, total int, path string) {
			s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
				p.Done = done
				p.Total = total
				p.Current = path
			})
		},
		Cancelled: func() bool { return rec.ctx.Err() != nil },
	})
	reason := ""
	if scanned.Truncated {
		reason = fmt.Sprintf("达到 %d 首上限", scan.MaxFiles)
	}
	mergeCtx, cancel := s.scanMergeContext(rec.ctx)
	defer cancel()
	authoritative := scanned.Authoritative() && rec.ctx.Err() == nil
	merge, err := s.lib.MergeScan(mergeCtx, source.ID, scanned.Tracks, authoritative)
	if err != nil {
		result.Scanned = len(scanned.Tracks)
		result.Cancelled = scanned.Cancelled
		result.Truncated = scanned.Truncated
		result.TruncationReason = reason
		result.Status = "扫描失败"
		result.Message = err.Error()
		return result, err
	}
	count, err := s.lib.CountSourceTracks(mergeCtx, source.ID)
	if err != nil {
		result.Scanned = len(scanned.Tracks)
		result.Cancelled = scanned.Cancelled
		result.Truncated = scanned.Truncated
		result.TruncationReason = reason
		result.Added = merge.Added
		result.Updated = merge.Updated
		result.Removed = merge.Removed
		result.Status = "扫描失败"
		result.Message = err.Error()
		return result, err
	}
	effective := scanned
	if rec.ctx.Err() != nil {
		effective.Cancelled = true
	}
	status := localScanStatus(effective, merge, reason)
	if err := s.lib.UpdateSourceSync(mergeCtx, source.ID, status, time.Now().UTC(), count); err != nil {
		s.logger.Warn("update source sync", "error", err)
	}
	cancelled := effective.Cancelled
	result.Status = status
	result.Scanned = len(scanned.Tracks)
	result.Skipped = 0
	result.Cancelled = cancelled
	result.Truncated = scanned.Truncated
	result.TruncationReason = reason
	result.Authoritative = authoritative && !cancelled
	result.Added = merge.Added
	result.Updated = merge.Updated
	result.Removed = merge.Removed
	result.TrackCount = count
	result.NeedLogin = false
	result.Message = ""
	return result, nil
}

func (s *Server) scanRemoteSource(rec *jobRecord, source library.Source) (sourceScanResultJSON, error) {
	result := sourceScanResultJSON{SourceID: source.ID, SourceName: source.Name}
	outcome, err := s.syncer.Sync(rec.ctx, source, func(done int, name string) {
		s.jobs.updateProgress(rec, func(p *jobProgressJSON) {
			p.Done = done
			p.Current = name
		})
	})
	result.Scanned = len(outcome.Scan.Tracks)
	result.Skipped = outcome.Scan.Skipped
	result.Cancelled = outcome.Scan.Cancelled || rec.ctx.Err() != nil
	result.Truncated = outcome.Scan.Truncated
	result.TruncationReason = outcome.Scan.TruncationReason
	result.Authoritative = err == nil && outcome.Scan.Authoritative()
	result.Added = outcome.Merge.Added
	result.Updated = outcome.Merge.Updated
	result.Removed = outcome.Merge.Removed
	result.TrackCount = outcome.Count
	result.NeedLogin = outcome.NeedLogin
	result.Status = outcome.Status
	if err != nil {
		result.Message = outcome.Message
		if result.Message == "" {
			result.Message = err.Error()
		}
		if result.Status == "" {
			result.Status = result.Message
		}
	} else {
		result.Message = ""
	}
	return result, err
}

func (s *Server) handleListJobs(w http.ResponseWriter, r *http.Request) {
	limit, offset, reqErr := parseLimitOffset(r, 50, 200)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	status := strings.TrimSpace(r.URL.Query().Get("status"))
	if status != "" {
		switch status {
		case jobQueued, jobRunning, jobSucceeded, jobFailed, jobCancelled:
		default:
			writeError(w, r, http.StatusBadRequest, errValidation, "status 参数无效")
			return
		}
	}
	jobType := strings.TrimSpace(r.URL.Query().Get("type"))
	if jobType != "" {
		switch jobType {
		case "scan", "ai_enrich_batch", "enrich_batch":
		default:
			writeError(w, r, http.StatusBadRequest, errValidation, "type 参数无效")
			return
		}
	}
	items, total := s.jobs.list(status, jobType, limit, offset)
	writeJSON(w, r, http.StatusOK, map[string]any{
		"items": items,
		"total": total,
	})
}

func (s *Server) handleGetJob(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	job, ok := s.jobs.get(id)
	if !ok {
		writeError(w, r, http.StatusNotFound, errJobNotFound, "任务不存在")
		return
	}
	writeJSON(w, r, http.StatusOK, job)
}

func (s *Server) handleCancelJob(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	job, reqErr := s.jobs.cancel(id)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	writeJSON(w, r, http.StatusAccepted, map[string]any{"job": job})
}
