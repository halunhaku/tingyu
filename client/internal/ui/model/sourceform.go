package model

// The M3 source UI state. It is deliberately minimal (plan §6 M3 allows the
// smallest usable login/progress surface): a WebDAV credential form and a Quark
// login (QR image or pasted Cookie) on the sources page, plus one error line per
// source that turns into a "重新登录" button. No new visual design was invented;
// every widget used here already exists in the design tokens.

import (
	"strings"

	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
)

// Source kinds, mirroring the strings in music_sources.kind.
const (
	SourceKindWebDAV       = "webdav"
	SourceKindQuark        = "quark"
	SourceKindTingyuServer = "tingyu_server"
)

// SourceFormValues is what the form holds when a button is pressed. Passing it
// by value keeps the background worker from reading state the UI may be editing.
type SourceFormValues struct {
	Token         uint64
	FolderRequest uint64
	FolderFID     string
	FolderPath    string
	AccountName   string
	Editing       string // source id when re-logging in, empty when adding
	Name          string
	URL           string
	Username      string
	Password      string
	Cookie        string
	ServerToken   string
}

// SourceForm is the add/re-login panel.
type SourceForm struct {
	Token         uint64
	Choosing      bool
	FolderRequest uint64
	FolderReady   bool
	FolderTrail   []QuarkFolder
	Folders       []QuarkFolder
	AccountName   string
	Open          bool
	Kind          string
	Editing       string
	Name          string
	URL           string
	Username      string
	Password      string
	Cookie        string
	ServerToken   string
	Busy          bool
	Message       string
	// QR is the rendered QR code and QRPhase its state sentence.
	QR      *ui.Bitmap
	QRPhase string
}

// SourceActions are the remote-source side effects. It is a separate interface
// from Actions so the local-only UI tests keep their existing fake.
type SourceActions interface {
	AddWebDAVSource(values SourceFormValues)
	AddQuarkSource(values SourceFormValues)
	LoginQuark(values SourceFormValues)
	CancelSourceLogin()
	CancelSourceSync()
}

// SourceActionsOf returns the source actions when the app installed them.
func (s *State) SourceActionsOf() SourceActions {
	actions, _ := s.actions.(SourceActions)
	return actions
}

// TingyuServerActions is the optional action for adding or re-logging in a
// tingyu_server source. It is separate from SourceActions so existing test
// fakes and local-only models keep compiling unchanged.
type TingyuServerActions interface {
	AddTingyuServerSource(values SourceFormValues)
}

// TingyuServerActionsOf returns the tingyu_server actions when installed.
func (s *State) TingyuServerActionsOf() TingyuServerActions {
	actions, _ := s.actions.(TingyuServerActions)
	return actions
}

// RemoteLyricActions lets the app lazily fetch server-side lyrics for a
// tingyu_server track whose local cache is empty.
type RemoteLyricActions interface {
	LoadRemoteLyrics(track library.Track)
}

func (s *State) remoteLyricActions() RemoteLyricActions {
	actions, _ := s.actions.(RemoteLyricActions)
	return actions
}

func (s *State) trackIsTingyuServer(track library.Track) bool {
	if strings.HasPrefix(track.FilePath, "tingyu://") {
		return true
	}
	for _, source := range s.sources {
		if source.ID == track.SourceID {
			return source.Kind == SourceKindTingyuServer
		}
	}
	return false
}

// RequestRemoteLyrics asks the app to fetch server lyrics when a remote track
// has none cached locally.
func (s *State) RequestRemoteLyrics(track *library.Track) {
	if track == nil || strings.TrimSpace(track.Lyrics) != "" || !s.trackIsTingyuServer(*track) {
		return
	}
	if _, ok := s.lyricOverrides[track.ID]; ok {
		return
	}
	if actions := s.remoteLyricActions(); actions != nil {
		actions.LoadRemoteLyrics(*track)
	}
}

// SetRemoteLyrics stores fetched server lyrics in the in-memory override so
// the stage and lyrics page show them immediately.
func (s *State) SetRemoteLyrics(trackID, lyrics string) {
	if trackID == "" || strings.TrimSpace(lyrics) == "" {
		return
	}
	if s.lyricOverrides == nil {
		s.lyricOverrides = map[string]string{}
	}
	s.lyricOverrides[trackID] = lyrics
	if s.player.Track != nil && s.player.Track.ID == trackID {
		track := *s.player.Track
		track.Lyrics = lyrics
		s.player.Track = &track
	}
	if s.lyricSearch.Open && s.lyricSearch.Track.ID == trackID {
		s.lyricSearch.Track.Lyrics = lyrics
	}
	s.Invalidate()
}

// SourceForm returns the form for the view to edit in place.
func (s *State) SourceForm() *SourceForm { return &s.sourceForm }

// OpenSourceForm opens the form for a kind, optionally for an existing source
// (re-login), prefilled from that source's row.
func (s *State) OpenSourceForm(kind, editing string) {
	s.sourceFormEpoch++
	form := SourceForm{Open: true, Kind: kind, Editing: editing, Token: s.sourceFormEpoch, FolderTrail: []QuarkFolder{{FID: "0", Name: "全部文件"}}}
	if editing != "" {
		for _, source := range s.sources {
			if source.ID != editing {
				continue
			}
			form.Name = source.Name
			form.Kind = source.Kind
			form.AccountName = source.QuarkAccountName
			if source.Kind == SourceKindQuark && source.QuarkFolderFID != "" && source.QuarkFolderFID != "0" {
				name := strings.Trim(source.QuarkFolderPath, "/")
				if name == "" {
					name = "当前文件夹"
				}
				form.FolderTrail = append(form.FolderTrail, QuarkFolder{FID: source.QuarkFolderFID, Name: name})
			}
			if source.Kind == SourceKindWebDAV {
				form.URL = source.WebDAVURL
				form.Username = source.WebDAVUsername
			}
			if source.Kind == SourceKindTingyuServer {
				form.URL = source.ServerURL
			}
			break
		}
	}
	s.sourceForm = form
	s.BumpOverlay()
}

// CloseSourceForm hides the form and drops the QR image.
func (s *State) CloseSourceForm() {
	s.sourceForm = SourceForm{}
	s.BumpOverlay()
}

// SetSourceFormBusy marks the form as waiting and shows a message.
func (s *State) SetSourceFormBusy(busy bool, message string) {
	s.sourceForm.Busy = busy
	if message != "" {
		s.sourceForm.Message = message
	}
	s.BumpOverlay()
}

// SetSourceFormMessage updates the form's own message line.
func (s *State) SetSourceFormMessage(message string) {
	s.sourceForm.Message = message
	s.BumpOverlay()
}

// SetSourceQR shows the QR image and its phase.
func (s *State) SetSourceQR(bitmap *ui.Bitmap, phase string) {
	s.sourceForm.QR = bitmap
	s.sourceForm.QRPhase = phase
	s.BumpOverlay()
}

// SourceError returns the re-login sentence of a source, if it has one.
func (s *State) SourceError(sourceID string) string {
	return s.sourceErrors[sourceID]
}

// SetSourceError records that a source needs attention (credential failure).
func (s *State) SetSourceError(sourceID, message string) {
	if s.sourceErrors == nil {
		s.sourceErrors = map[string]string{}
	}
	s.sourceErrors[sourceID] = message
	s.BumpData()
}

// ClearSourceError drops a source's error after a successful sync.
func (s *State) ClearSourceError(sourceID string) {
	delete(s.sourceErrors, sourceID)
	s.BumpData()
}

// SourceNeedsRelogin reports whether a remote source has a live credential
// error or a persisted sync status that asks the user to log in again.
func (s *State) SourceNeedsRelogin(source library.Source) bool {
	if source.Kind != SourceKindQuark && source.Kind != SourceKindWebDAV && source.Kind != SourceKindTingyuServer {
		return false
	}
	if s.SourceError(source.ID) != "" {
		return true
	}
	return statusNeedsRelogin(source.SyncStatus)
}

// FirstErrorSource returns the first remote source that currently has a live
// credential error (or matches a persisted auth failure when the page error
// mentions re-login), so any page's error bar can jump straight to re-login.
func (s *State) FirstErrorSource() (library.Source, bool) {
	for _, src := range s.sources {
		if (src.Kind == SourceKindQuark || src.Kind == SourceKindWebDAV || src.Kind == SourceKindTingyuServer) && s.SourceError(src.ID) != "" {
			return src, true
		}
	}
	if statusNeedsRelogin(s.Error()) {
		for _, src := range s.sources {
			if src.Kind == SourceKindQuark || src.Kind == SourceKindWebDAV || src.Kind == SourceKindTingyuServer {
				return src, true
			}
		}
	}
	return library.Source{}, false
}

func statusNeedsRelogin(text string) bool {
	if text == "" {
		return false
	}
	for _, kw := range []string{"失效", "过期", "凭据", "重新登录", "登录失败"} {
		if strings.Contains(text, kw) {
			return true
		}
	}
	return false
}

// Values snapshots the form for an action. The background worker then never
// reads a field the UI thread may be editing.
func (f SourceForm) Values() SourceFormValues {
	return SourceFormValues{
		Token: f.Token, FolderRequest: f.FolderRequest, FolderFID: f.CurrentFolder().FID, FolderPath: f.FolderPath(), AccountName: f.AccountName,
		Editing:     f.Editing,
		Name:        f.Name,
		URL:         f.URL,
		Username:    f.Username,
		Password:    f.Password,
		Cookie:      f.Cookie,
		ServerToken: f.ServerToken,
	}
}

// QuarkFolder is a directory displayed by the picker; files cannot be selected.
type QuarkFolder struct{ FID, Name string }

// QuarkFolderActions is separate so WebDAV/local actions remain compatible.
type QuarkFolderActions interface {
	BrowseQuarkFolders(SourceFormValues)
	ConfirmQuarkFolder(SourceFormValues)
}

func (s *State) QuarkFolderActionsOf() QuarkFolderActions {
	a, _ := s.actions.(QuarkFolderActions)
	return a
}

func (f *SourceForm) CurrentFolder() QuarkFolder {
	if len(f.FolderTrail) == 0 {
		return QuarkFolder{FID: "0", Name: "全部文件"}
	}
	return f.FolderTrail[len(f.FolderTrail)-1]
}
func (f *SourceForm) FolderPath() string {
	names := []string{}
	for _, folder := range f.FolderTrail {
		if folder.FID != "0" {
			names = append(names, folder.Name)
		}
	}
	return "/" + strings.Join(names, "/")
}

// RequestFolders invalidates the previous result before starting a request.
func (f *SourceForm) RequestFolders() SourceFormValues {
	f.FolderRequest++
	f.Busy = true
	f.FolderReady = false
	f.Folders = nil
	f.Message = ""
	return f.Values()
}

// ApplyFolders rejects late replies after navigation, cancellation or reopening.
func (s *State) ApplyQuarkFolders(v SourceFormValues, folders []QuarkFolder, cookie, message string) bool {
	f := s.SourceForm()
	if !f.Open || !f.Choosing || f.Token != v.Token || f.FolderRequest != v.FolderRequest || f.CurrentFolder().FID != v.FolderFID {
		return false
	}
	f.Busy = false
	f.FolderReady = message == ""
	f.Message = message
	f.Folders = folders
	if cookie != "" {
		f.Cookie = cookie
	}
	s.BumpOverlay()
	return true
}
func (s *State) OpenQuarkFolders(sourceID string) SourceFormValues {
	s.OpenSourceForm(SourceKindQuark, sourceID)
	s.sourceForm.Choosing = true
	v := s.sourceForm.RequestFolders()
	s.BumpOverlay()
	return v
}

// InvalidateSourceFormRequest stops replies from an explicitly cancelled login.
func (s *State) InvalidateSourceFormRequest() {
	s.sourceFormEpoch++
	s.sourceForm.Token = s.sourceFormEpoch
}
