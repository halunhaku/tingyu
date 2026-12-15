package pages

import (
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/library"
	"github.com/halunhaku/tingyu/client/internal/ui/components"
	"github.com/halunhaku/tingyu/client/internal/ui/model"
)

// Queue is the playback queue: the current track and what plays next.
func Queue(d components.Design, s *model.State) {
	actions := func() {
		d.Button("播放舞台").OnClick(s.OpenStage)
	}
	PageDynamic(d, s,
		func() string { return "播放队列" },
		func() string {
			_ = s.PlayerVersion()
			return model.FormatCount(len(s.Queue()), "首")
		},
		s.Back,
		actions,
		func() {
			ui.Dynamic(func() {
				_ = s.PlayerVersion()
				queue := s.Queue()
				index := s.QueueIndex()
				if len(queue) == 0 {
					components.Empty(d, components.IconQueue, "暂无待播歌曲",
						"从曲库中播放一首歌后，队列会显示在这里。", func() {
							d.Button("去曲库").OnClick(func() { s.OpenPage(model.PageLibrary) })
						})
					return
				}
				if index >= 0 && index < len(queue) {
					components.SectionTitle(d, "当前播放", "")
					components.TrackRow(d, s, queue[index], true, func() {
						PlayFrom(s, queue, index)
					}).Focusable()
				}
				next := index + 1
				if next < len(queue) {
					components.SectionTitle(d, "接下来 "+model.FormatCount(len(queue)-next, "首"), "")
				}
				type queueRow struct {
					row   int
					abs   int
					track library.Track
				}
				var upcoming []queueRow
				if next < len(queue) {
					upcoming = make([]queueRow, 0, len(queue)-next)
					for row := 0; row < len(queue)-next; row++ {
						i := next + row
						upcoming = append(upcoming, queueRow{row: row, abs: i, track: queue[i]})
					}
				}
				ui.List(upcoming, func(r queueRow) int { return r.row }, func(item queueRow, _ ui.ListRow) {
					components.TrackRow(d, s, item.track, false, func() {
						PlayFrom(s, queue, item.abs)
					})
				}).Select(s.QueueSelectedSignal()).
					RowLabel(func(r queueRow) string { return r.track.Title }).
					OnActivate(func(item queueRow) {
						PlayFrom(s, queue, item.abs)
					}).
					Style(style.Grow(1))
			})
		},
	)
}
