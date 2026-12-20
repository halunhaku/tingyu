package library

import (
	"context"
	"strings"
	"testing"
)

func TestMergeScanRefusesDeletedSource(t *testing.T) {
	lib := openWritable(t, newFixture(t, SchemaVersion, nil))
	ctx := context.Background()
	source := Source{ID: "src-delete", Name: "delete", Kind: "local", LocalFolderPath: "/music"}
	if err := lib.UpsertSource(ctx, source); err != nil {
		t.Fatalf("UpsertSource: %v", err)
	}
	if _, err := lib.DeleteSource(ctx, source.ID); err != nil {
		t.Fatalf("DeleteSource: %v", err)
	}
	_, err := lib.MergeScan(ctx, source.ID, []ScannedTrack{{
		FilePathOrURL: "/music/a.wav", Title: "A", Artist: "X", Album: "Y", FileFormat: "wav",
	}}, false)
	if err == nil || !strings.Contains(err.Error(), "not found") {
		t.Fatalf("MergeScan after delete = %v, want source-not-found error", err)
	}
	tracks, err := lib.Tracks(ctx)
	if err != nil {
		t.Fatalf("Tracks: %v", err)
	}
	if len(tracks) != 0 {
		t.Fatalf("orphan tracks inserted after delete: %+v", tracks)
	}
}
