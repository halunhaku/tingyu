package server

import (
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/scan"
	"github.com/halunhaku/tingyu/client/internal/sources"
)

const coverCacheControl = "public, max-age=31536000, immutable"

func (s *Server) handleCover(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		s.logger.Error("cover track", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	name := strings.TrimSpace(track.CoverArtPath)
	if name == "" || !scan.IsCoverName(name) {
		// Manual metadata edits replace a cached cover file with an external
		// URL (clearing cover_art_path); follow it so /cover stays the single
		// cover entry point for clients.
		if target := strings.TrimSpace(track.CoverArtURL); target != "" {
			if parsed, parseErr := url.Parse(target); parseErr == nil && parsed.Host != "" && (parsed.Scheme == "http" || parsed.Scheme == "https") {
				http.Redirect(w, r, target, http.StatusFound)
				return
			}
		}
		writeError(w, r, http.StatusNotFound, errCoverNotFound, "曲目没有封面")
		return
	}
	path := filepath.Join(s.coversDir, name)
	info, err := os.Stat(path)
	if err != nil || info.IsDir() {
		writeError(w, r, http.StatusNotFound, errCoverNotFound, "封面文件不存在")
		return
	}
	file, err := os.Open(path)
	if err != nil {
		writeError(w, r, http.StatusNotFound, errCoverNotFound, "封面文件不存在")
		return
	}
	defer file.Close()

	etag := `"` + name + `"`
	w.Header().Set("ETag", etag)
	w.Header().Set("Cache-Control", coverCacheControl)
	if matchesIfNoneMatch(r.Header.Get("If-None-Match"), etag) {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	contentType := ""
	switch strings.ToLower(filepath.Ext(name)) {
	case ".png":
		contentType = "image/png"
	case ".jpg", ".jpeg":
		contentType = "image/jpeg"
	}
	if contentType == "" {
		buf := make([]byte, 512)
		n, _ := file.Read(buf)
		contentType = http.DetectContentType(buf[:n])
		_, _ = file.Seek(0, io.SeekStart)
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Content-Length", strconv.FormatInt(info.Size(), 10))
	w.WriteHeader(http.StatusOK)
	if r.Method != http.MethodHead {
		_, _ = io.Copy(w, file)
	}
}

func matchesIfNoneMatch(header, etag string) bool {
	if strings.TrimSpace(header) == "" {
		return false
	}
	for _, part := range strings.Split(header, ",") {
		candidate := strings.TrimSpace(part)
		if candidate == "*" {
			return true
		}
		candidate = strings.TrimPrefix(candidate, "W/")
		if candidate == etag {
			return true
		}
	}
	return false
}

func (s *Server) handleStream(w http.ResponseWriter, r *http.Request) {
	lib := s.requireLibrary(w, r)
	if lib == nil {
		return
	}
	id := r.PathValue("id")
	track, found, err := lib.Track(r.Context(), id)
	if err != nil {
		s.logger.Error("stream track", "error", err)
		writeError(w, r, http.StatusInternalServerError, errInternal, "读取曲目失败")
		return
	}
	if !found {
		writeError(w, r, http.StatusNotFound, errTrackNotFound, "曲目不存在")
		return
	}
	filePath := strings.TrimSpace(track.FilePath)
	if filePath == "" {
		writeError(w, r, http.StatusNotFound, errTrackFileMissing, "曲目文件缺失")
		return
	}
	if !sources.IsRemotePath(filePath) {
		s.serveLocalStream(w, r, track)
		return
	}
	s.serveRemoteStream(w, r, track)
}

func (s *Server) serveLocalStream(w http.ResponseWriter, r *http.Request, track library.Track) {
	file, err := os.Open(track.FilePath)
	if err != nil {
		writeError(w, r, http.StatusNotFound, errTrackFileMissing, "本地音频文件不存在")
		return
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || info.IsDir() {
		writeError(w, r, http.StatusNotFound, errTrackFileMissing, "本地音频文件不存在")
		return
	}
	if header := strings.TrimSpace(r.Header.Get("Range")); header != "" {
		if _, _, _, err := parseByteRange(header, info.Size()); err != nil {
			w.Header().Set("Content-Range", "bytes */"+strconv.FormatInt(info.Size(), 10))
			writeError(w, r, http.StatusRequestedRangeNotSatisfiable, errRangeNotSatisfiable, "请求的字节范围无法满足")
			return
		}
	}
	w.Header().Set("Content-Type", mediaContentType(track.FilePath, track.FileFormat))
	http.ServeContent(contextWriter{ctx: r.Context(), w: w}, r, filepath.Base(track.FilePath), info.ModTime(), file)
}

// contextWriter aborts ServeContent's copy loop as soon as the request context
// is cancelled, so a shutdown does not wait for a slow local stream.
type contextWriter struct {
	ctx context.Context
	w   http.ResponseWriter
}

func (c contextWriter) Header() http.Header        { return c.w.Header() }
func (c contextWriter) WriteHeader(statusCode int) { c.w.WriteHeader(statusCode) }
func (c contextWriter) Write(p []byte) (int, error) {
	if err := c.ctx.Err(); err != nil {
		return 0, err
	}
	return c.w.Write(p)
}

func (s *Server) serveRemoteStream(w http.ResponseWriter, r *http.Request, track library.Track) {
	ctx := r.Context()
	rangeHeader := strings.TrimSpace(r.Header.Get("Range"))
	if rangeHeader != "" {
		var rangeErr error
		if track.FileSize > 0 {
			_, _, _, rangeErr = parseByteRange(rangeHeader, track.FileSize)
		} else {
			rangeErr = validateRangeSyntax(rangeHeader)
		}
		if rangeErr != nil {
			size := int64(0)
			if track.FileSize > 0 {
				size = track.FileSize
			}
			w.Header().Set("Content-Range", "bytes */"+strconv.FormatInt(size, 10))
			writeError(w, r, http.StatusRequestedRangeNotSatisfiable, errRangeNotSatisfiable, "请求的字节范围无法满足")
			return
		}
	}

	isQuark := strings.HasPrefix(track.FilePath, sources.QuarkURIScheme)
	var resp *http.Response
	var fetchErr error
	for attempt := 0; attempt < 2; attempt++ {
		resp, fetchErr = s.fetchRemoteTrack(ctx, r, track)
		if fetchErr != nil {
			if attempt == 0 && isQuark {
				resp = nil
				s.manager.RefreshTrack(track)
				continue
			}
			s.writeSourceError(w, r, fetchErr)
			return
		}
		if isQuark && attempt == 0 && (resp.StatusCode == http.StatusUnauthorized ||
			resp.StatusCode == http.StatusForbidden ||
			resp.StatusCode == http.StatusNotFound ||
			resp.StatusCode == http.StatusGone) {
			_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
			_ = resp.Body.Close()
			resp = nil
			s.manager.RefreshTrack(track)
			continue
		}
		break
	}
	if resp == nil {
		if fetchErr != nil {
			s.writeSourceError(w, r, fetchErr)
		} else {
			writeError(w, r, http.StatusBadGateway, errUpstream, "无法解析远端曲目")
		}
		return
	}
	defer resp.Body.Close()

	switch resp.StatusCode {
	case http.StatusOK, http.StatusPartialContent:
		contentType := resp.Header.Get("Content-Type")
		if strings.TrimSpace(contentType) == "" {
			contentType = mediaContentType(track.FilePath, track.FileFormat)
		}
		w.Header().Set("Content-Type", contentType)
		if value := resp.Header.Get("Content-Length"); value != "" {
			w.Header().Set("Content-Length", value)
		}
		if value := resp.Header.Get("Content-Range"); value != "" {
			w.Header().Set("Content-Range", value)
		}
		acceptRanges := resp.Header.Get("Accept-Ranges")
		if acceptRanges == "" {
			acceptRanges = "bytes"
		}
		w.Header().Set("Accept-Ranges", acceptRanges)
		w.WriteHeader(resp.StatusCode)
		if r.Method != http.MethodHead {
			buf := make([]byte, 32*1024)
			for {
				if r.Context().Err() != nil {
					return
				}
				n, readErr := resp.Body.Read(buf)
				if n > 0 {
					if _, writeErr := w.Write(buf[:n]); writeErr != nil {
						return
					}
				}
				if readErr != nil {
					return
				}
			}
		}
	case http.StatusUnauthorized, http.StatusForbidden:
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, "上游来源认证失败或登录已过期")
	case http.StatusNotFound, http.StatusGone:
		writeError(w, r, http.StatusNotFound, errTrackFileMissing, "远端曲目不存在")
	case http.StatusRequestedRangeNotSatisfiable:
		if value := resp.Header.Get("Content-Range"); value != "" {
			w.Header().Set("Content-Range", value)
		} else if track.FileSize > 0 {
			w.Header().Set("Content-Range", "bytes */"+strconv.FormatInt(track.FileSize, 10))
		} else {
			w.Header().Set("Content-Range", "bytes */0")
		}
		writeError(w, r, http.StatusRequestedRangeNotSatisfiable, errRangeNotSatisfiable, "请求的字节范围无法满足")
	case http.StatusTooManyRequests:
		writeError(w, r, http.StatusTooManyRequests, errSourceRateLimited, "上游来源限流，请稍后再试")
	default:
		writeError(w, r, http.StatusBadGateway, errUpstream, "上游服务返回异常（HTTP "+strconv.Itoa(resp.StatusCode)+"）")
	}
}

func (s *Server) fetchRemoteTrack(ctx context.Context, incoming *http.Request, track library.Track) (*http.Response, error) {
	playable, err := s.manager.Resolve(ctx, track)
	if err != nil {
		return nil, err
	}
	method := http.MethodGet
	if incoming.Method == http.MethodHead {
		method = http.MethodHead
	}
	req, err := http.NewRequestWithContext(ctx, method, playable.URI, nil)
	if err != nil {
		return nil, &sources.Error{Kind: sources.KindOther, Message: "远端曲目地址无效", Err: err}
	}
	for key, value := range playable.Headers {
		req.Header.Set(key, value)
	}
	if value := strings.TrimSpace(incoming.Header.Get("Range")); value != "" {
		req.Header.Set("Range", value)
	}
	if value := strings.TrimSpace(incoming.Header.Get("If-Range")); value != "" {
		req.Header.Set("If-Range", value)
	}
	return s.mediaHTTP.Do(req)
}

func (s *Server) writeSourceError(w http.ResponseWriter, r *http.Request, err error) {
	if err == nil {
		writeError(w, r, http.StatusBadGateway, errUpstream, "上游服务异常")
		return
	}
	if errors.Is(err, context.DeadlineExceeded) {
		writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "上游请求超时")
		return
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		writeError(w, r, http.StatusGatewayTimeout, errUpstreamTimeout, "上游请求超时")
		return
	}
	switch sources.KindOf(err) {
	case sources.KindAuth:
		writeError(w, r, http.StatusUnprocessableEntity, errSourceAuthFailed, err.Error())
	case sources.KindRateLimited:
		writeError(w, r, http.StatusTooManyRequests, errSourceRateLimited, err.Error())
	case sources.KindNetwork:
		writeError(w, r, http.StatusBadGateway, errSourceUnreachable, err.Error())
	case sources.KindNotFound:
		writeError(w, r, http.StatusNotFound, errTrackFileMissing, err.Error())
	case sources.KindParse:
		writeError(w, r, http.StatusBadGateway, errUpstream, err.Error())
	default:
		message := err.Error()
		if strings.Contains(message, "来源不存在") || strings.Contains(message, "不支持的曲目地址") || strings.Contains(message, "曲目没有文件地址") {
			writeError(w, r, http.StatusNotFound, errTrackFileMissing, message)
			return
		}
		writeError(w, r, http.StatusBadGateway, errUpstream, message)
	}
}

// --- media helpers ----------------------------------------------------

func mediaContentType(path, format string) string {
	ext := ""
	if strings.Contains(path, "://") {
		if parsed, err := url.Parse(path); err == nil {
			ext = strings.ToLower(filepath.Ext(parsed.Path))
		}
	} else {
		ext = strings.ToLower(filepath.Ext(path))
	}
	if ext == "" {
		if trimmed := strings.TrimSpace(format); trimmed != "" {
			ext = "." + strings.TrimPrefix(strings.ToLower(trimmed), ".")
		}
	}
	switch ext {
	case ".flac":
		return "audio/flac"
	case ".mp3":
		return "audio/mpeg"
	case ".m4a", ".alac":
		return "audio/mp4"
	case ".aac":
		return "audio/aac"
	case ".wav":
		return "audio/wav"
	case ".ogg", ".opus":
		return "audio/ogg"
	case ".aiff":
		return "audio/aiff"
	}
	return "application/octet-stream"
}

// parseByteRange understands a single bytes range exactly like the range
// server used by the acceptance harness. Multi-range requests are rejected.
func parseByteRange(header string, size int64) (start, length int64, partial bool, err error) {
	header = strings.TrimSpace(header)
	if header == "" {
		return 0, size, false, nil
	}
	if !strings.HasPrefix(header, "bytes=") {
		return 0, 0, false, errors.New("not a byte range")
	}
	spec := strings.TrimSpace(strings.TrimPrefix(header, "bytes="))
	if strings.Contains(spec, ",") {
		return 0, 0, false, errors.New("multi-range not supported")
	}
	first, last, found := strings.Cut(spec, "-")
	if !found {
		return 0, 0, false, errors.New("malformed range")
	}
	first = strings.TrimSpace(first)
	last = strings.TrimSpace(last)
	switch {
	case first == "" && last == "":
		return 0, 0, false, errors.New("empty range")
	case first == "":
		count, convErr := strconv.ParseInt(last, 10, 64)
		if convErr != nil || count <= 0 {
			return 0, 0, false, errors.New("bad suffix range")
		}
		if count > size {
			count = size
		}
		return size - count, count, true, nil
	default:
		startValue, convErr := strconv.ParseInt(first, 10, 64)
		if convErr != nil || startValue < 0 || startValue >= size {
			return 0, 0, false, errors.New("bad range start")
		}
		end := size - 1
		if last != "" {
			endValue, convErr := strconv.ParseInt(last, 10, 64)
			if convErr != nil || endValue < startValue {
				return 0, 0, false, errors.New("bad range end")
			}
			if endValue < end {
				end = endValue
			}
		}
		return startValue, end - startValue + 1, true, nil
	}
}

// validateRangeSyntax validates a Range header when the remote size is unknown.
func validateRangeSyntax(header string) error {
	header = strings.TrimSpace(header)
	if header == "" {
		return nil
	}
	if !strings.HasPrefix(header, "bytes=") {
		return errors.New("not a byte range")
	}
	spec := strings.TrimSpace(strings.TrimPrefix(header, "bytes="))
	if spec == "" || strings.Contains(spec, ",") {
		return errors.New("invalid range")
	}
	first, last, found := strings.Cut(spec, "-")
	if !found {
		return errors.New("malformed range")
	}
	first = strings.TrimSpace(first)
	last = strings.TrimSpace(last)
	if first == "" && last == "" {
		return errors.New("empty range")
	}
	if first == "" {
		count, err := strconv.ParseInt(last, 10, 64)
		if err != nil || count <= 0 {
			return errors.New("bad suffix range")
		}
		return nil
	}
	start, err := strconv.ParseInt(first, 10, 64)
	if err != nil || start < 0 {
		return errors.New("bad range start")
	}
	if last != "" {
		end, err := strconv.ParseInt(last, 10, 64)
		if err != nil || end < start {
			return errors.New("bad range end")
		}
	}
	return nil
}
