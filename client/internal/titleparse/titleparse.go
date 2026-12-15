package titleparse

// Package titleparse is SmartTitleParser, ported from
// app/lib/sources/scraper/smart_title_parser.dart. It lives on its own so both
// the remote sources (which see file names) and the metadata enricher (which
// cleans them) can use it without depending on each other.
//
// A remote source only has file names, so this is the input metadata
// enrichment works on. The "second part is the artist" special case is this
// library's naming habit (`歌手 - 歌名 - 专辑` and `歌名 - 周杰伦` mixed), not a
// general rule: the Dart implementation says so and the port keeps it.

import (
	"html"
	"regexp"
	"strings"
)

// Placeholder metadata the library schema uses for unknowns.
const (
	UnknownArtist = "未知艺术家"
	UnknownAlbum  = "未知专辑"
	// WebDAVAlbum and QuarkAlbum are the placeholder albums the two sources
	// write when the file name carries none (webdav_client.dart and
	// quark_drive_client.dart).
	WebDAVAlbum = "WebDAV 曲库"
	QuarkAlbum  = "夸克曲库"
)

// ParsedSongInfo is what a file name could be split into.
type ParsedSongInfo struct {
	Title  string
	Artist string
	Album  string
	// AmbiguousOrder is true when a two-part name was split into
	// Artist/Title without a known-artist hint, so the two may be swapped.
	AmbiguousOrder bool
}

var noisePatterns = []*regexp.Regexp{
	regexp.MustCompile(`(?i)\s*\[(?:HQ|SQ|FLAC|Hi-Res|320k|128k|\d+kbps|无损|高品质|现场|Live|官方|伴奏|Remix).*?\]`),
	regexp.MustCompile(`(?i)\s*\((?:HQ|SQ|FLAC|Hi-Res|320k|128k|\d+kbps|无损|高品质|现场|Live|伴奏|Remix|韩语中字|live版).*?\)`),
	regexp.MustCompile(`(?i)[-_](?:320k|128k|flac|hq|sq)`),
}

// noiseAlbumPattern matches a whole segment that is only a quality/version
// tag, so such a segment is dropped instead of becoming the Album.
var noiseAlbumPattern = regexp.MustCompile(`(?i)^(?:HQ|SQ|FLAC|Hi-?Res|HR|320k|128k|192k|256k|\d+kbps|无损|高品质|高品|母带|超品)$`)

var (
	leadingNumberPattern = regexp.MustCompile(`^\s*\d{1,3}\s*[-._\s]\s*`)
	edgePunctuation      = regexp.MustCompile(`^[.\s_-]+|[.\s_-]+$`)
	partSeparator        = regexp.MustCompile(`[-_|]`)
)

// audioExtensions are the extensions the parser strips before splitting. They
// mirror the Dart list (which is a subset check, not the scanner's set).
var audioExtensions = map[string]bool{
	"mp3": true, "flac": true, "m4a": true, "aac": true, "wav": true,
	"ogg": true, "opus": true, "aiff": true, "alac": true,
}

// ParseFilename parses `歌手 - 歌名 - 专辑`, `歌名 - 周杰伦`, `01. 歌名` and the
// rest of the same conventions.
func ParseFilename(filename string) ParsedSongInfo {
	clean := html.UnescapeString(filename)

	// 1. Drop the extension when the caller left it on.
	if dot := strings.LastIndex(clean, "."); dot > 0 && dot >= len(clean)-5 {
		if audioExtensions[strings.ToLower(clean[dot+1:])] {
			clean = clean[:dot]
		}
	}

	// 2. Drop a leading track number.
	clean = StripLeadingNumbers(clean)

	// 3. Split on the separators, cleaning each part.
	raw := partSeparator.Split(clean, -1)
	parts := make([]string, 0, len(raw))
	for _, part := range raw {
		cleaned := CleanPart(part)
		if cleaned != "" {
			parts = append(parts, cleaned)
		}
	}

	// Drop segments that are only a quality/version tag (e.g. `HQ` in
	// `清透 - 陈粒 - HQ`) so they never leak into Album.
	kept := make([]string, 0, len(parts))
	for _, part := range parts {
		if !IsNoiseAlbum(part) {
			kept = append(kept, part)
		}
	}
	parts = kept

	switch {
	case len(parts) >= 3:
		if looksLikeKnownArtist(parts[1]) {
			// 歌名 - 艺术家 - 专辑
			return ParsedSongInfo{Title: parts[0], Artist: parts[1], Album: parts[2]}
		}
		// 艺术家 - 歌名 - 专辑/版本
		return ParsedSongInfo{
			Title:  StripLeadingNumbers(parts[1]),
			Artist: StripLeadingNumbers(parts[0]),
			Album:  CleanPart(parts[2]),
		}
	case len(parts) == 2:
		if looksLikeKnownArtist(parts[1]) {
			// 歌名 - 艺术家
			return ParsedSongInfo{
				Title:  StripLeadingNumbers(parts[0]),
				Artist: StripLeadingNumbers(parts[1]),
				Album:  UnknownAlbum,
			}
		}
		// 艺术家 - 歌名 (could equally be 歌名 - 艺术家; the enricher retries).
		return ParsedSongInfo{
			Title:          StripLeadingNumbers(parts[1]),
			Artist:         StripLeadingNumbers(parts[0]),
			Album:          UnknownAlbum,
			AmbiguousOrder: true,
		}
	case len(parts) == 1:
		return ParsedSongInfo{Title: parts[0], Artist: UnknownArtist, Album: UnknownAlbum}
	}
	return ParsedSongInfo{Title: CleanPart(clean), Artist: UnknownArtist, Album: UnknownAlbum}
}

// looksLikeKnownArtist keeps only the Dart implementation's rule: 周杰伦 and
// the 周杰 prefix. General artist detection belongs to metadata enrichment.
func looksLikeKnownArtist(part string) bool {
	value := strings.TrimSpace(part)
	return value == "周杰伦" || value == "周杰倫" || strings.Contains(value, "周杰")
}

// IsNoiseAlbum reports whether s is a pure audio quality/version tag
// (HQ, SQ, FLAC, Hi-Res, 320k, 无损, ...). Such a segment should never
// become the Album of a parsed file name.
func IsNoiseAlbum(s string) bool {
	value := trimPunctuation(strings.TrimSpace(s))
	if value == "" {
		return false
	}
	return noiseAlbumPattern.MatchString(value)
}

// CleanPart trims edge punctuation and strips bitrate/quality annotations.
func CleanPart(input string) string {
	value := trimPunctuation(html.UnescapeString(input))
	for _, pattern := range noisePatterns {
		value = pattern.ReplaceAllString(value, "")
	}
	return trimPunctuation(value)
}

// StripLeadingNumbers removes `01. ` / `3 - ` / `12_` prefixes.
func StripLeadingNumbers(input string) string {
	return trimPunctuation(leadingNumberPattern.ReplaceAllString(input, ""))
}

func trimPunctuation(value string) string {
	return edgePunctuation.ReplaceAllString(value, "")
}
