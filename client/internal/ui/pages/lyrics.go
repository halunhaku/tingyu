package pages

import (
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
)

// Lyrics is the standalone lyrics page (the stage also shows this view in its
// side panel).
func Lyrics(d components.Design, s *model.State) {
	PageDynamic(d, s,
		func() string {
			_ = s.PlayerVersion()
			if track, _, ok := s.CurrentLyrics(); ok {
				return track.Title
			}
			return "歌词"
		},
		func() string {
			_ = s.PlayerVersion()
			if _, lyrics, ok := s.CurrentLyrics(); ok {
				if lyrics.Synced {
					return "随播放高亮 · 点击一行跳到该处"
				}
				return "未同步歌词"
			}
			return ""
		},
		s.Back,
		func() {
			d.Button("播放舞台").OnClick(s.OpenStage)
		},
		func() {
			components.LyricsView(d, s)
		},
	)
}
