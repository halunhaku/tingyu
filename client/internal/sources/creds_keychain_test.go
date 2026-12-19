//go:build !tingyu_headless

package sources

import (
	"errors"
	"strings"
	"testing"

	"github.com/egoist/mygo"
)

func TestKeychainShardsLongSecrets(t *testing.T) {
	if testing.Short() {
		t.Skip("keychain test skipped in -short")
	}
	store := Keychain{Service: "com.halunhaku.tingyu.sources.test"}
	key := "quark_cookie_test-shard"
	value := []byte(strings.Repeat("cookie=value;", 500)) // ~6500 B, above mygo's 2560
	t.Cleanup(func() { _ = store.Delete(key) })
	if err := store.Set(key, value); err != nil {
		t.Skipf("keychain unavailable on this machine: %v", err)
	}
	got, found, err := store.Get(key)
	if err != nil || !found {
		t.Fatalf("Get: found=%v err=%v", found, err)
	}
	if string(got) != string(value) {
		t.Fatalf("sharded secret came back as %d bytes, want %d", len(got), len(value))
	}
	// The manifest is not the secret: the first shard must exist separately.
	module := mygo.Secrets.Service(store.Service)
	first, err := module.Get(shardKey(key, 0))
	if err != nil || len(first) == 0 {
		t.Fatalf("shard 0 missing: %v", err)
	}
	if len(first) > mygo.MaxSecretSize {
		t.Fatalf("shard is %d B, above mygo's limit", len(first))
	}
	// Shrinking must drop the old shards, not append them.
	if err := store.Set(key, []byte("short")); err != nil {
		t.Fatalf("shorten: %v", err)
	}
	got, found, err = store.Get(key)
	if err != nil || !found || string(got) != "short" {
		t.Fatalf("after shrink: got %q found=%v err=%v", got, found, err)
	}
	if _, err := module.Get(shardKey(key, 0)); !errors.Is(err, mygo.ErrSecretNotFound) {
		t.Fatalf("stale shard 0 survived: %v", err)
	}
}
