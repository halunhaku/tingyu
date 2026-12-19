package server

import (
	"net/http"
	"strconv"
	"strings"

	"github.com/halunhaku/tingyu/client/internal/library"
)

func (s *Server) handleListPlaylists(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	playlists, err := lib.Playlists(r.Context())
	if err != nil {
		s.logger.Error("list playlists", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	items := make([]playlistJSON, 0, len(playlists))
	for _, p := range playlists {
		items = append(items, playlistJSONOf(p))
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"items": items,
		"total": len(items),
	})
}

func (s *Server) handleCreatePlaylist(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	var body struct {
		Name string `json:"name"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	name := strings.TrimSpace(body.Name)
	if name == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "歌单名称不能为空")
		return
	}
	playlist, err := lib.CreatePlaylist(r.Context(), name)
	if err != nil {
		s.logger.Error("create playlist", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "创建歌单失败")
		return
	}
	writeJSON(w, r, http.StatusCreated, playlistJSONOf(playlist))
}

func (s *Server) handleGetPlaylist(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	playlist, found, err := lib.Playlist(r.Context(), id)
	if err != nil {
		s.logger.Error("get playlist", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	tracks, err := lib.TracksPage(r.Context(), library.TrackQuery{PlaylistID: id})
	if err != nil {
		s.logger.Error("playlist tracks", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单曲目失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"id":          playlist.ID,
		"name":        playlist.Name,
		"created_at":  formatTime(playlist.CreatedAt),
		"track_count": len(tracks),
		"tracks":      tracksJSONOf(tracks, false),
	})
}

func (s *Server) handlePatchPlaylist(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Playlist(r.Context(), id); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	var body struct {
		Name string `json:"name"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	name := strings.TrimSpace(body.Name)
	if name == "" {
		writeError(w, r, http.StatusBadRequest, errValidation, "歌单名称不能为空")
		return
	}
	if err := lib.RenamePlaylist(r.Context(), id, name); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "重命名歌单失败")
		return
	}
	playlist, found, err := lib.Playlist(r.Context(), id)
	if err != nil || !found {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	writeJSON(w, r, http.StatusOK, playlistJSONOf(playlist))
}

func (s *Server) handleDeletePlaylist(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Playlist(r.Context(), id); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	deletion, err := lib.DeletePlaylist(r.Context(), id)
	if err != nil {
		s.logger.Error("delete playlist", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "删除歌单失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"id":    id,
		"name":  deletion.Name,
		"items": deletion.Items,
	})
}

func (s *Server) handleAddPlaylistTracks(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	playlist, found, err := lib.Playlist(r.Context(), id)
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	var body struct {
		TrackIDs *[]string `json:"track_ids"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	if body.TrackIDs == nil {
		writeError(w, r, http.StatusBadRequest, errValidation, "缺少 track_ids")
		return
	}
	trackIDs := *body.TrackIDs
	seen := map[string]bool{}
	for _, trackID := range trackIDs {
		if seen[trackID] {
			continue
		}
		seen[trackID] = true
		if _, ok, err := lib.Track(r.Context(), trackID); err != nil {
			writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
			return
		} else if !ok {
			writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
			return
		}
	}
	added := 0
	if len(trackIDs) > 0 {
		added, err = lib.AddTracksToPlaylist(r.Context(), id, trackIDs)
		if err != nil {
			s.logger.Error("add playlist tracks", "error", err)
			writeError(w, r, http.StatusInternalServerError, errInternal, "加入歌单失败")
			return
		}
	}
	updated, found, err := lib.Playlist(r.Context(), id)
	if err != nil || !found {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	_ = playlist
	writeJSON(w, r, http.StatusOK, map[string]any{
		"playlist_id": id,
		"added":       added,
		"track_count": updated.TrackCount,
	})
}

func (s *Server) playlistTrackIDs(w http.ResponseWriter, r *http.Request, lib *library.Library, id string) ([]string, bool) {
	tracks, err := lib.TracksPage(r.Context(), library.TrackQuery{PlaylistID: id})
	if err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单条目失败")
		return nil, false
	}
	ids := make([]string, 0, len(tracks))
	for _, track := range tracks {
		ids = append(ids, track.ID)
	}
	return ids, true
}

func (s *Server) handleRemovePlaylistTrack(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Playlist(r.Context(), id); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	trackID := r.PathValue("trackId")
	position := -1
	if raw, ok := r.URL.Query()["position"]; ok {
		if len(raw) == 0 || strings.TrimSpace(raw[0]) == "" {
			writeError(w, r, http.StatusBadRequest, errValidation, "position 必须是非负整数")
			return
		}
		value, err := strconv.Atoi(strings.TrimSpace(raw[0]))
		if err != nil || value < 0 {
			writeError(w, r, http.StatusBadRequest, errValidation, "position 必须是非负整数")
			return
		}
		position = value
	}
	ids, ok := s.playlistTrackIDs(w, r, lib, id)
	if !ok {
		return
	}
	index := -1
	if position >= 0 {
		if position < len(ids) && ids[position] == trackID {
			index = position
		}
	} else {
		for i, candidate := range ids {
			if candidate == trackID {
				index = i
				break
			}
		}
	}
	if index < 0 {
		writeError(w, r, http.StatusNotFound, errPlaylistTrackMissing, "歌单中不存在指定曲目")
		return
	}
	if err := lib.RemovePlaylistItem(r.Context(), id, index); err != nil {
		s.logger.Error("remove playlist item", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "移除歌单曲目失败")
		return
	}
	updated, found, err := lib.Playlist(r.Context(), id)
	if err != nil || !found {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	writeJSON(w, r, http.StatusOK, map[string]any{
		"playlist_id":   id,
		"track_id":      trackID,
		"removed_index": index,
		"track_count":   updated.TrackCount,
	})
}

func (s *Server) handleReorderPlaylist(w http.ResponseWriter, r *http.Request) {
	lib := s.requireWritable(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	if _, found, err := lib.Playlist(r.Context(), id); err != nil {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	} else if !found {
		writeError(w, r, http.StatusNotFound, errPlaylistNotFound, "歌单不存在")
		return
	}
	var body struct {
		TrackIDs *[]string `json:"track_ids"`
	}
	if err := decodeJSONInto(r, &body, false); err != nil {
		writeJSONDecodeError(w, r, err)
		return
	}
	if body.TrackIDs == nil {
		writeError(w, r, http.StatusBadRequest, errValidation, "缺少 track_ids")
		return
	}
	target := *body.TrackIDs
	current, ok := s.playlistTrackIDs(w, r, lib, id)
	if !ok {
		return
	}
	if !sameMultiset(current, target) {
		writeError(w, r, http.StatusBadRequest, errInvalidOrder, "track_ids 不是当前歌单曲目的一个排列")
		return
	}
	cur := append([]string(nil), current...)
	for i := range target {
		if cur[i] == target[i] {
			continue
		}
		found := -1
		for j := i + 1; j < len(cur); j++ {
			if cur[j] == target[i] {
				found = j
				break
			}
		}
		if found < 0 {
			writeError(w, r, http.StatusBadRequest, errInvalidOrder, "track_ids 不是当前歌单曲目的一个排列")
			return
		}
		if err := lib.MovePlaylistItem(r.Context(), id, found, i); err != nil {
			s.logger.Error("move playlist item", "error", err)
			writeError(w, r, http.StatusInternalServerError, errInternal, "调整歌单顺序失败")
			return
		}
		moved := cur[found]
		copy(cur[i+1:found+1], cur[i:found])
		cur[i] = moved
	}
	playlist, found, err := lib.Playlist(r.Context(), id)
	if err != nil || !found {
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取歌单失败")
		return
	}
	writeJSON(w, r, http.StatusOK, playlistJSONOf(playlist))
}

func sameMultiset(a, b []string) bool {
	if len(a) != len(b) {
		return false
	}
	counts := make(map[string]int, len(a))
	for _, value := range a {
		counts[value]++
	}
	for _, value := range b {
		counts[value]--
		if counts[value] < 0 {
			return false
		}
	}
	for _, count := range counts {
		if count != 0 {
			return false
		}
	}
	return true
}
