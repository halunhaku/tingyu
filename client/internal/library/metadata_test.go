package library

import (
	"context"
	"errors"
	"testing"
)

func strPtr(value string) *string { return &value }

func TestUpdateTrackMetadataOverwritesFieldsAndClearsStaleCoverPath(t *testing.T) {
	lib := openWritable(t, tagsFixture(t))
	// Give "a" a cached cover path first, the way an enrichment pass would.
	if ok, err := lib.ApplyEnrichment(context.Background(), "a", EnrichmentFields{
		CoverArtPath: "old-cover.jpg", CoverArtURL: "https://old.example/cover.jpg",
	}); err != nil || !ok {
		t.Fatalf("seed cover: ok=%v err=%v", ok, err)
	}
	beforeRevision := lib.Revision()
	beforeRow := lib.RowRevision("a")

	// Manual edits replace existing non-empty values, unlike ApplyEnrichment.
	changed, err := lib.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{
		Title:       strPtr(" 晴天 (Live) "),
		Artist:      strPtr("周杰伦"),
		Album:       strPtr("叶惠美"),
		CoverArtURL: strPtr("https://new.example/cover.png"),
	})
	if err != nil || !changed {
		t.Fatalf("changed=%v err=%v", changed, err)
	}
	track, found, err := lib.Track(context.Background(), "a")
	if err != nil || !found {
		t.Fatalf("read a: found=%v err=%v", found, err)
	}
	if track.Title != "晴天 (Live)" || track.Artist != "周杰伦" || track.Album != "叶惠美" {
		t.Fatalf("metadata not overwritten: %+v", track)
	}
	if track.CoverArtURL != "https://new.example/cover.png" {
		t.Fatalf("cover_art_url = %q", track.CoverArtURL)
	}
	if track.CoverArtPath != "" {
		t.Fatalf("stale cover_art_path = %q, want cleared", track.CoverArtPath)
	}
	if lib.Revision() <= beforeRevision || lib.RowRevision("a") <= beforeRow {
		t.Fatalf("revisions did not bump: rev %d→%d row %d→%d",
			beforeRevision, lib.Revision(), beforeRow, lib.RowRevision("a"))
	}

	// Partial patch leaves untouched fields alone; clearing cover_art_url keeps
	// everything else and is idempotent.
	changed, err = lib.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{
		CoverArtURL: strPtr(""),
	})
	if err != nil || !changed {
		t.Fatalf("clear url changed=%v err=%v", changed, err)
	}
	again, err := lib.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{
		CoverArtURL: strPtr(""),
	})
	if err != nil || again {
		t.Fatalf("idempotent clear changed=%v err=%v", again, err)
	}
	track, _, _ = lib.Track(context.Background(), "a")
	if track.Title != "晴天 (Live)" || track.Artist != "周杰伦" || track.CoverArtURL != "" {
		t.Fatalf("partial patch damaged other fields: %+v", track)
	}
}

func TestUpdateTrackMetadataValidationAndReadOnly(t *testing.T) {
	lib := openWritable(t, tagsFixture(t))
	if _, err := lib.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{
		Title: strPtr("   "),
	}); !errors.Is(err, ErrEmptyTitle) {
		t.Fatalf("empty title err = %v, want ErrEmptyTitle", err)
	}
	if _, err := lib.UpdateTrackMetadata(context.Background(), "missing", TrackMetadataPatch{
		Artist: strPtr("x"),
	}); err == nil {
		t.Fatal("unknown track must fail")
	}
	if changed, err := lib.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{}); err != nil || changed {
		t.Fatalf("empty patch changed=%v err=%v", changed, err)
	}
	readOnly, err := Open(context.Background(), lib.Path())
	if err != nil {
		t.Fatal(err)
	}
	defer readOnly.Close()
	if _, err := readOnly.UpdateTrackMetadata(context.Background(), "a", TrackMetadataPatch{
		Artist: strPtr("x"),
	}); err == nil {
		t.Fatal("read-only update must fail")
	}
}
