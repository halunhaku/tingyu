// Package sqldb is the SQLite surface the library layer talks to.
//
// On the desktop build (the default, without build tags) it transparently
// wraps github.com/egoist/mygo/plugins/sqlite, keeping the existing native
// module behaviour unchanged. The tingyu_headless build swaps in a pure-Go
// modernc.org/sqlite implementation with the same API and result/error
// semantics, so the library layer, and everything above it that only needs
// SQLite, can be linked into a static musl binary with CGO_ENABLED=0 and
// without any mygo/native dependency.
package sqldb

import (
	"context"
	"errors"
	"fmt"
	"time"
)

// ErrClosed is returned when an operation uses a closed database.
var ErrClosed = errors.New("sqlite: database is closed")

// ErrTxDone is returned when an operation uses a transaction that has ended.
var ErrTxDone = errors.New("sqlite: transaction has already been committed or rolled back")

// Error is an SQLite error. Code is the primary result code; ExtendedCode
// distinguishes such errors as unique, foreign-key and not-null constraints.
type Error struct {
	Code         int
	ExtendedCode int
	Message      string
}

func (e *Error) Error() string {
	return fmt.Sprintf("sqlite: %s (code %d)", e.Message, e.ExtendedCode)
}

// OpenOptions configure a connection. Foreign keys are enabled by default.
type OpenOptions struct {
	// ReadOnly opens an existing database without allowing writes.
	ReadOnly bool
	// BusyTimeout is how long an operation waits for another connection's
	// lock: five seconds when zero, no wait when negative. Cancellation
	// stops the wait early.
	BusyTimeout time.Duration
}

// Result describes a statement. Changes counts directly affected rows;
// LastInsertID is SQLite's last inserted rowid on this connection.
type Result struct {
	Changes      int64 `json:"changes"`
	LastInsertID int64 `json:"lastInsertId"`
}

// Rows holds columns and their values in order, preserving duplicate column
// names. Values are nil, int64, float64, string or []byte.
type Rows struct {
	Columns []string `json:"columns"`
	Values  [][]any  `json:"rows"`
}

// Statement is one parameterized statement in a transaction.
type Statement struct {
	SQL  string
	Args []any
}

// DB is a connection to SQLite. It is safe from any goroutine; operations
// serialize on the connection. Use Transaction for atomic groups of
// statements.
type DB struct {
	impl driver
}

// driver is the build-tagged backend behind DB.
type driver interface {
	close() error
	execute(ctx context.Context, sql string, args []any) (Result, error)
	query(ctx context.Context, sql string, args []any) (Rows, error)
	transaction(ctx context.Context, statements []Statement) ([]Result, error)
}

// Open opens path (or ":memory:"). It creates a missing file unless ReadOnly.
// The parent directory must already exist. Close the returned connection when
// done.
func Open(ctx context.Context, path string, opts OpenOptions) (*DB, error) {
	if ctx != nil {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
	}
	impl, err := openDriver(ctx, path, opts)
	if err != nil {
		return nil, err
	}
	return &DB{impl: impl}, nil
}

// Close closes the connection. Repeated calls are harmless.
func (d *DB) Close() error {
	if d == nil || d.impl == nil {
		return nil
	}
	return d.impl.close()
}

// Execute runs exactly one statement with positional parameters.
func (d *DB) Execute(ctx context.Context, sql string, args ...any) (Result, error) {
	if d == nil || d.impl == nil {
		return Result{}, ErrClosed
	}
	return d.impl.execute(ctx, sql, args)
}

// Query runs exactly one statement and copies its rows.
func (d *DB) Query(ctx context.Context, sql string, args ...any) (Rows, error) {
	if d == nil || d.impl == nil {
		return Rows{}, ErrClosed
	}
	return d.impl.query(ctx, sql, args)
}

// Transaction runs statements under BEGIN IMMEDIATE. Any error, including
// cancellation, rolls back the batch. Results are returned only after COMMIT
// succeeds.
func (d *DB) Transaction(ctx context.Context, statements []Statement) ([]Result, error) {
	if d == nil || d.impl == nil {
		return nil, ErrClosed
	}
	return d.impl.transaction(ctx, statements)
}

// errorWrap preserves the original text of a wrapped driver error while
// exposing the converted *Error through errors.As/Is.
type errorWrap struct {
	text  string
	cause error
}

func (e *errorWrap) Error() string { return e.text }
func (e *errorWrap) Unwrap() error { return e.cause }
