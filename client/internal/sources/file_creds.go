package sources

// FileSecretStore is the credential store for headless builds (OpenWrt /
// iStoreOS routers and other Linux hosts without a desktop Keychain).
//
// Secrets live in one AES-256-GCM encrypted JSON object (map[string][]byte)
// on disk, mode 0600. Every write goes through a same-directory temporary
// file with fsync and an atomic rename, so a power cut cannot leave a
// half-written credential file. The store keeps the decrypted map behind a
// RWMutex for cheap reads and safe concurrent updates.
//
// The 32-byte master key comes from (in order): a directly supplied 32-byte
// Key, a Passphrase derived with SHA-256, or a key file at KeyPath (default:
// <path>.key) which is read if present and generated with crypto/rand, mode
// 0600, on first use.

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const (
	fileSecretKeySize = 32
	fileSecretNonce   = 12
)

var fileSecretHeader = []byte("tingyu-file-secrets-v1\n")

// FileSecretStoreOptions configure NewFileSecretStore. Exactly one key source
// is used, in this order: Key, Passphrase, KeyPath.
type FileSecretStoreOptions struct {
	// Key is a raw 32-byte AES-256 key.
	Key []byte
	// Passphrase is hashed with SHA-256 to produce the 32-byte key.
	Passphrase string
	// KeyPath is the file holding the 32-byte key; when absent it is created
	// on first use with mode 0600. Defaults to <secret path>.key.
	KeyPath string
}

// FileSecretStore is an encrypted, atomically written SecretStore.
type FileSecretStore struct {
	path string
	aead cipher.AEAD

	mu     sync.RWMutex
	values map[string][]byte
}

// NewFileSecretStore opens or creates the encrypted store at path.
func NewFileSecretStore(path string, opts FileSecretStoreOptions) (*FileSecretStore, error) {
	if strings.TrimSpace(path) == "" {
		return nil, errors.New("file secret store: path is empty")
	}
	key, err := resolveFileSecretKey(path, opts)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, fmt.Errorf("file secret store: cipher: %w", err)
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, fmt.Errorf("file secret store: gcm: %w", err)
	}
	clear(key)
	store := &FileSecretStore{
		path:   path,
		aead:   aead,
		values: map[string][]byte{},
	}
	if err := store.load(); err != nil {
		return nil, err
	}
	return store, nil
}

func resolveFileSecretKey(path string, opts FileSecretStoreOptions) ([]byte, error) {
	if len(opts.Key) > 0 {
		if len(opts.Key) != fileSecretKeySize {
			return nil, fmt.Errorf("file secret store: key must be %d bytes, got %d", fileSecretKeySize, len(opts.Key))
		}
		key := make([]byte, fileSecretKeySize)
		copy(key, opts.Key)
		return key, nil
	}
	if opts.Passphrase != "" {
		sum := sha256.Sum256([]byte(opts.Passphrase))
		key := make([]byte, fileSecretKeySize)
		copy(key, sum[:])
		return key, nil
	}
	keyPath := opts.KeyPath
	if strings.TrimSpace(keyPath) == "" {
		keyPath = path + ".key"
	}
	return loadOrCreateKeyFile(keyPath)
}

// tightenPrivateFile closes group/other permissions on a sensitive file
// (credentials.key / credentials.enc) when it was created too permissively.
// The chmod is best effort: a filesystem that refuses it should not make the
// existing credentials unusable.
func tightenPrivateFile(path string) {
	info, err := os.Stat(path)
	if err != nil || info.IsDir() {
		return
	}
	if info.Mode().Perm()&0o077 != 0 {
		_ = os.Chmod(path, 0o600)
	}
}

func loadOrCreateKeyFile(keyPath string) ([]byte, error) {
	key, err := os.ReadFile(keyPath)
	if err == nil {
		tightenPrivateFile(keyPath)
		if len(key) != fileSecretKeySize {
			return nil, fmt.Errorf("file secret store: key file %s has %d bytes, want %d", keyPath, len(key), fileSecretKeySize)
		}
		return key, nil
	}
	if !os.IsNotExist(err) {
		return nil, fmt.Errorf("file secret store: read key %s: %w", keyPath, err)
	}
	if dir := filepath.Dir(keyPath); dir != "" && dir != "." {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return nil, fmt.Errorf("file secret store: create key directory %s: %w", dir, err)
		}
	}
	generated := make([]byte, fileSecretKeySize)
	if _, err := rand.Read(generated); err != nil {
		return nil, fmt.Errorf("file secret store: generate key: %w", err)
	}
	f, err := os.OpenFile(keyPath, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
	if err != nil {
		if os.IsExist(err) {
			return readKeyFileEventually(keyPath)
		}
		return nil, fmt.Errorf("file secret store: create key %s: %w", keyPath, err)
	}
	writeErr := writeAll(f, generated)
	if writeErr == nil {
		writeErr = f.Sync()
	}
	closeErr := f.Close()
	if writeErr != nil {
		_ = os.Remove(keyPath)
		return nil, fmt.Errorf("file secret store: write key %s: %w", keyPath, writeErr)
	}
	if closeErr != nil {
		_ = os.Remove(keyPath)
		return nil, fmt.Errorf("file secret store: close key %s: %w", keyPath, closeErr)
	}
	return generated, nil
}

// readKeyFileEventually waits briefly for a concurrent creator to finish
// writing the key file before reporting a size error.
func readKeyFileEventually(keyPath string) ([]byte, error) {
	var lastErr error
	for attempt := 0; attempt < 50; attempt++ {
		key, err := os.ReadFile(keyPath)
		if err == nil {
			if len(key) == fileSecretKeySize {
				return key, nil
			}
			lastErr = fmt.Errorf("key file %s has %d bytes, want %d", keyPath, len(key), fileSecretKeySize)
		} else {
			lastErr = err
		}
		time.Sleep(10 * time.Millisecond)
	}
	return nil, fmt.Errorf("file secret store: read key %s: %w", keyPath, lastErr)
}

func (s *FileSecretStore) load() error {
	data, err := os.ReadFile(s.path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return fmt.Errorf("file secret store: read %s: %w", s.path, err)
	}
	values, err := s.decrypt(data)
	if err != nil {
		return fmt.Errorf("file secret store: %s: %w", s.path, err)
	}
	s.values = values
	return nil
}

func (s *FileSecretStore) encrypt(values map[string][]byte) ([]byte, error) {
	plaintext, err := json.Marshal(values)
	if err != nil {
		return nil, fmt.Errorf("encode secrets: %w", err)
	}
	nonce := make([]byte, fileSecretNonce)
	if _, err := rand.Read(nonce); err != nil {
		return nil, fmt.Errorf("generate nonce: %w", err)
	}
	out := make([]byte, 0, len(fileSecretHeader)+len(nonce)+len(plaintext)+s.aead.Overhead())
	out = append(out, fileSecretHeader...)
	out = append(out, nonce...)
	out = s.aead.Seal(out, nonce, plaintext, fileSecretHeader)
	clear(plaintext)
	return out, nil
}

func (s *FileSecretStore) decrypt(data []byte) (map[string][]byte, error) {
	if len(data) < len(fileSecretHeader)+fileSecretNonce ||
		string(data[:len(fileSecretHeader)]) != string(fileSecretHeader) {
		return nil, errors.New("not a tingyu secret store file or file is truncated")
	}
	header := data[:len(fileSecretHeader)]
	rest := data[len(fileSecretHeader):]
	nonce := rest[:fileSecretNonce]
	ciphertext := rest[fileSecretNonce:]
	plaintext, err := s.aead.Open(nil, nonce, ciphertext, header)
	if err != nil {
		return nil, errors.New("decrypt failed (wrong key or corrupted file)")
	}
	defer clear(plaintext)
	values := map[string][]byte{}
	if len(plaintext) > 0 {
		if err := json.Unmarshal(plaintext, &values); err != nil {
			return nil, fmt.Errorf("decode secrets: %w", err)
		}
	}
	if values == nil {
		values = map[string][]byte{}
	}
	return values, nil
}

// Get returns a copy of the secret under key.
func (s *FileSecretStore) Get(key string) ([]byte, bool, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	value, ok := s.values[key]
	if !ok {
		return nil, false, nil
	}
	return append([]byte(nil), value...), true, nil
}

// Set stores value atomically and durably.
func (s *FileSecretStore) Set(key string, value []byte) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	next := make(map[string][]byte, len(s.values)+1)
	for k, v := range s.values {
		next[k] = v
	}
	next[key] = append([]byte(nil), value...)
	if err := s.persistLocked(next); err != nil {
		return err
	}
	s.values = next
	return nil
}

// Delete removes key; removing a missing key is a no-op.
func (s *FileSecretStore) Delete(key string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, ok := s.values[key]; !ok {
		return nil
	}
	next := make(map[string][]byte, len(s.values))
	for k, v := range s.values {
		if k != key {
			next[k] = v
		}
	}
	if err := s.persistLocked(next); err != nil {
		return err
	}
	s.values = next
	return nil
}

func (s *FileSecretStore) persistLocked(values map[string][]byte) error {
	data, err := s.encrypt(values)
	if err != nil {
		return fmt.Errorf("file secret store: %w", err)
	}
	if err := atomicWriteFile(s.path, data, 0o600); err != nil {
		return fmt.Errorf("file secret store: write %s: %w", s.path, err)
	}
	return nil
}

// atomicWriteFile writes data to a same-directory temporary file, fsyncs it,
// and renames it over path, leaving no partial file behind on failure.
func atomicWriteFile(path string, data []byte, mode os.FileMode) error {
	dir := filepath.Dir(path)
	if dir == "" {
		dir = "."
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(dir, "."+filepath.Base(path)+".tmp-*")
	if err != nil {
		return err
	}
	tmpName := tmp.Name()
	renamed := false
	defer func() {
		if !renamed {
			_ = os.Remove(tmpName)
		}
	}()
	if err := tmp.Chmod(mode); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := writeAll(tmp, data); err != nil {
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
	if err := os.Rename(tmpName, path); err != nil {
		return err
	}
	renamed = true
	// Best effort directory fsync so the rename itself is durable after a
	// power loss; some filesystems reject fsync on a directory.
	if d, err := os.Open(dir); err == nil {
		_ = d.Sync()
		_ = d.Close()
	}
	return nil
}

func writeAll(f *os.File, data []byte) error {
	for len(data) > 0 {
		n, err := f.Write(data)
		if err != nil {
			return err
		}
		data = data[n:]
	}
	return nil
}
