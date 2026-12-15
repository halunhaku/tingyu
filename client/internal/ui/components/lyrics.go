package components

import (
	"time"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

type lyricsViewState struct {
	trackID  string
	line     int
	manualAt time.Time
	autoAt   time.Time
}

// LyricsView shows the current track's lyrics, highlights what is being sung
// and scrolls the line into view. Manual scrolling pauses that for three
// seconds, as the Flutter panel does. A timed line is clickable and seeks.
func LyricsView(d Design, s *model.State) {
	// Key structural rebuild on (trackID, lyrics hash/length, synced flag) so
	// playback ticks update the active highlight in place without rebuilding the list.
	docKey := ui.NewMemo(func() string {
		_ = s.PlayerVersion()
		track, lyrics, ok := s.CurrentLyrics()
		if !ok {
			return "none"
		}
		if len(lyrics.Lines) == 0 && lyrics.Plain == "" {
			return "empty:" + track.ID
		}
		if !lyrics.Synced {
			return "plain:" + track.ID + ":" + lyrics.Plain
		}
		return "synced:" + track.ID + ":" + string(rune(len(lyrics.Lines)))
	})

	ui.Dynamic(func() {
		_ = docKey.Get()
		track, lyrics, ok := s.CurrentLyrics()
		if !ok {
			Empty(d, IconLyrics, "未在播放", "从曲库中选一首歌，歌词会随播放高亮。", nil)
			return
		}
		d.Button("匹配歌曲与歌词").OnClick(func() {
			s.OpenMatch(track)
		})
		if len(lyrics.Lines) == 0 && lyrics.Plain == "" {
			Empty(d, IconLyrics, "未找到歌词", "点击「匹配歌曲与歌词」查找多个来源，或导入、粘贴歌词。", nil)
			return
		}
		if !lyrics.Synced {
			ui.Column().Style(style.Grow(1), style.Gap(tokens.Space12), style.Padding(tokens.Space8)).Children(func() {
				ui.Text(lyrics.Plain).Style(style.FontSize(15), style.LineHeight(1.8), style.TextColor(d.P.TextSecondary))
			})
			return
		}

		lyricsModeRow(d, s, lyrics)

		view, _ := s.Transient("lyrics").(*lyricsViewState)
		if view == nil || view.trackID != track.ID {
			view = &lyricsViewState{trackID: track.ID, line: -1}
			s.SetTransient("lyrics", view)
		}

		currentLine := ui.NewMemo(func() int {
			_ = s.PlayerVersion()
			return lyrics.Current(s.Player().Snapshot.Position)
		})

		type indexedLine struct {
			idx  int
			line model.LyricLine
		}
		rows := make([]indexedLine, len(lyrics.Lines))
		for i, l := range lyrics.Lines {
			rows[i] = indexedLine{idx: i, line: l}
		}

		listEl := ui.List(rows, func(item indexedLine) int { return item.idx }, func(item indexedLine, _ ui.ListRow) {
			line := item.line
			row := item.idx
			isActive := ui.NewMemo(func() bool {
				return currentLine.Get() == row
			})
			rowElement := ui.Row().Style(
				style.Width(style.Fill),
				style.Padding(tokens.Space12, tokens.Space16),
				style.Gap(tokens.Space12),
				style.Align(style.Center),
				style.Radius(d.Radius(tokens.RadiusMD)),
				style.Cursor(style.CursorPointer),
				style.Dynamic(func() style.Attr {
					if isActive.Get() {
						return style.Background(d.P.AccentSoft)
					}
					return style.Hover(style.Background(d.P.Hover))
				}),
			)
			rowElement.OnClick(func() {
				if a := s.Actions(); a != nil {
					_ = a.Seek(line.Time)
				}
			})
			rowElement.Children(func() {
				ui.Dynamic(func() {
					active := isActive.Get()
					if active {
						ui.Box().Style(
							style.Width(3),
							style.Height(22),
							style.Radius(1.5),
							style.Background(d.P.Accent),
						)
						_ = s.PlayerVersion()
						if s.LyricsMode() == model.LyricsWords && model.WordsAvailable(line) {
							wordSpans(d, line, s.Player().Snapshot.Position)
							return
						}
						ui.Text(line.Text).Style(style.Grow(1), style.FontSize(19), style.FontWeight(700), style.LineHeight(1.5), style.TextColor(d.P.Accent))
						return
					}
					ui.Text(line.Text).Style(style.Grow(1), style.FontSize(15), style.LineHeight(1.65), style.TextColor(d.P.TextSecondary.Alpha(0.72)))
				})
			})
		}).Style(style.Grow(1))

		ui.Effect(func() {
			current := currentLine.Get()
			if current < 0 {
				return
			}
			first, last := listEl.Visible()
			visible := first < 0 || (current >= first && current <= last)
			if current != view.line {
				view.line = current
				if s.Now().Sub(view.manualAt) > tokens.LyricsManualPause {
					listEl.ScrollTo(current, style.Center)
					view.autoAt = s.Now()
				}
			} else if !visible && view.autoAt.IsZero() {
				view.manualAt = s.Now()
			}
			if s.Now().Sub(view.manualAt) > tokens.LyricsManualPause && !visible {
				listEl.ScrollTo(current, style.Center)
				view.autoAt = s.Now()
			}
		})
	})
}

// lyricsModeRow is the 逐行 / 逐字 switch.
func lyricsModeRow(d Design, s *model.State, lyrics model.Lyrics) {
	available := false
	for _, line := range lyrics.Lines {
		if model.WordsAvailable(line) {
			available = true
			break
		}
	}
	if !available {
		return
	}
	modeSig := ui.NewSignal(s.LyricsMode())
	ui.Watch(s.PlayerVersion, func(_, _ uint64) {
		if m := s.LyricsMode(); m != modeSig.Peek() {
			modeSig.Set(m)
		}
	})
	ui.Row().Style(style.Align(style.Center), style.Gap(tokens.Space8)).Children(func() {
		d.Text(tokens.Overline, "歌词显示").Style(style.TextColor(d.P.TextTertiary))
		ui.Spacer()
		ui.Segmented(modeSig, "逐行", "逐字").OnChange(func() {
			s.SetLyricsMode(modeSig.Peek())
		}).Style(style.Radius(d.Radius(tokens.RadiusSM)), style.FontSize(11))
	})
}

// wordSpans draws the active line character by character.
func wordSpans(d Design, line model.LyricLine, pos time.Duration) {
	spans := make([]ui.Span, 0, len(line.Words))
	for _, word := range line.Words {
		progress := model.WordProgress(word, pos)
		spans = append(spans, ui.Span{
			Text: word.Text,
			Style: style.Of(style.FontSize(17),
				style.FontWeight(600),
				style.TextColor(mixColor(d.P.TextSecondary, d.P.Accent, progress))),
		})
	}
	ui.Spans(spans).Style(style.LineHeight(1.5), style.Wrap(true), style.Grow(1))
}

// mixColor interpolates two opaque colors by t (0..1).
func mixColor(from, to style.Color, t float32) style.Color {
	if t <= 0 {
		return from
	}
	if t >= 1 {
		return to
	}
	channel := func(a, b uint8) uint8 {
		return uint8(float32(a) + (float32(b)-float32(a))*t)
	}
	return style.RGBA(channel(from.R, to.R), channel(from.G, to.G), channel(from.B, to.B), 1)
}
