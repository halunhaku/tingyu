//go:build !tingyu_headless

package sqldb

import (
	"context"
	"errors"

	"github.com/egoist/mygo/plugins/sqlite"
)

// The default desktop build keeps using mygo's bundled SQLite module, so its
// behaviour and dependency set are unchanged. This file converts mygo's error
// and result types to sqldb's platform-neutral ones.

type mygoDB struct {
	db *sqlite.DB
}

func openDriver(ctx context.Context, path string, opts OpenOptions) (driver, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	db, err := sqlite.Open(ctx, path, sqlite.OpenOptions{
		ReadOnly:    opts.ReadOnly,
		BusyTimeout: opts.BusyTimeout,
	})
	if err != nil {
		return nil, convertMygoError(err)
	}
	return &mygoDB{db: db}, nil
}

func (d *mygoDB) close() error {
	return convertMygoError(d.db.Close())
}

func (d *mygoDB) execute(ctx context.Context, sql string, args []any) (Result, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	result, err := d.db.Execute(ctx, sql, args...)
	if err != nil {
		return Result{}, convertMygoError(err)
	}
	return Result{Changes: result.Changes, LastInsertID: result.LastInsertID}, nil
}

func (d *mygoDB) query(ctx context.Context, sql string, args []any) (Rows, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	rows, err := d.db.Query(ctx, sql, args...)
	if err != nil {
		return Rows{}, convertMygoError(err)
	}
	return Rows{Columns: rows.Columns, Values: rows.Values}, nil
}

func (d *mygoDB) transaction(ctx context.Context, statements []Statement) ([]Result, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	batch := make([]sqlite.Statement, len(statements))
	for i, s := range statements {
		batch[i] = sqlite.Statement{SQL: s.SQL, Args: s.Args}
	}
	results, err := d.db.Transaction(ctx, batch)
	if err != nil {
		return nil, convertMygoError(err)
	}
	out := make([]Result, len(results))
	for i, r := range results {
		out[i] = Result{Changes: r.Changes, LastInsertID: r.LastInsertID}
	}
	return out, nil
}

// convertMygoError maps mygo's SQLite error, ErrClosed and ErrTxDone onto the
// sqldb equivalents while preserving any wrapped context.
func convertMygoError(err error) error {
	if err == nil {
		return nil
	}
	if errors.Is(err, sqlite.ErrClosed) {
		return ErrClosed
	}
	if errors.Is(err, sqlite.ErrTxDone) {
		return ErrTxDone
	}
	var se *sqlite.Error
	if errors.As(err, &se) {
		converted := &Error{
			Code:         se.Code,
			ExtendedCode: se.ExtendedCode,
			Message:      se.Message,
		}
		if se == err {
			return converted
		}
		return &errorWrap{text: err.Error(), cause: converted}
	}
	return err
}
