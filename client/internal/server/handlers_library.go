package server

import (
	"context"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/halunhaku/tingyu/client/internal/library"
)

func parseSortField(raw string) (library.SortField, *requestError) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "title":
		return library.SortTitle, nil
	case "artist":
		return library.SortArtist, nil
	case "album":
		return library.SortAlbum, nil
	case "duration":
		return library.SortDuration, nil
	case "added":
		return library.SortAdded, nil
	default:
		return library.SortTitle, badValidation("sort 参数无效")
	}
}

func parseOrder(raw string) (desc bool, err *requestError) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "asc":
		return false, nil
	case "desc":
		return true, nil
	default:
		return false, badValidation("order 参数无效")
	}
}

func (s *Server) handleListTracks(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	limit, offset, reqErr := parseLimitOffset(r, 50, 500)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	favorite, reqErr := parseBoolQuery(r, "favorite")
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	sortField, reqErr := parseSortField(r.URL.Query().Get("sort"))
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	desc, reqErr := parseOrder(r.URL.Query().Get("order"))
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := library.TrackQuery{
		SourceID: r.URL.Query().Get("source_id"),
		Album:    r.URL.Query().Get("album"),
		Artist:   r.URL.Query().Get("artist"),
		Favorite: favorite,
		Search:   r.URL.Query().Get("q"),
		Sort:     sortField,
		Desc:     desc,
		Limit:    limit,
		Offset:   offset,
	}
	tracks, err := lib.TracksPage(r.Context(), query)
	if err != nil {
		s.logger.Error("query tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	total, err := lib.CountTracks(r.Context(), query)
	if err != nil {
		s.logger.Error("count tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目总数失败")
		return
	}
	writeJSON(w, r, http.StatusOK, pageEnvelope[trackJSON]{
		Items:  tracksJSONOf(tracks, false),
		Total:  total,
		Limit:  limit,
		Offset: offset,
	})
}

func (s *Server) handleTrackDetail(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		s.logger.Error("track detail", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	writeJSON(w, r, http.StatusOK, trackJSONOf(track, true))
}

// coverTrackIndexes resolves the cover track for album and artist cards with
// one query over the distinct cover names instead of one full track query per
// card (the old N+1).
func (s *Server) coverTrackIndexes(ctx context.Context, albumCovers, artistCovers []string) (map[string]string, map[string]string) {
	all := make([]string, 0, len(albumCovers)+len(artistCovers))
	all = append(all, albumCovers...)
	all = append(all, artistCovers...)
	refs, err := s.lib.TracksWithCovers(ctx, all)
	if err != nil {
		return map[string]string{}, map[string]string{}
	}
	albumIndex := map[string]string{}
	artistIndex := map[string]string{}
	display := func(v, placeholder string) string {
		if strings.TrimSpace(v) == "" {
			return placeholder
		}
		return v
	}
	for _, ref := range refs {
		artist := display(ref.Artist, library.UnknownArtist)
		album := display(ref.Album, library.UnknownAlbum)
		albumKey := artist + "\x00" + album + "\x00" + ref.Cover
		if current, ok := albumIndex[albumKey]; !ok || ref.ID < current {
			albumIndex[albumKey] = ref.ID
		}
		artistKey := artist + "\x00" + ref.Cover
		if current, ok := artistIndex[artistKey]; !ok || ref.ID < current {
			artistIndex[artistKey] = ref.ID
		}
	}
	return albumIndex, artistIndex
}

func albumCoverKey(artist, album, cover string) string {
	return artist + "\x00" + album + "\x00" + cover
}

func artistCoverKey(artist, cover string) string {
	return artist + "\x00" + cover
}

func (s *Server) albumsJSON(ctx context.Context, albums []library.AlbumSummary) []albumJSON {
	covers := make([]string, 0, len(albums))
	for _, album := range albums {
		if album.Cover != "" {
			covers = append(covers, album.Cover)
		}
	}
	albumIndex, _ := s.coverTrackIndexes(ctx, covers, nil)
	out := make([]albumJSON, 0, len(albums))
	for _, album := range albums {
		var id *string
		if album.Cover != "" {
			if trackID, ok := albumIndex[albumCoverKey(album.Artist, album.Name, album.Cover)]; ok {
				value := trackID
				id = &value
			}
		}
		out = append(out, albumJSON{
			Name:         album.Name,
			Artist:       album.Artist,
			Year:         album.Year,
			TrackCount:   album.TrackCount,
			DurationMs:   durationMs(album.Duration),
			CoverArtPath: album.Cover,
			CoverTrackID: id,
		})
	}
	return out
}

func (s *Server) artistsJSON(ctx context.Context, artists []library.ArtistSummary) []artistJSON {
	covers := make([]string, 0, len(artists))
	for _, artist := range artists {
		if artist.Cover != "" {
			covers = append(covers, artist.Cover)
		}
	}
	_, artistIndex := s.coverTrackIndexes(ctx, nil, covers)
	out := make([]artistJSON, 0, len(artists))
	for _, artist := range artists {
		var id *string
		if artist.Cover != "" {
			if trackID, ok := artistIndex[artistCoverKey(artist.Name, artist.Cover)]; ok {
				value := trackID
				id = &value
			}
		}
		out = append(out, artistJSON{
			Name:         artist.Name,
			TrackCount:   artist.TrackCount,
			AlbumCount:   artist.AlbumCount,
			DurationMs:   durationMs(artist.Duration),
			CoverArtPath: artist.Cover,
			CoverTrackID: id,
		})
	}
	return out
}

func (s *Server) handleListAlbums(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	limit, offset, reqErr := parseLimitOffset(r, 50, 500)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	favorite, reqErr := parseBoolQuery(r, "favorite")
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := library.AlbumQuery{
		SourceID: r.URL.Query().Get("source_id"),
		Artist:   r.URL.Query().Get("artist"),
		Favorite: favorite,
		Search:   r.URL.Query().Get("q"),
		Limit:    limit,
		Offset:   offset,
	}
	albums, err := lib.AlbumsPage(r.Context(), query)
	if err != nil {
		s.logger.Error("query albums", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取专辑失败")
		return
	}
	total, err := lib.CountAlbums(r.Context(), query)
	if err != nil {
		s.logger.Error("count albums", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取专辑总数失败")
		return
	}
	writeJSON(w, r, http.StatusOK, pageEnvelope[albumJSON]{
		Items:  s.albumsJSON(r.Context(), albums),
		Total:  total,
		Limit:  limit,
		Offset: offset,
	})
}

func (s *Server) handleAlbumTracks(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	album := r.URL.Query().Get("album")
	if strings.TrimSpace(album) == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "缺少 album 参数")
		return
	}
	limit, offset, reqErr := parseLimitOffset(r, 50, 500)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	sortRaw := r.URL.Query().Get("sort")
	if strings.TrimSpace(sortRaw) == "" {
		sortRaw = "album"
	}
	sortField, reqErr := parseSortField(sortRaw)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	desc, reqErr := parseOrder(r.URL.Query().Get("order"))
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := library.TrackQuery{
		Album:  album,
		Artist: r.URL.Query().Get("artist"),
		Sort:   sortField,
		Desc:   desc,
		Limit:  limit,
		Offset: offset,
	}
	tracks, err := lib.TracksPage(r.Context(), query)
	if err != nil {
		s.logger.Error("album tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取专辑曲目失败")
		return
	}
	total, err := lib.CountTracks(r.Context(), query)
	if err != nil {
		s.logger.Error("count album tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目总数失败")
		return
	}
	writeJSON(w, r, http.StatusOK, pageEnvelope[trackJSON]{
		Items:  tracksJSONOf(tracks, false),
		Total:  total,
		Limit:  limit,
		Offset: offset,
	})
}

func (s *Server) handleListArtists(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	limit, offset, reqErr := parseLimitOffset(r, 50, 500)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := library.ArtistQuery{
		SourceID: r.URL.Query().Get("source_id"),
		Search:   r.URL.Query().Get("q"),
		Limit:    limit,
		Offset:   offset,
	}
	artists, err := lib.ArtistsPage(r.Context(), query)
	if err != nil {
		s.logger.Error("query artists", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取艺术家失败")
		return
	}
	total, err := lib.CountArtists(r.Context(), query)
	if err != nil {
		s.logger.Error("count artists", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取艺术家总数失败")
		return
	}
	writeJSON(w, r, http.StatusOK, pageEnvelope[artistJSON]{
		Items:  s.artistsJSON(r.Context(), artists),
		Total:  total,
		Limit:  limit,
		Offset: offset,
	})
}

func (s *Server) handleArtistTracks(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	artist := r.URL.Query().Get("artist")
	if strings.TrimSpace(artist) == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "缺少 artist 参数")
		return
	}
	limit, offset, reqErr := parseLimitOffset(r, 50, 500)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	sortRaw := r.URL.Query().Get("sort")
	if strings.TrimSpace(sortRaw) == "" {
		sortRaw = "album"
	}
	sortField, reqErr := parseSortField(sortRaw)
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	desc, reqErr := parseOrder(r.URL.Query().Get("order"))
	if reqErr != nil {
		reqErr.write(w, r)
		return
	}
	query := library.TrackQuery{
		Artist: artist,
		Sort:   sortField,
		Desc:   desc,
		Limit:  limit,
		Offset: offset,
	}
	tracks, err := lib.TracksPage(r.Context(), query)
	if err != nil {
		s.logger.Error("artist tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取艺术家曲目失败")
		return
	}
	total, err := lib.CountTracks(r.Context(), query)
	if err != nil {
		s.logger.Error("count artist tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目总数失败")
		return
	}
	writeJSON(w, r, http.StatusOK, pageEnvelope[trackJSON]{
		Items:  tracksJSONOf(tracks, false),
		Total:  total,
		Limit:  limit,
		Offset: offset,
	})
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	q := r.URL.Query().Get("q")
	limit := 20
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		value, err := strconv.Atoi(raw)
		if err != nil {
			writeError(w, r, http.StatusBadRequest, errInvalidRequest, "limit 必须是整数")
			return
		}
		if value < 1 || value > 100 {
			writeError(w, r, http.StatusBadRequest, errValidation, "limit 必须在 1 到 100 之间")
			return
		}
		limit = value
	}
	if strings.TrimSpace(q) == "" {
		writeJSON(w, r, http.StatusOK, map[string]any{
			"query":   q,
			"tracks":  []trackJSON{},
			"albums":  []albumJSON{},
			"artists": []artistJSON{},
		})
		return
	}
	tracks, err := lib.TracksPage(r.Context(), library.TrackQuery{Search: q, Sort: library.SortTitle, Limit: limit})
	if err != nil {
		s.logger.Error("search tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "搜索曲目失败")
		return
	}
	albums, err := lib.AlbumsPage(r.Context(), library.AlbumQuery{Search: q, Limit: limit})
	if err != nil {
		s.logger.Error("search albums", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "搜索专辑失败")
		return
	}
	artists, err := lib.ArtistsPage(r.Context(), library.ArtistQuery{Search: q, Limit: limit})
	if err != nil {
		s.logger.Error("search artists", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "搜索艺术家失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"query":   q,
		"tracks":  tracksJSONOf(tracks, false),
		"albums":  s.albumsJSON(r.Context(), albums),
		"artists": s.artistsJSON(r.Context(), artists),
	})
}

func (s *Server) handleAddFavorite(w http.ResponseWriter, r *http.Request) {
	s.setFavorite(w, r, true)
}

func (s *Server) handleRemoveFavorite(w http.ResponseWriter, r *http.Request) {
	s.setFavorite(w, r, false)
}

func (s *Server) setFavorite(w http.ResponseWriter, r *http.Request, favorite bool) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("trackId")
	_, found, err := lib.Track(r.Context(), id)
	if err != nil {
		s.logger.Error("favorite track", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	if err := lib.SetFavorite(r.Context(), id, favorite); err != nil {
		s.logger.Error("set favorite", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "保存收藏失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track_id":    id,
		"is_favorite": favorite,
	})
}

func (s *Server) handlePlayed(w http.ResponseWriter, r *http.Request) {
	var body struct {
		DurationMs *int64 `json:"duration_ms"`
	}
	if err := decodeJSONInto(r, &body, true); err != nil {
		if err == errBodyTooLarge {
			writeError(w, r, http.StatusRequestEntityTooLarge, errPayloadTooLarge, "请求体过大")
			return
		}
		writeError(w, r, http.StatusBadRequest, errInvalidRequest, "请求体不是有效的 JSON")
		return
	}
	if body.DurationMs != nil && *body.DurationMs <= 0 {
		writeError(w, r, http.StatusBadRequest, errValidation, "duration_ms 必须大于 0")
		return
	}
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Track(r.Context(), id); err != nil {
		s.logger.Error("played track", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	count, err := lib.RecordPlay(r.Context(), id)
	if err != nil {
		s.logger.Error("record play", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "记录播放失败")
		return
	}
	backfilled := false
	if body.DurationMs != nil && *body.DurationMs > 0 {
		backfilled, err = lib.BackfillDuration(r.Context(), id, time.Duration(*body.DurationMs)*time.Millisecond)
		if err != nil {
			s.logger.Error("backfill duration", "error", err)
			writeError(w, r, http.StatusInternalServerError, errInternal, "回填时长失败")
			return
		}
	}
	track, found, err := lib.Track(r.Context(), id)
	if err != nil || !found {
		if err != nil {
			s.logger.Error("played track reload", "error", err)
		}
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"track_id":            id,
		"play_count":          count,
		"last_played_at":      timePtr(track.LastPlayedAt),
		"duration_backfilled": backfilled,
	})
}
