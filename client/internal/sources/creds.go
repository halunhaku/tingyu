//go:build !tingyu_headless

package sources

// Desktop credential storage: macOS Keychain through mygo.Secrets.
//
// Choice of implementation: mygo.Secrets, which is the same Security.framework
// generic-password API through purego — no cgo, so the CGO_ENABLED=0 rule holds,
// and no secret ever passes through a command line where `ps` could show it
// (the `security` CLI alternative would). The service name is fixed instead of
// the app identifier so the acceptance harness and tests address the same
// items as the app.
//
// mygo.Secrets caps one item at 2560 bytes (the Windows Credential Manager's
// limit, which mygo applies everywhere). A Quark Cookie can exceed that, so
// values are sharded under `<key>#0..#n-1` with a manifest in `<key>`; the
// shard size leaves headroom for the manifest sentence and for values that
// grow a little between reads.
//
// No plaintext fallback exists on the desktop build: the Flutter client had a
// 0600 file for unsigned development builds, and plan §2.1 #7 drops it for
// this stack. The headless build uses FileSecretStore instead, since an
// OpenWrt router has no Keychain.

import (
	"errors"
	"fmt"
	"strconv"
	"strings"

	"github.com/egoist/mygo"
)

// defaultSecretStore is the desktop default: the login Keychain.
func defaultSecretStore() SecretStore { return Keychain{} }

// Keychain is the login Keychain of the user, addressed through mygo.Secrets.
type Keychain struct {
	// Service overrides DefaultKeychainService (tests use a throwaway one).
	Service string
}

func (k Keychain) service() string {
	if strings.TrimSpace(k.Service) != "" {
		return k.Service
	}
	return DefaultKeychainService
}

// Get returns the secret under key, joining shards when it was split.
func (k Keychain) Get(key string) ([]byte, bool, error) {
	module := mygo.Secrets.Service(k.service())
	raw, err := module.Get(key)
	if errors.Is(err, mygo.ErrSecretNotFound) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, fmt.Errorf("keychain: read %s: %w", key, err)
	}
	count, sharded := parseManifest(raw)
	if !sharded {
		return raw, true, nil
	}
	joined := make([]byte, 0, len(raw))
	for i := 0; i < count; i++ {
		chunk, chunkErr := module.Get(shardKey(key, i))
		if errors.Is(chunkErr, mygo.ErrSecretNotFound) {
			return nil, false, fmt.Errorf("keychain: %s is missing shard %d of %d", key, i, count)
		}
		if chunkErr != nil {
			return nil, false, fmt.Errorf("keychain: read %s#%d: %w", key, i, chunkErr)
		}
		joined = append(joined, chunk...)
	}
	return joined, true, nil
}

// Set stores value, replacing any earlier value and stale shards.
func (k Keychain) Set(key string, value []byte) error {
	module := mygo.Secrets.Service(k.service())
	// Clear the shards of a previous split value first, so shrinking a Cookie
	// cannot leave an old tail behind that a later read would append.
	previous, err := module.Get(key)
	if err != nil && !errors.Is(err, mygo.ErrSecretNotFound) {
		return fmt.Errorf("keychain: read %s: %w", key, err)
	}
	if count, sharded := parseManifest(previous); sharded {
		for i := 0; i < count; i++ {
			_ = module.Delete(shardKey(key, i))
		}
	}
	if len(value) <= secretChunkSize {
		if err := module.Set(key, value); err != nil {
			return fmt.Errorf("keychain: write %s: %w", key, err)
		}
		return nil
	}
	count := (len(value) + secretChunkSize - 1) / secretChunkSize
	for i := 0; i < count; i++ {
		start := i * secretChunkSize
		end := start + secretChunkSize
		if end > len(value) {
			end = len(value)
		}
		if err := module.Set(shardKey(key, i), value[start:end]); err != nil {
			return fmt.Errorf("keychain: write %s#%d: %w", key, i, err)
		}
	}
	manifest := []byte(manifestPrefix + strconv.Itoa(count))
	if err := module.Set(key, manifest); err != nil {
		return fmt.Errorf("keychain: write %s manifest: %w", key, err)
	}
	return nil
}

// Delete removes the secret and any shards.
func (k Keychain) Delete(key string) error {
	module := mygo.Secrets.Service(k.service())
	if previous, err := module.Get(key); err == nil {
		if count, sharded := parseManifest(previous); sharded {
			for i := 0; i < count; i++ {
				if err := module.Delete(shardKey(key, i)); err != nil && !errors.Is(err, mygo.ErrSecretNotFound) {
					return fmt.Errorf("keychain: delete %s#%d: %w", key, i, err)
				}
			}
		}
	}
	if err := module.Delete(key); err != nil {
		return fmt.Errorf("keychain: delete %s: %w", key, err)
	}
	return nil
}
