package server

import (
	"context"
	"testing"
)

func TestJobManagerPrunesOldTerminalJobs(t *testing.T) {
	m := newJobManager(context.Background())
	for i := 0; i < maxTerminalJobs+25; i++ {
		rec, reqErr := m.create("scan", nil)
		if reqErr != nil {
			t.Fatalf("create: %+v", reqErr)
		}
		if !m.markRunning(rec) {
			t.Fatal("markRunning failed")
		}
		m.finish(rec, jobSucceeded, nil, nil)
	}
	active, reqErr := m.create("enrich_batch", nil)
	if reqErr != nil {
		t.Fatalf("create active: %+v", reqErr)
	}
	_ = active
	m.mu.Lock()
	defer m.mu.Unlock()
	terminal := 0
	for _, rec := range m.jobs {
		if rec.status != jobQueued && rec.status != jobRunning {
			terminal++
		}
	}
	if terminal > maxTerminalJobs {
		t.Fatalf("terminal jobs = %d, want <= %d", terminal, maxTerminalJobs)
	}
	if _, ok := m.jobs[active.id]; !ok {
		t.Fatal("active job was pruned")
	}
}
