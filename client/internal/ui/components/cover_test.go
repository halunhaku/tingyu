package components

import (
	"image"
	"image/color"
	"image/png"
	"os"
	"path/filepath"
	"testing"

	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/model"
	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

func TestCoverFillKeepsSquareAspectForLargeBitmap(t *testing.T) {
	dir := t.TempDir()
	img := image.NewRGBA(image.Rect(0, 0, 600, 600))
	for y := 0; y < 600; y++ {
		for x := 0; x < 600; x++ {
			img.SetRGBA(x, y, color.RGBA{R: 40, G: 80, B: 160, A: 255})
		}
	}
	f, err := os.Create(filepath.Join(dir, "big.png"))
	if err != nil {
		t.Fatal(err)
	}
	if err := png.Encode(f, img); err != nil {
		f.Close()
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}

	s := model.New(nil, nil, "", nil)
	s.SetCoversDir(dir)
	d := DesignFor(true, false, tokens.Desktop{})

	tt := ui.NewTester(func() {
		ui.ScrollView().Style(style.Direction(style.Horizontal), style.Overflow(style.ScrollX), style.Height(176)).Children(func() {
			ui.Column().Style(style.Width(128), style.Gap(tokens.Space6)).Children(func() {
				card := ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space4))
				card.Children(func() {
					CoverFill(d, s, "big.png", d.Radius(tokens.RadiusMD)).Label("album-cover")
					d.Text(tokens.Small, "守月").Style(style.TextColor(d.P.TextPrimary), style.SingleLine(true))
				})
			})
		})
	}, 600, 300)
	tt.Frame()

	cover, ok := tt.Find("album-cover")
	if !ok {
		t.Fatal("album-cover not found")
	}
	if cover.W < 126 || cover.W > 130 || cover.H < 126 || cover.H > 130 {
		t.Fatalf("expected 128x128 square cover, got %.1fx%.1f", cover.W, cover.H)
	}
	title, ok := tt.Find("守月")
	if !ok {
		t.Fatal("album title not found")
	}
	if title.Y < 128 || title.Y+title.H > 176 {
		t.Fatalf("expected album title below 128px cover inside 176px rail, got rect %+v", title)
	}
}

func TestGridViewAlbumCardsHaveUniformCoverSizes(t *testing.T) {
	dir := t.TempDir()
	img := image.NewRGBA(image.Rect(0, 0, 600, 600))
	f, err := os.Create(filepath.Join(dir, "cover.png"))
	if err != nil {
		t.Fatal(err)
	}
	if err := png.Encode(f, img); err != nil {
		f.Close()
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}

	s := model.New(nil, nil, "", nil)
	s.SetCoversDir(dir)
	d := DesignFor(true, false, tokens.Desktop{})

	type item struct {
		key   string
		title string
		meta  string
	}
	items := []item{
		{key: "short", title: "贴近大地", meta: "陈粒 · 1 首"},
		{key: "long", title: "说好不哭 (with 五月天阿信)", meta: "周杰伦 · 1 首"},
	}

	tt := ui.NewTester(func() {
		ui.GridView(items, func(it item) string { return it.key }, func(it item, _ ui.ListRow) {
			card := ui.Column().Style(style.Width(style.Fill), style.Gap(tokens.Space8))
			card.Children(func() {
				CoverFill(d, s, "cover.png", d.Radius(tokens.RadiusLG)).Label("cover-" + it.key)
				ui.Row().Style(style.Width(style.Fill), style.Align(style.Center), style.Gap(tokens.Space4)).Children(func() {
					ui.Column().Style(style.Gap(2), style.Grow(1), style.MinWidth(0)).Children(func() {
						d.Text(tokens.Body, it.title).Style(style.SingleLine(true))
						d.Text(tokens.Small, it.meta).Style(style.SingleLine(true))
					})
				})
			})
		}).CellSize(150, 238).Style(style.Width(style.Fill), style.Height(style.Fill))
	}, 900, 400)
	tt.Frame()

	shortCover, ok := tt.Find("cover-short")
	if !ok {
		t.Fatal("cover-short not found")
	}
	longCover, ok := tt.Find("cover-long")
	if !ok {
		t.Fatal("cover-long not found")
	}
	if shortCover.W != longCover.W || shortCover.H != longCover.H {
		t.Fatalf("expected uniform cover sizes, got short=%.1fx%.1f long=%.1fx%.1f", shortCover.W, shortCover.H, longCover.W, longCover.H)
	}
	if shortCover.W < 140 || shortCover.W != shortCover.H {
		t.Fatalf("expected full square cover in grid cell, got %.1fx%.1f", shortCover.W, shortCover.H)
	}
}
