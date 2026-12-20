//go:build tingyu_headless

package sqldb

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"net/url"
	"os"
	"reflect"
	"strconv"
	"strings"
	"sync/atomic"
	"time"
	"unicode/utf8"

	sqlite "modernc.org/sqlite"
)

// The headless build runs the same SQL through modernc.org/sqlite, a pure-Go
// SQLite implementation, so no native module, cgo, glibc, libsecret or mygo
// binding is needed. database/sql's connection pool is pinned to one
// connection per DB (matching mygo's serialized connection model), while WAL
// and busy_timeout let other processes/connections read and write safely.

type moderncDB struct {
	db     *sql.DB
	closed atomic.Bool
}

func openDriver(ctx context.Context, path string, opts OpenOptions) (driver, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	if path == "" || strings.IndexByte(path, 0) >= 0 || !utf8.ValidString(path) {
		return nil, errors.New("sqlite: database path must be nonempty UTF-8 without NUL")
	}
	if opts.ReadOnly && path != ":memory:" {
		if _, err := os.Stat(path); err != nil {
			return nil, fmt.Errorf("sqlite: open %s: %w", path, err)
		}
	}

	dsn := buildDSN(path, opts)
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, convertModerncError(err)
	}
	// One underlying connection per DB: mygo serializes every operation on its
	// single connection, and this also keeps per-connection PRAGMAs and
	// transactions consistent without SQLITE_BUSY between our own goroutines.
	db.SetMaxOpenConns(1)
	db.SetMaxIdleConns(1)
	db.SetConnMaxLifetime(0)
	db.SetConnMaxIdleTime(0)

	if err := db.PingContext(ctx); err != nil {
		_ = db.Close()
		return nil, convertModerncError(err)
	}
	return &moderncDB{db: db}, nil
}

func buildDSN(path string, opts OpenOptions) string {
	timeout := opts.BusyTimeout
	if timeout == 0 {
		timeout = 5 * time.Second
	}
	ms := timeout.Milliseconds()
	if timeout > 0 && ms == 0 {
		ms = 1
	}
	ms = max(0, min(ms, math.MaxInt32))

	q := url.Values{}
	q.Set("_busy_timeout", strconv.FormatInt(ms, 10))
	q.Set("_foreign_keys", "on")
	q.Set("_txlock", "immediate")
	if opts.ReadOnly {
		q.Set("_query_only", "on")
		q.Set("mode", "ro")
	} else if path != ":memory:" {
		q.Set("_journal_mode", "WAL")
		// Less fsync wear on router flash while keeping WAL bounded; the
		// journal_size_limit checkpoints/truncates the WAL at 64 MB.
		q.Set("_synchronous", "NORMAL")
		q.Add("_pragma", "journal_size_limit = 67108864")
	}
	if path == ":memory:" {
		return ":memory:?" + q.Encode()
	}
	u := &url.URL{Scheme: "file", Path: path, RawQuery: q.Encode()}
	return u.String()
}

func (d *moderncDB) close() error {
	if d.closed.Swap(true) {
		return nil
	}
	if err := d.db.Close(); err != nil {
		return convertModerncError(err)
	}
	return nil
}

func (d *moderncDB) ensureOpen() error {
	if d.closed.Load() {
		return ErrClosed
	}
	return nil
}

func (d *moderncDB) execute(ctx context.Context, sqlText string, args []any) (Result, error) {
	if err := d.ensureOpen(); err != nil {
		return Result{}, err
	}
	if ctx == nil {
		ctx = context.Background()
	}
	if err := checkSQL(sqlText); err != nil {
		return Result{}, err
	}
	values, err := convertArgs(args)
	if err != nil {
		return Result{}, err
	}
	res, err := d.db.ExecContext(ctx, sqlText, values...)
	if err != nil {
		return Result{}, convertModerncError(err)
	}
	return resultFrom(res), nil
}

func (d *moderncDB) query(ctx context.Context, sqlText string, args []any) (Rows, error) {
	if err := d.ensureOpen(); err != nil {
		return Rows{}, err
	}
	if ctx == nil {
		ctx = context.Background()
	}
	if err := checkSQL(sqlText); err != nil {
		return Rows{}, err
	}
	values, err := convertArgs(args)
	if err != nil {
		return Rows{}, err
	}
	rows, err := d.db.QueryContext(ctx, sqlText, values...)
	if err != nil {
		return Rows{}, convertModerncError(err)
	}
	defer rows.Close()

	columns, err := rows.Columns()
	if err != nil {
		return Rows{}, convertModerncError(err)
	}
	if columns == nil {
		columns = []string{}
	}
	out := Rows{Columns: columns, Values: [][]any{}}
	scan := make([]any, len(columns))
	for rows.Next() {
		row := make([]any, len(columns))
		for i := range row {
			scan[i] = &row[i]
		}
		if err := rows.Scan(scan...); err != nil {
			return Rows{}, convertModerncError(err)
		}
		for i := range row {
			row[i] = normalizeValue(row[i])
		}
		out.Values = append(out.Values, row)
	}
	if err := rows.Err(); err != nil {
		return Rows{}, convertModerncError(err)
	}
	return out, nil
}

func (d *moderncDB) transaction(ctx context.Context, statements []Statement) ([]Result, error) {
	if err := d.ensureOpen(); err != nil {
		return nil, err
	}
	if ctx == nil {
		ctx = context.Background()
	}
	if len(statements) == 0 {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		return []Result{}, nil
	}
	tx, err := d.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, convertModerncError(err)
	}
	committed := false
	defer func() {
		if !committed {
			_ = tx.Rollback()
		}
	}()

	results := make([]Result, 0, len(statements))
	for i, stmt := range statements {
		if err := ctx.Err(); err != nil {
			return nil, err
		}
		if err := checkSQL(stmt.SQL); err != nil {
			return nil, fmt.Errorf("sqlite: statement %d: %w", i+1, err)
		}
		values, err := convertArgs(stmt.Args)
		if err != nil {
			return nil, fmt.Errorf("sqlite: statement %d: %w", i+1, err)
		}
		res, err := tx.ExecContext(ctx, stmt.SQL, values...)
		if err != nil {
			return nil, fmt.Errorf("sqlite: statement %d: %w", i+1, convertModerncError(err))
		}
		results = append(results, resultFrom(res))
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, convertModerncError(err)
	}
	committed = true
	return results, nil
}

func resultFrom(res sql.Result) Result {
	var out Result
	if res == nil {
		return out
	}
	if id, err := res.LastInsertId(); err == nil {
		out.LastInsertID = id
	}
	if changes, err := res.RowsAffected(); err == nil {
		out.Changes = changes
	}
	return out
}

func checkSQL(sqlText string) error {
	if len(sqlText) > math.MaxInt32-1 || strings.IndexByte(sqlText, 0) >= 0 || !utf8.ValidString(sqlText) {
		return errors.New("sqlite: SQL must be UTF-8 without NUL and fit in a C int")
	}
	return nil
}

func convertArgs(args []any) ([]any, error) {
	if len(args) == 0 {
		return nil, nil
	}
	out := make([]any, len(args))
	for i, arg := range args {
		v, err := argValue(arg)
		if err != nil {
			return nil, fmt.Errorf("sqlite: parameter %d: %w", i+1, err)
		}
		out[i] = v
	}
	return out, nil
}

// argValue matches mygo's parameter conversion: nil, bool (as 0/1), signed
// integers, finite floats, UTF-8 strings, []byte blobs and json.Number.
func argValue(arg any) (any, error) {
	switch v := arg.(type) {
	case nil:
		return nil, nil
	case bool:
		if v {
			return int64(1), nil
		}
		return int64(0), nil
	case []byte:
		if len(v) > math.MaxInt32 {
			return nil, errors.New("BLOB is too large")
		}
		return v, nil
	case json.Number:
		if i, err := v.Int64(); err == nil {
			return i, nil
		}
		if !strings.ContainsAny(string(v), ".eE") {
			return nil, errors.New("integer exceeds SQLite's signed 64-bit range")
		}
		f, err := v.Float64()
		if err != nil {
			return nil, err
		}
		return argValue(f)
	}
	rv := reflect.ValueOf(arg)
	switch rv.Kind() {
	case reflect.Int, reflect.Int8, reflect.Int16, reflect.Int32, reflect.Int64:
		return rv.Int(), nil
	case reflect.Uint, reflect.Uint8, reflect.Uint16, reflect.Uint32, reflect.Uint64, reflect.Uintptr:
		if rv.Uint() > math.MaxInt64 {
			return nil, errors.New("integer exceeds SQLite's signed 64-bit range")
		}
		return int64(rv.Uint()), nil
	case reflect.Float32, reflect.Float64:
		f := rv.Float()
		if math.IsNaN(f) || math.IsInf(f, 0) {
			return nil, errors.New("number must be finite")
		}
		return f, nil
	case reflect.String:
		s := rv.String()
		if len(s) > math.MaxInt32 || !utf8.ValidString(s) {
			return nil, errors.New("text must be UTF-8 and fit in a C int")
		}
		return s, nil
	}
	return nil, fmt.Errorf("unsupported value %T", arg)
}

// normalizeValue guarantees the exact Go value set mygo returns: nil, int64,
// float64, string or non-nil []byte.
func normalizeValue(v any) any {
	switch value := v.(type) {
	case nil:
		return nil
	case int64, float64, string:
		return value
	case []byte:
		if value == nil {
			return []byte{}
		}
		return value
	case bool:
		if value {
			return int64(1)
		}
		return int64(0)
	case time.Time:
		return value
	default:
		return v
	}
}

func convertModerncError(err error) error {
	if err == nil {
		return nil
	}
	if _, ok := err.(*Error); ok {
		return err
	}
	if errors.Is(err, sql.ErrConnDone) || errors.Is(err, sql.ErrTxDone) || errors.Is(err, sql.ErrNoRows) {
		if errors.Is(err, sql.ErrNoRows) {
			return err
		}
		if errors.Is(err, sql.ErrTxDone) {
			return ErrTxDone
		}
		return ErrClosed
	}
	if errors.Is(err, context.Canceled) || errors.Is(err, context.DeadlineExceeded) {
		return err
	}
	var se *sqlite.Error
	if errors.As(err, &se) {
		code := se.Code()
		converted := &Error{
			Code:         code & 255,
			ExtendedCode: code,
			Message:      se.Error(),
		}
		if se == err {
			return converted
		}
		return &errorWrap{text: err.Error(), cause: converted}
	}
	if strings.Contains(err.Error(), "sql: database is closed") {
		return ErrClosed
	}
	return err
}
