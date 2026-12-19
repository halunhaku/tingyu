package library

import (
	"context"
	"errors"
	"fmt"
	"strings"
)

// TrackMetadataPatch is a manual edit of a track's display metadata. Nil means
// "leave the column untouched"; a non-nil empty string clears the field (title
// excepted, which must not be empty). This is the human override path, so it
// deliberately differs from ApplyEnrichment's minimal-write rule: an edit may
// overwrite a non-empty title, artist, album or cover URL.
type TrackMetadataPatch struct {
	Title       *string
	Artist      *string
	Album       *string
	CoverArtURL *string
}

// Empty reports that no field was supplied.
func (p TrackMetadataPatch) Empty() bool {
	return p.Title == nil && p.Artist == nil && p.Album == nil && p.CoverArtURL == nil
}

// ErrEmptyTitle rejects a manual edit that would leave the track untitled.
var ErrEmptyTitle = errors.New("library: track title cannot be empty")

// UpdateTrackMetadata overwrites the supplied metadata fields on one track and
// reports whether the row changed. Unlike ApplyEnrichment:
//   - supplied values are written even when the row already has a non-empty
//     value (the user is correcting a wrong tag or placeholder), and
//   - supplying a non-empty cover_art_url clears any stale content-addressed
//     cover_art_path so the cover endpoint follows the new URL instead of the
//     old cached file. Supplying an empty cover_art_url clears the URL only and
//     leaves a valid local cover in place.
//
// Every real change bumps the library and row revision, so clients refresh the
// same way they do after an enrichment pass.
func (l *Library) UpdateTrackMetadata(ctx context.Context, id string, patch TrackMetadataPatch) (bool, error) {
	if !l.writes {
		return false, errors.New("library: connection is read-only")
	}
	id = strings.TrimSpace(id)
	if id == "" {
		return false, errors.New("library: metadata update needs a track id")
	}
	if patch.Empty() {
		return false, nil
	}
	if patch.Title != nil && strings.TrimSpace(*patch.Title) == "" {
		return false, ErrEmptyTitle
	}
	current, found, err := l.Track(ctx, id)
	if err != nil {
		return false, err
	}
	if !found {
		return false, fmt.Errorf("library: metadata update for unknown track %s", id)
	}
	sets := make([]string, 0, 5)
	args := make([]any, 0, 6)
	add := func(column, value, existing string) {
		if value != existing {
			sets = append(sets, column+" = ?")
			args = append(args, value)
		}
	}
	if patch.Title != nil {
		add("title", strings.TrimSpace(*patch.Title), current.Title)
	}
	if patch.Artist != nil {
		add("artist", strings.TrimSpace(*patch.Artist), current.Artist)
	}
	if patch.Album != nil {
		add("album", strings.TrimSpace(*patch.Album), current.Album)
	}
	if patch.CoverArtURL != nil {
		url := strings.TrimSpace(*patch.CoverArtURL)
		if url != current.CoverArtURL {
			sets = append(sets, "cover_art_url = ?")
			args = append(args, nullableString(url))
			// A new non-empty URL replaces any stale cached file, so the cover
			// endpoint follows the URL from now on.
			if url != "" && current.CoverArtPath != "" {
				sets = append(sets, "cover_art_path = NULL")
			}
		}
	}
	if len(sets) == 0 {
		return false, nil
	}
	args = append(args, id)
	result, err := l.db.Execute(ctx, `UPDATE tracks SET `+strings.Join(sets, ", ")+` WHERE id = ?`, args...)
	if err != nil {
		return false, fmt.Errorf("library: update metadata %s: %w", id, err)
	}
	changed := result.Changes > 0
	if changed {
		l.bump(id)
	}
	return changed, nil
}
