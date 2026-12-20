package library

import (
	"context"
	"testing"
	"time"
)

func TestMergeScanServerSourceIsAuthoritative(t *testing.T) {
	lib := openWritable(t, newFixture(t, SchemaVersion, nil))
	ctx := context.Background()
	source := Source{ID: "src-server", Name: "软路由", Kind: "tingyu_server", ServerURL: "http://100.64.0.5:8787"}
	if err := lib.UpsertSource(ctx, source); err != nil {
		t.Fatalf("UpsertSource: %v", err)
	}
	first := ScannedTrack{
		FilePathOrURL: "tingyu://track-1",
		Title:         "旧标题", Artist: "旧歌手", Album: "旧专辑",
		Duration: 100 * time.Second, CoverArtPath: "old.jpg", CoverArtURL: "https://old.example/a.jpg",
		FileFormat: "flac",
	}
	if _, err := lib.MergeScan(ctx, source.ID, []ScannedTrack{first}, false); err != nil {
		t.Fatalf("first merge: %v", err)
	}
	// Simulate a local lyric cached on the desktop; a server scan must keep it.
	id := TrackID(source.ID, first.FilePathOrURL)
	if _, err := lib.ReplaceLyrics(ctx, id, "[00:01]本地缓存", ""); err != nil {
		t.Fatalf("cache lyrics: %v", err)
	}
	updated := first
	updated.Title = "新标题"
	updated.Artist = "新歌手"
	updated.Album = "新专辑"
	updated.Duration = 241 * time.Second
	updated.CoverArtPath = "new.jpg"
	updated.CoverArtURL = "https://new.example/b.jpg"
	updated.IsFavorite = true
	result, err := lib.MergeScan(ctx, source.ID, []ScannedTrack{updated}, true)
	if err != nil {
		t.Fatalf("second merge: %v", err)
	}
	if result.Updated != 1 || result.Removed != 0 {
		t.Fatalf("merge result = %+v", result)
	}
	track, found, err := lib.Track(ctx, id)
	if err != nil || !found {
		t.Fatalf("read track: found=%v err=%v", found, err)
	}
	if track.Title != "新标题" || track.Artist != "新歌手" || track.Album != "新专辑" ||
		track.Duration != 241*time.Second || track.CoverArtPath != "new.jpg" ||
		track.CoverArtURL != "https://new.example/b.jpg" || !track.IsFavorite {
		t.Fatalf("server metadata not authoritative: %+v", track)
	}
	if track.Lyrics != "[00:01]本地缓存" {
		t.Fatalf("local cached lyrics overwritten: %q", track.Lyrics)
	}
}

func TestMergeScanLocalSourceKeepsProtectedMetadata(t *testing.T) {
	lib := openWritable(t, newFixture(t, SchemaVersion, nil))
	ctx := context.Background()
	source := Source{ID: "src-local", Name: "本地", Kind: "local", LocalFolderPath: "/music"}
	if err := lib.UpsertSource(ctx, source); err != nil {
		t.Fatalf("UpsertSource: %v", err)
	}
	first := ScannedTrack{
		FilePathOrURL: "/music/a.flac", Title: "旧标题", Artist: "旧歌手", Album: "旧专辑",
		Duration: 100 * time.Second, CoverArtPath: "old.jpg", FileFormat: "flac",
	}
	if _, err := lib.MergeScan(ctx, source.ID, []ScannedTrack{first}, false); err != nil {
		t.Fatalf("first merge: %v", err)
	}
	updated := first
	updated.Title = "新标题"
	updated.Artist = "新歌手"
	updated.Album = "新专辑"
	updated.Duration = 241 * time.Second
	updated.CoverArtPath = "new.jpg"
	updated.IsFavorite = true
	if _, err := lib.MergeScan(ctx, source.ID, []ScannedTrack{updated}, true); err != nil {
		t.Fatalf("second merge: %v", err)
	}
	track, _, _ := lib.Track(ctx, TrackID(source.ID, first.FilePathOrURL))
	if track.Title != "旧标题" || track.Artist != "旧歌手" || track.Album != "旧专辑" ||
		track.CoverArtPath != "old.jpg" || track.IsFavorite {
		t.Fatalf("local source protection broken: %+v", track)
	}
	if track.Duration != 241*time.Second {
		t.Fatalf("duration = %v, want updated", track.Duration)
	}
}
