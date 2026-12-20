package sources

// Credential storage abstractions shared by every build.
//
// SecretStore is the small surface the rest of the source layer uses; the
// concrete stores are the desktop Keychain (creds.go, mygo.Secrets), the
// headless FileSecretStore (file_creds.go) and the in-process MemoryStore.
// Values are bytes so a Cookie is stored verbatim (parsing happens after the
// read).

import (
	"errors"
	"strconv"
	"strings"
	"sync/atomic"
)

// DefaultKeychainService is the Keychain service of the Go client.
const DefaultKeychainService = "com.halunhaku.tingyu.sources"

// secretChunkSize is the largest value stored in one Keychain item. It is
// below mygo.MaxSecretSize (2560) on purpose: the manifest line and a BOM-free
// re-encode still fit.
const secretChunkSize = 2400

// manifestPrefix marks a stored value as a shard manifest.
const manifestPrefix = "tingyu-shards:"

// SecretStore is the small surface of a credential store. Values are bytes so
// a Cookie is stored verbatim (parsing happens after the read).
type SecretStore interface {
	// Get returns the value and whether it exists.
	Get(key string) ([]byte, bool, error)
	Set(key string, value []byte) error
	Delete(key string) error
}

func shardKey(key string, index int) string {
	return key + "#" + strconv.Itoa(index)
}

// parseManifest recognizes a shard manifest.
func parseManifest(value []byte) (int, bool) {
	text := string(value)
	if !strings.HasPrefix(text, manifestPrefix) {
		return 0, false
	}
	count, err := strconv.Atoi(strings.TrimSpace(strings.TrimPrefix(text, manifestPrefix)))
	if err != nil || count <= 0 {
		return 0, false
	}
	return count, true
}

// MemoryStore is an in-process SecretStore for tests and for acceptance runs
// that must not touch the user's real Keychain. It never writes a file.
type MemoryStore struct {
	values map[string][]byte
}

// NewMemoryStore returns an empty store.
func NewMemoryStore() *MemoryStore {
	return &MemoryStore{values: map[string][]byte{}}
}

func (m *MemoryStore) Get(key string) ([]byte, bool, error) {
	value, ok := m.values[key]
	return value, ok, nil
}

func (m *MemoryStore) Set(key string, value []byte) error {
	if m.values == nil {
		m.values = map[string][]byte{}
	}
	m.values[key] = append([]byte(nil), value...)
	return nil
}

func (m *MemoryStore) Delete(key string) error {
	delete(m.values, key)
	return nil
}

// Credentials is the credential API the rest of M3 uses. It also counts
// writes, so a cached source adapter built with an old password or a revoked
// Cookie is dropped (the Flutter client's credentialEpoch).
type Credentials struct {
	store SecretStore
	epoch atomic.Uint64
}

// NewCredentials wraps a store.
func NewCredentials(store SecretStore) *Credentials {
	if store == nil {
		store = defaultSecretStore()
	}
	return &Credentials{store: store}
}

// Epoch increases on every credential write.
func (c *Credentials) Epoch() uint64 { return c.epoch.Load() }

// Key names are the Flutter client's account names (secure_store.dart's
// accountFor), so a future migration of Keychain items would line up.
func webDAVPasswordKey(sourceID string) string    { return "webdav_password_" + sourceID }
func quarkCookieKey(sourceID string) string       { return "quark_cookie_" + sourceID }
func tingyuServerTokenKey(sourceID string) string { return "tingyu_server_token_" + sourceID }

// WebDAVPassword returns the stored password and whether it exists.
func (c *Credentials) WebDAVPassword(sourceID string) (string, bool, error) {
	return c.read(webDAVPasswordKey(sourceID))
}

// SetWebDAVPassword stores the password for a source.
func (c *Credentials) SetWebDAVPassword(sourceID, password string) error {
	return c.write(webDAVPasswordKey(sourceID), password)
}

// QuarkCookie returns the stored Cookie header and whether it exists.
func (c *Credentials) QuarkCookie(sourceID string) (string, bool, error) {
	return c.read(quarkCookieKey(sourceID))
}

// SetQuarkCookie stores the Cookie header for a source.
func (c *Credentials) SetQuarkCookie(sourceID, cookie string) error {
	return c.write(quarkCookieKey(sourceID), cookie)
}

// DeleteQuarkCookie removes a source's Cookie (re-login starts clean).
func (c *Credentials) DeleteQuarkCookie(sourceID string) error {
	c.epoch.Add(1)
	return c.store.Delete(quarkCookieKey(sourceID))
}

// DeleteWebDAVPassword removes a source's password.
func (c *Credentials) DeleteWebDAVPassword(sourceID string) error {
	c.epoch.Add(1)
	return c.store.Delete(webDAVPasswordKey(sourceID))
}

// TingyuServerToken returns the stored access token of a tingyu_server source.
func (c *Credentials) TingyuServerToken(sourceID string) (string, bool, error) {
	return c.read(tingyuServerTokenKey(sourceID))
}

// SetTingyuServerToken stores the access token for a tingyu_server source.
func (c *Credentials) SetTingyuServerToken(sourceID, token string) error {
	return c.write(tingyuServerTokenKey(sourceID), token)
}

// DeleteTingyuServerToken removes a source's access token.
func (c *Credentials) DeleteTingyuServerToken(sourceID string) error {
	c.epoch.Add(1)
	return c.store.Delete(tingyuServerTokenKey(sourceID))
}

func (c *Credentials) read(key string) (string, bool, error) {
	value, found, err := c.store.Get(key)
	if err != nil {
		return "", false, err
	}
	if !found {
		return "", false, nil
	}
	return strings.TrimSpace(string(value)), true, nil
}

func (c *Credentials) write(key, value string) error {
	value = strings.TrimSpace(value)
	if value == "" {
		return errors.New("凭据为空，未写入钥匙串")
	}
	if err := c.store.Set(key, []byte(value)); err != nil {
		return err
	}
	c.epoch.Add(1)
	return nil
}
