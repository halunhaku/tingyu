package server

import (
	"context"
	"fmt"
	"sort"
	"sync"
	"time"
)

// Job states.
const (
	jobQueued    = "queued"
	jobRunning   = "running"
	jobSucceeded = "succeeded"
	jobFailed    = "failed"
	jobCancelled = "cancelled"
)

type jobProgressJSON struct {
	Done    int    `json:"done"`
	Total   int    `json:"total"`
	Current string `json:"current"`
}

type jobErrorJSON struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

type jobJSON struct {
	ID         string          `json:"id"`
	Type       string          `json:"type"`
	Status     string          `json:"status"`
	CreatedAt  string          `json:"created_at"`
	StartedAt  *string         `json:"started_at"`
	FinishedAt *string         `json:"finished_at"`
	Progress   jobProgressJSON `json:"progress"`
	Result     any             `json:"result"`
	Error      *jobErrorJSON   `json:"error"`
}

// maxTerminalJobs bounds finished job records kept in memory for 7x24 runs;
// active (queued/running) jobs are never evicted.
const maxTerminalJobs = 200

type jobRecord struct {
	id         string
	jobType    string
	sourceID   string // scan jobs: the source being scanned, for delete/scan coordination
	status     string
	createdAt  time.Time
	startedAt  time.Time
	finishedAt time.Time
	progress   jobProgressJSON
	result     any
	err        *jobErrorJSON
	ctx        context.Context
	cancel     context.CancelFunc
}

type jobManager struct {
	baseCtx context.Context

	mu      sync.Mutex
	jobs    map[string]*jobRecord
	lastNum int64
	wg      sync.WaitGroup
	closed  bool
}

func newJobManager(baseCtx context.Context) *jobManager {
	return &jobManager{baseCtx: baseCtx, jobs: map[string]*jobRecord{}}
}

func (m *jobManager) nextID() string {
	now := time.Now().UnixNano()
	if now <= m.lastNum {
		now = m.lastNum + 1
	}
	m.lastNum = now
	return fmt.Sprintf("job-%d", now)
}

// create adds a new queued job. If conflict is non-nil and a job of the same
// type is queued or running, it returns conflict instead.
func (m *jobManager) create(jobType string, conflict *requestError) (*jobRecord, *requestError) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.closed {
		return nil, &requestError{500, errInternal, "服务正在关闭"}
	}
	if conflict != nil {
		for _, job := range m.jobs {
			if job.jobType == jobType && (job.status == jobQueued || job.status == jobRunning) {
				return nil, conflict
			}
		}
	}
	ctx, cancel := context.WithCancel(m.baseCtx)
	rec := &jobRecord{
		id:        m.nextID(),
		jobType:   jobType,
		status:    jobQueued,
		createdAt: time.Now().UTC(),
		ctx:       ctx,
		cancel:    cancel,
	}
	m.jobs[rec.id] = rec
	return rec, nil
}

func (m *jobManager) setSource(rec *jobRecord, sourceID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rec.sourceID = sourceID
}

// cancelSource cancels queued/running scan jobs bound to sourceID so deleting
// a source cannot race with a scan that would write orphan tracks.
func (m *jobManager) cancelSource(sourceID string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, rec := range m.jobs {
		if rec.sourceID != sourceID || rec.jobType != "scan" {
			continue
		}
		switch rec.status {
		case jobQueued:
			rec.status = jobCancelled
			rec.finishedAt = time.Now().UTC()
			rec.cancel()
		case jobRunning:
			rec.cancel()
		}
	}
}

func (m *jobManager) pruneTerminalLocked() {
	terminal := make([]*jobRecord, 0, len(m.jobs))
	for _, rec := range m.jobs {
		if rec.status == jobQueued || rec.status == jobRunning {
			continue
		}
		terminal = append(terminal, rec)
	}
	if len(terminal) <= maxTerminalJobs {
		return
	}
	sort.Slice(terminal, func(i, j int) bool {
		if !terminal[i].finishedAt.Equal(terminal[j].finishedAt) {
			return terminal[i].finishedAt.Before(terminal[j].finishedAt)
		}
		return terminal[i].createdAt.Before(terminal[j].createdAt)
	})
	for _, rec := range terminal[:len(terminal)-maxTerminalJobs] {
		delete(m.jobs, rec.id)
	}
}

func (m *jobManager) spawn(fn func()) {
	m.mu.Lock()
	if m.closed {
		m.mu.Unlock()
		return
	}
	m.wg.Add(1)
	m.mu.Unlock()
	go func() {
		defer m.wg.Done()
		fn()
	}()
}

func (m *jobManager) snapshotLocked(rec *jobRecord) jobJSON {
	progress := rec.progress
	var errCopy *jobErrorJSON
	if rec.err != nil {
		copyValue := *rec.err
		errCopy = &copyValue
	}
	var result any
	if rec.result != nil {
		result = rec.result
	}
	return jobJSON{
		ID:         rec.id,
		Type:       rec.jobType,
		Status:     rec.status,
		CreatedAt:  formatTime(rec.createdAt),
		StartedAt:  timePtr(rec.startedAt),
		FinishedAt: timePtr(rec.finishedAt),
		Progress:   progress,
		Result:     result,
		Error:      errCopy,
	}
}

func (m *jobManager) snapshot(rec *jobRecord) jobJSON {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.snapshotLocked(rec)
}

func (m *jobManager) get(id string) (jobJSON, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rec, ok := m.jobs[id]
	if !ok {
		return jobJSON{}, false
	}
	return m.snapshotLocked(rec), true
}

func (m *jobManager) markRunning(rec *jobRecord) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	if rec.status != jobQueued {
		return false
	}
	if rec.ctx.Err() != nil {
		rec.status = jobCancelled
		rec.finishedAt = time.Now().UTC()
		return false
	}
	rec.status = jobRunning
	rec.startedAt = time.Now().UTC()
	return true
}

func (m *jobManager) updateProgress(rec *jobRecord, fn func(*jobProgressJSON)) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if rec.status != jobQueued && rec.status != jobRunning {
		return
	}
	fn(&rec.progress)
}

func (m *jobManager) finish(rec *jobRecord, status string, result any, err *jobErrorJSON) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if rec.status == jobSucceeded || rec.status == jobFailed || rec.status == jobCancelled {
		return
	}
	rec.status = status
	rec.result = result
	rec.err = err
	rec.finishedAt = time.Now().UTC()
	rec.cancel()
	m.pruneTerminalLocked()
}

func (m *jobManager) cancel(id string) (jobJSON, *requestError) {
	m.mu.Lock()
	defer m.mu.Unlock()
	rec, ok := m.jobs[id]
	if !ok {
		return jobJSON{}, &requestError{404, errJobNotFound, "任务不存在"}
	}
	switch rec.status {
	case jobQueued:
		rec.status = jobCancelled
		rec.finishedAt = time.Now().UTC()
		rec.cancel()
		m.pruneTerminalLocked()
	case jobRunning:
		rec.cancel()
	default:
		return jobJSON{}, &requestError{409, errJobNotRunning, "任务已结束，无法取消"}
	}
	return m.snapshotLocked(rec), nil
}

func (m *jobManager) list(status, jobType string, limit, offset int) ([]jobJSON, int) {
	m.mu.Lock()
	defer m.mu.Unlock()
	records := make([]*jobRecord, 0, len(m.jobs))
	for _, rec := range m.jobs {
		if status != "" && rec.status != status {
			continue
		}
		if jobType != "" && rec.jobType != jobType {
			continue
		}
		records = append(records, rec)
	}
	sort.Slice(records, func(i, j int) bool {
		if !records[i].createdAt.Equal(records[j].createdAt) {
			return records[i].createdAt.After(records[j].createdAt)
		}
		return records[i].id > records[j].id
	})
	total := len(records)
	if offset >= total {
		return []jobJSON{}, total
	}
	end := total
	if limit > 0 && offset+limit < end {
		end = offset + limit
	}
	out := make([]jobJSON, 0, end-offset)
	for _, rec := range records[offset:end] {
		out = append(out, m.snapshotLocked(rec))
	}
	return out, total
}

func (m *jobManager) activeCount() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	count := 0
	for _, rec := range m.jobs {
		if rec.status == jobQueued || rec.status == jobRunning {
			count++
		}
	}
	return count
}

// shutdown cancels every job and waits up to timeout for workers to stop.
func (m *jobManager) shutdown(timeout time.Duration) {
	m.mu.Lock()
	m.closed = true
	for _, rec := range m.jobs {
		rec.cancel()
	}
	m.mu.Unlock()

	done := make(chan struct{})
	go func() {
		m.wg.Wait()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(timeout):
	}
}
