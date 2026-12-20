package pages

import (
	"testing"

	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

func TestComputeStageMetrics(t *testing.T) {
	t.Run("standard 1200x800 preserves classic proportions", func(t *testing.T) {
		m := computeStageMetrics(ui.Size{Width: 1200, Height: 800})
		if m.contentWidth != 1200-tokens.StagePadding*2 {
			t.Fatalf("contentWidth = %v, want %v", m.contentWidth, 1200-tokens.StagePadding*2)
		}
		if m.leftWidth != tokens.StageCoverMax || m.coverSize != tokens.StageCoverMax {
			t.Fatalf("leftWidth/coverSize = %v/%v, want %v", m.leftWidth, m.coverSize, tokens.StageCoverMax)
		}
		if m.lyricLines != 8 || m.lyricActivePx != 22 || m.upNextRows != 3 {
			t.Fatalf("unexpected standard metrics: %+v", m)
		}
	})

	t.Run("1080p fullscreen caps width and scales cover and lyrics", func(t *testing.T) {
		m := computeStageMetrics(ui.Size{Width: 1920, Height: 1080})
		if m.contentWidth != 1380 {
			t.Fatalf("contentWidth = %v, want 1380", m.contentWidth)
		}
		if m.topBarWidth != 1520 {
			t.Fatalf("topBarWidth = %v, want 1520", m.topBarWidth)
		}
		if m.leftWidth != 440 || m.coverSize != 440 {
			t.Fatalf("leftWidth/coverSize = %v/%v, want 440", m.leftWidth, m.coverSize)
		}
		if m.lyricLines != 10 || m.lyricActivePx != 26 {
			t.Fatalf("unexpected 1080p metrics: %+v", m)
		}
	})

	t.Run("1440p fullscreen centers stage with larger cover, lyrics, and 4 up-next rows", func(t *testing.T) {
		m := computeStageMetrics(ui.Size{Width: 2560, Height: 1440})
		if m.contentWidth != 1380 {
			t.Fatalf("contentWidth = %v, want 1380", m.contentWidth)
		}
		if m.leftWidth != 480 || m.coverSize != 480 {
			t.Fatalf("leftWidth/coverSize = %v/%v, want 480", m.leftWidth, m.coverSize)
		}
		if m.lyricLines != 11 || m.lyricActivePx != 28 || m.lyricNormalPx != 18 || m.upNextRows != 4 {
			t.Fatalf("unexpected 1440p metrics: %+v", m)
		}
	})

	t.Run("narrow window shrinks left column proportionally", func(t *testing.T) {
		m := computeStageMetrics(ui.Size{Width: 840, Height: 620})
		if m.sidePad != tokens.Space32 {
			t.Fatalf("sidePad = %v, want %v", m.sidePad, tokens.Space32)
		}
		if m.coverSize < 180 || m.coverSize > m.leftWidth {
			t.Fatalf("coverSize = %v out of bounds (leftWidth=%v)", m.coverSize, m.leftWidth)
		}
	})
}
