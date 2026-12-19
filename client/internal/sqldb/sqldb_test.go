package sqldb

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

func testCtx(t *testing.T) context.Context {
	t.Helper()
	return context.Background()
}

func TestSchemaCRUDAndValueTypes(t *testing.T) {
	ctx := testCtx(t)
	db, err := Open(ctx, ":memory:", OpenOptions{})
	if err != nil {
		t.Fatalf("Open memory: %v", err)
	}
	t.Cleanup(func() { _ = db.Close() })

	if _, err := db.Execute(ctx, `CREATE TABLE items (
		id INTEGER PRIMARY KEY,
		i INTEGER,
		f REAL,
		s TEXT,
		b BLOB,
		n TEXT NULL
	)`); err != nil {
		t.Fatalf("create table: %v", err)
	}
	blob := []byte{0x00, 0x01, 0x7f, 0xff}
	res, err := db.Execute(ctx,
		`INSERT INTO items (id, i, f, s, b, n) VALUES (?, ?, ?, ?, ?, ?)`,
		int64(1), int(42), 3.5, "你好", blob, nil)
	if err != nil {
		t.Fatalf("insert: %v", err)
	}
	if res.Changes != 1 {
		t.Errorf("insert Changes = %d, want 1", res.Changes)
	}

	rows, err := db.Query(ctx, `SELECT i, f, s, b, n FROM items WHERE id = ?`, 1)
	if err != nil {
		t.Fatalf("query: %v", err)
	}
	if len(rows.Values) != 1 || len(rows.Values[0]) != 5 {
		t.Fatalf("rows = %+v", rows)
	}
	if got, ok := rows.Values[0][0].(int64); !ok || got != 42 {
		t.Errorf("integer cell = %T(%v), want int64(42)", rows.Values[0][0], rows.Values[0][0])
	}
	if got, ok := rows.Values[0][1].(float64); !ok || got != 3.5 {
		t.Errorf("real cell = %T(%v), want float64(3.5)", rows.Values[0][1], rows.Values[0][1])
	}
	if got, ok := rows.Values[0][2].(string); !ok || got != "你好" {
		t.Errorf("text cell = %T(%v), want string(你好)", rows.Values[0][2], rows.Values[0][2])
	}
	if got, ok := rows.Values[0][3].([]byte); !ok || string(got) != string(blob) {
		t.Errorf("blob cell = %T(%v), want %v", rows.Values[0][3], rows.Values[0][3], blob)
	}
	if rows.Values[0][4] != nil {
		t.Errorf("null cell = %T(%v), want nil", rows.Values[0][4], rows.Values[0][4])
	}

	// Parameter round-trip covers bool and json.Number conversion.
	typed, err := db.Query(ctx, `SELECT ?, ?, ?, ?, ?`, nil, true, json.Number("17"), 2.25, []byte{9})
	if err != nil {
		t.Fatalf("typed query: %v", err)
	}
	got := typed.Values[0]
	if got[0] != nil {
		t.Errorf("nil parameter = %#v", got[0])
	}
	if v, ok := got[1].(int64); !ok || v != 1 {
		t.Errorf("bool parameter = %T(%v), want int64(1)", got[1], got[1])
	}
	if v, ok := got[2].(int64); !ok || v != 17 {
		t.Errorf("json.Number = %T(%v), want int64(17)", got[2], got[2])
	}
	if v, ok := got[3].(float64); !ok || v != 2.25 {
		t.Errorf("real parameter = %T(%v), want float64(2.25)", got[3], got[3])
	}
	if v, ok := got[4].([]byte); !ok || len(v) != 1 || v[0] != 9 {
		t.Errorf("blob parameter = %T(%v)", got[4], got[4])
	}

	// Duplicate column names are preserved in order.
	dup, err := db.Query(ctx, `SELECT 1 AS a, 2 AS a, 3 AS b`)
	if err != nil {
		t.Fatalf("duplicate columns: %v", err)
	}
	if strings.Join(dup.Columns, ",") != "a,a,b" {
		t.Errorf("Columns = %v, want [a a b]", dup.Columns)
	}

	upd, err := db.Execute(ctx, `UPDATE items SET s = ? WHERE id = ?`, "updated", 1)
	if err != nil {
		t.Fatalf("update: %v", err)
	}
	if upd.Changes != 1 {
		t.Errorf("update Changes = %d, want 1", upd.Changes)
	}
	del, err := db.Execute(ctx, `DELETE FROM items WHERE id = ?`, 1)
	if err != nil {
		t.Fatalf("delete: %v", err)
	}
	if del.Changes != 1 {
		t.Errorf("delete Changes = %d, want 1", del.Changes)
	}
	empty, err := db.Query(ctx, `SELECT id FROM items`)
	if err != nil {
		t.Fatalf("empty query: %v", err)
	}
	if len(empty.Values) != 0 || empty.Columns == nil || empty.Values == nil {
		t.Errorf("empty result should have non-nil columns/values: %+v", empty)
	}
}

func TestTransactionCommitAndRollback(t *testing.T) {
	ctx := testCtx(t)
	db, err := Open(ctx, ":memory:", OpenOptions{})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.Close() })
	if _, err := db.Execute(ctx, `CREATE TABLE accounts (
		id TEXT PRIMARY KEY,
		balance INTEGER NOT NULL CHECK (balance >= 0)
	)`); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Execute(ctx, `INSERT INTO accounts (id, balance) VALUES ('a', 100), ('b', 20)`); err != nil {
		t.Fatal(err)
	}

	results, err := db.Transaction(ctx, []Statement{
		{SQL: `INSERT INTO accounts (id, balance) VALUES (?, ?)`, Args: []any{"c", 5}},
		{SQL: `UPDATE accounts SET balance = balance + 1 WHERE id = ?`, Args: []any{"a"}},
	})
	if err != nil {
		t.Fatalf("commit transaction: %v", err)
	}
	if len(results) != 2 || results[0].Changes != 1 || results[1].Changes != 1 {
		t.Fatalf("transaction results = %+v", results)
	}

	// First statement succeeds, second violates the primary key: the whole
	// batch must roll back.
	results, err = db.Transaction(ctx, []Statement{
		{SQL: `UPDATE accounts SET balance = balance + 50 WHERE id = 'a'`},
		{SQL: `INSERT INTO accounts (id, balance) VALUES ('a', 10)`},
	})
	if err == nil {
		t.Fatal("failing transaction reported no error")
	}
	if results != nil {
		t.Errorf("failed transaction returned results: %+v", results)
	}

	rows, err := db.Query(ctx, `SELECT id, balance FROM accounts ORDER BY id`)
	if err != nil {
		t.Fatal(err)
	}
	got := map[string]int64{}
	for _, row := range rows.Values {
		got[row[0].(string)] = row[1].(int64)
	}
	if len(got) != 3 || got["a"] != 101 || got["b"] != 20 || got["c"] != 5 {
		t.Fatalf("balances after rollback = %v, want a=101 b=20 c=5", got)
	}

	if _, err := db.Transaction(ctx, nil); err != nil {
		t.Fatalf("empty transaction: %v", err)
	}
}

func TestReadOnlyRejectsWritesAndDoesNotCreateFile(t *testing.T) {
	ctx := testCtx(t)
	dir := t.TempDir()
	path := filepath.Join(dir, "library.sqlite")
	db, err := Open(ctx, path, OpenOptions{})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Execute(ctx, `CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)`); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Execute(ctx, `INSERT INTO t (v) VALUES (?)`, "keep"); err != nil {
		t.Fatal(err)
	}
	if err := db.Close(); err != nil {
		t.Fatal(err)
	}

	ro, err := Open(ctx, path, OpenOptions{ReadOnly: true})
	if err != nil {
		t.Fatalf("open read-only: %v", err)
	}
	defer ro.Close()
	rows, err := ro.Query(ctx, `SELECT v FROM t`)
	if err != nil {
		t.Fatalf("read-only query: %v", err)
	}
	if len(rows.Values) != 1 || rows.Values[0][0] != "keep" {
		t.Fatalf("read-only rows = %+v", rows)
	}
	_, err = ro.Execute(ctx, `INSERT INTO t (v) VALUES ('no')`)
	if err == nil {
		t.Fatal("write on read-only connection succeeded")
	}
	var sqliteErr *Error
	if !errors.As(err, &sqliteErr) {
		t.Fatalf("read-only error = %T %v, want *Error", err, err)
	}
	const sqliteReadOnly = 8
	if sqliteErr.Code != sqliteReadOnly {
		t.Fatalf("read-only code = %d (%s), want %d", sqliteErr.Code, sqliteErr.Message, sqliteReadOnly)
	}

	missing := filepath.Join(dir, "missing.sqlite")
	if _, err := Open(ctx, missing, OpenOptions{ReadOnly: true}); err == nil {
		t.Fatal("read-only open of missing file succeeded")
	}
	if _, err := os.Stat(missing); !os.IsNotExist(err) {
		t.Fatalf("read-only open created %s: %v", missing, err)
	}
}

func TestFileConcurrentReadWrite(t *testing.T) {
	ctx := testCtx(t)
	path := filepath.Join(t.TempDir(), "concurrent.sqlite")
	writer, err := Open(ctx, path, OpenOptions{BusyTimeout: 5 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	defer writer.Close()
	if _, err := writer.Execute(ctx, `CREATE TABLE events (id INTEGER PRIMARY KEY, writer INTEGER, seq INTEGER)`); err != nil {
		t.Fatal(err)
	}
	reader, err := Open(ctx, path, OpenOptions{ReadOnly: true, BusyTimeout: 5 * time.Second})
	if err != nil {
		t.Fatalf("open reader: %v", err)
	}
	defer reader.Close()

	const goroutines = 4
	const perWriter = 25
	var writerWG sync.WaitGroup
	var readerWG sync.WaitGroup
	errCh := make(chan error, goroutines+1)
	done := make(chan struct{})

	// A dedicated reader hammers the same file while writers commit.
	readerWG.Add(1)
	go func() {
		defer readerWG.Done()
		for {
			select {
			case <-done:
				return
			default:
				if _, err := reader.Query(ctx, `SELECT COUNT(*) FROM events`); err != nil {
					errCh <- err
					return
				}
			}
		}
	}()

	for g := 0; g < goroutines; g++ {
		writerWG.Add(1)
		go func(g int) {
			defer writerWG.Done()
			for seq := 0; seq < perWriter; seq++ {
				if _, err := writer.Execute(ctx,
					`INSERT INTO events (writer, seq) VALUES (?, ?)`, g, seq); err != nil {
					errCh <- err
					return
				}
			}
		}(g)
	}
	writerWG.Wait()
	close(done)
	readerWG.Wait()
	close(errCh)
	for err := range errCh {
		t.Fatalf("concurrent access error: %v", err)
	}

	rows, err := writer.Query(ctx, `SELECT COUNT(*) FROM events`)
	if err != nil {
		t.Fatal(err)
	}
	if n, ok := rows.Values[0][0].(int64); !ok || n != goroutines*perWriter {
		t.Fatalf("final row count = %v, want %d", rows.Values[0][0], goroutines*perWriter)
	}
}

func TestCloseAndInvalidArgs(t *testing.T) {
	ctx := testCtx(t)
	db, err := Open(ctx, ":memory:", OpenOptions{})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Execute(ctx, `CREATE TABLE t (v)`); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Execute(ctx, `INSERT INTO t (v) VALUES (?)`, math.NaN()); err == nil {
		t.Fatal("NaN parameter was accepted")
	}
	if _, err := db.Execute(ctx, "SELECT 1\x00"); err == nil {
		t.Fatal("SQL with NUL was accepted")
	}
	if err := db.Close(); err != nil {
		t.Fatal(err)
	}
	if err := db.Close(); err != nil {
		t.Fatalf("second Close: %v", err)
	}
	if _, err := db.Execute(ctx, `INSERT INTO t (v) VALUES (1)`); !errors.Is(err, ErrClosed) {
		t.Fatalf("Execute after Close = %v, want ErrClosed", err)
	}
}
