//go:build tingyu_headless

package sources

import (
	"os"
	"path/filepath"
)

// defaultSecretStore is the headless fallback when a caller does not supply a
// store: an encrypted file under TINGYU_DATA_DIR (or the XDG data directory)
// with its key file alongside. TINGYU_CREDENTIALS_FILE and
// TINGYU_CREDENTIALS_KEY override both paths.
func defaultSecretStore() SecretStore {
	path := os.Getenv("TINGYU_CREDENTIALS_FILE")
	if path == "" {
		dir := os.Getenv("TINGYU_DATA_DIR")
		if dir == "" {
			home, err := os.UserHomeDir()
			if err != nil {
				return errorSecretStore{err: err}
			}
			dir = filepath.Join(home, ".local", "share", "com.halunhaku.tingyu")
		}
		path = filepath.Join(dir, "credentials.enc")
	}
	keyPath := os.Getenv("TINGYU_CREDENTIALS_KEY")
	if keyPath == "" {
		keyPath = path + ".key"
	}
	store, err := NewFileSecretStore(path, FileSecretStoreOptions{KeyPath: keyPath})
	if err != nil {
		return errorSecretStore{err: err}
	}
	return store
}

type errorSecretStore struct {
	err error
}

func (e errorSecretStore) Get(string) ([]byte, bool, error) { return nil, false, e.err }
func (e errorSecretStore) Set(string, []byte) error         { return e.err }
func (e errorSecretStore) Delete(string) error              { return e.err }
