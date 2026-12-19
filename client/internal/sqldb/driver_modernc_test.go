//go:build tingyu_headless

package sqldb

import (
	"context"
	"path/filepath"
	"testing"
	"time"
)

func TestHeadlessFileUsesWALAndSafePragmas(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "wal.sqlite")
	db, err := Open(ctx, path, OpenOptions{BusyTimeout: 4 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	if _, err := db.Execute(ctx, `CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)`); err != nil {
		t.Fatal(err)
	}
	mode, err := db.Query(ctx, `PRAGMA journal_mode`)
	if err != nil {
		t.Fatal(err)
	}
	if len(mode.Values) != 1 || len(mode.Values[0]) != 1 || mode.Values[0][0] != "wal" {
		t.Fatalf("journal_mode = %+v, want wal", mode)
	}
	fk, err := db.Query(ctx, `PRAGMA foreign_keys`)
	if err != nil {
		t.Fatal(err)
	}
	if v, ok := fk.Values[0][0].(int64); !ok || v != 1 {
		t.Fatalf("foreign_keys = %+v, want 1", fk)
	}
	busy, err := db.Query(ctx, `PRAGMA busy_timeout`)
	if err != nil {
		t.Fatal(err)
	}
	if v, ok := busy.Values[0][0].(int64); !ok || v != 4000 {
		t.Fatalf("busy_timeout = %+v, want 4000", busy)
	}
}
