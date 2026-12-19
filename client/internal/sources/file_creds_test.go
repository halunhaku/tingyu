package sources

import (
	"bytes"
	"os"
	"path/filepath"
	"sync"
	"testing"
)

func TestFileSecretStoreRoundTripPersistenceAndPermissions(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "credentials.enc")
	store, err := NewFileSecretStore(path, FileSecretStoreOptions{Passphrase: "router-passphrase"})
	if err != nil {
		t.Fatalf("NewFileSecretStore: %v", err)
	}
	if _, found, err := store.Get("missing"); err != nil || found {
		t.Fatalf("missing Get: found=%v err=%v", found, err)
	}
	secret := []byte("quark_cookie=very-secret; token=\x00\xff\x01")
	if err := store.Set("quark_cookie_src-1", secret); err != nil {
		t.Fatalf("Set: %v", err)
	}
	if err := store.Set("webdav_src-2", []byte("password=also-secret")); err != nil {
		t.Fatalf("Set second: %v", err)
	}

	got, found, err := store.Get("quark_cookie_src-1")
	if err != nil || !found {
		t.Fatalf("Get: found=%v err=%v", found, err)
	}
	if !bytes.Equal(got, secret) {
		t.Fatalf("Get = %v, want %v", got, secret)
	}
	// Mutating a returned slice must not corrupt the store.
	got[0] = 'X'
	again, _, _ := store.Get("quark_cookie_src-1")
	if !bytes.Equal(again, secret) {
		t.Fatalf("stored value was mutated through Get: %v", again)
	}

	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if perm := info.Mode().Perm(); perm != 0o600 {
		t.Errorf("secret file mode = %o, want 600", perm)
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if bytes.Contains(raw, []byte("quark_cookie")) || bytes.Contains(raw, []byte("also-secret")) {
		t.Fatal("plaintext secret appears in the encrypted file")
	}

	// Reopen with the same passphrase.
	reopened, err := NewFileSecretStore(path, FileSecretStoreOptions{Passphrase: "router-passphrase"})
	if err != nil {
		t.Fatalf("reopen: %v", err)
	}
	got, found, err = reopened.Get("quark_cookie_src-1")
	if err != nil || !found || !bytes.Equal(got, secret) {
		t.Fatalf("reopened Get: found=%v err=%v got=%v", found, err, got)
	}

	if err := reopened.Delete("webdav_src-2"); err != nil {
		t.Fatalf("Delete: %v", err)
	}
	if err := reopened.Delete("webdav_src-2"); err != nil {
		t.Fatalf("Delete missing: %v", err)
	}
	reopenedAgain, err := NewFileSecretStore(path, FileSecretStoreOptions{Passphrase: "router-passphrase"})
	if err != nil {
		t.Fatal(err)
	}
	if _, found, err := reopenedAgain.Get("webdav_src-2"); err != nil || found {
		t.Fatalf("deleted key still present: found=%v err=%v", found, err)
	}
	if v, found, err := reopenedAgain.Get("quark_cookie_src-1"); err != nil || !found || !bytes.Equal(v, secret) {
		t.Fatalf("remaining key lost after delete: found=%v err=%v", found, err)
	}

	if _, err := NewFileSecretStore(path, FileSecretStoreOptions{Passphrase: "wrong-passphrase"}); err == nil {
		t.Fatal("wrong passphrase decrypted the store")
	}
}

func TestFileSecretStoreKeyFileAndRawKey(t *testing.T) {
	dir := t.TempDir()
	secretPath := filepath.Join(dir, "data", "credentials.enc")
	keyPath := filepath.Join(dir, "keys", "master.key")
	store, err := NewFileSecretStore(secretPath, FileSecretStoreOptions{KeyPath: keyPath})
	if err != nil {
		t.Fatalf("NewFileSecretStore: %v", err)
	}
	if err := store.Set("k", []byte("v")); err != nil {
		t.Fatal(err)
	}
	keyInfo, err := os.Stat(keyPath)
	if err != nil {
		t.Fatalf("key file not created: %v", err)
	}
	if perm := keyInfo.Mode().Perm(); perm != 0o600 {
		t.Errorf("key file mode = %o, want 600", perm)
	}
	key, err := os.ReadFile(keyPath)
	if err != nil {
		t.Fatal(err)
	}
	if len(key) != 32 {
		t.Fatalf("generated key length = %d, want 32", len(key))
	}

	reopened, err := NewFileSecretStore(secretPath, FileSecretStoreOptions{KeyPath: keyPath})
	if err != nil {
		t.Fatalf("reopen with key file: %v", err)
	}
	if v, found, err := reopened.Get("k"); err != nil || !found || string(v) != "v" {
		t.Fatalf("reopened Get: found=%v err=%v v=%q", found, err, v)
	}

	rawKey := bytes.Repeat([]byte{0x42}, 32)
	rawPath := filepath.Join(dir, "raw.enc")
	rawStore, err := NewFileSecretStore(rawPath, FileSecretStoreOptions{Key: rawKey})
	if err != nil {
		t.Fatalf("raw key store: %v", err)
	}
	if err := rawStore.Set("a", []byte("b")); err != nil {
		t.Fatal(err)
	}
	rawReopened, err := NewFileSecretStore(rawPath, FileSecretStoreOptions{Key: rawKey})
	if err != nil {
		t.Fatal(err)
	}
	if v, found, err := rawReopened.Get("a"); err != nil || !found || string(v) != "b" {
		t.Fatalf("raw key reopen: found=%v err=%v v=%q", found, err, v)
	}
	if _, err := NewFileSecretStore(rawPath, FileSecretStoreOptions{Key: []byte("short")}); err == nil {
		t.Fatal("short raw key was accepted")
	}
	otherKey := bytes.Repeat([]byte{0x43}, 32)
	if _, err := NewFileSecretStore(rawPath, FileSecretStoreOptions{Key: otherKey}); err == nil {
		t.Fatal("different raw key decrypted the store")
	}
	if _, err := NewFileSecretStore("", FileSecretStoreOptions{}); err == nil {
		t.Fatal("empty path was accepted")
	}
	if _, err := NewFileSecretStore(filepath.Join(dir, "corrupt.enc"), FileSecretStoreOptions{Passphrase: "p"}); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "corrupt.enc"), []byte("garbage"), 0o600); err != nil {
		t.Fatal(err)
	}
	if _, err := NewFileSecretStore(filepath.Join(dir, "corrupt.enc"), FileSecretStoreOptions{Passphrase: "p"}); err == nil {
		t.Fatal("corrupt store file was accepted")
	}
}

func TestFileSecretStoreConcurrentAccess(t *testing.T) {
	path := filepath.Join(t.TempDir(), "concurrent.enc")
	keyPath := filepath.Join(t.TempDir(), "k.key")
	store, err := NewFileSecretStore(path, FileSecretStoreOptions{KeyPath: keyPath})
	if err != nil {
		t.Fatal(err)
	}
	const writers = 6
	const perWriter = 10
	var wg sync.WaitGroup
	errCh := make(chan error, writers*2)
	for g := 0; g < writers; g++ {
		wg.Add(1)
		go func(g int) {
			defer wg.Done()
			for i := 0; i < perWriter; i++ {
				key := string(rune('a'+g)) + string(rune('0'+i%10)) + string(rune('0'+i/10))
				if err := store.Set(key, []byte("value-"+key)); err != nil {
					errCh <- err
					return
				}
				if _, _, err := store.Get(key); err != nil {
					errCh <- err
					return
				}
			}
		}(g)
	}
	wg.Wait()
	close(errCh)
	for err := range errCh {
		t.Fatalf("concurrent store error: %v", err)
	}
	reopened, err := NewFileSecretStore(path, FileSecretStoreOptions{KeyPath: keyPath})
	if err != nil {
		t.Fatalf("reopen after concurrent writes: %v", err)
	}
	for g := 0; g < writers; g++ {
		key := string(rune('a'+g)) + "00"
		value, found, err := reopened.Get(key)
		if err != nil || !found || string(value) != "value-"+key {
			t.Fatalf("reopened key %q: found=%v value=%q err=%v", key, found, value, err)
		}
	}
}
