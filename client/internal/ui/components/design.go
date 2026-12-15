package components

import (
	"github.com/egoist/mygo/plugins/glass"
	"github.com/egoist/mygo/style"
	"github.com/egoist/mygo/ui"

	"github.com/halunhaku/tingyu/client/internal/ui/tokens"
)

// Design is the resolved token set of the frame: palette, density and the
// desktop's corners. Pages and components take it as a value; it changes only
// with the settings and the desktop's theme.
type Design struct {
	P       tokens.Palette
	Compact bool
	// Corners is the desktop's corner preference; its zero value keeps the
	// design's radii, so a frame built without one still looks designed.
	Corners tokens.Corners
}

// DesignFor builds a Design value from brightness, density, and desktop look
// without mutating the window theme.
func DesignFor(dark, compact bool, desktop tokens.Desktop) Design {
	palette := tokens.For(dark)
	if desktop.HasAccent {
		palette = palette.Accented(desktop.Accent)
	}
	corners := desktop.Corners()
	return Design{P: palette, Compact: compact, Corners: corners}
}

// ApplyTheme configures the window's light/dark themes from settings and desktop
// appearance without reading c.Theme(), so it can safely run inside a ui.Effect.
func ApplyTheme(mode string, compact bool, desktop tokens.Desktop) {
	c := ui.Current()
	corners := desktop.Corners()
	lightPalette := tokens.For(false)
	darkPalette := tokens.For(true)
	if desktop.HasAccent {
		lightPalette = lightPalette.Accented(desktop.Accent)
		darkPalette = darkPalette.Accented(desktop.Accent)
	}
	lightBase := *ui.LightTheme()
	darkBase := *ui.DarkTheme()
	lightTheme := lightPalette.Apply(&lightBase, compact, corners)
	darkTheme := darkPalette.Apply(&darkBase, compact, corners)
	switch mode {
	case "light":
		c.SetTheme(lightTheme)
	case "dark":
		c.SetTheme(darkTheme)
	default:
		if desktop.Theme != "" && desktop.Mode != "" {
			if desktop.Dark() {
				c.SetTheme(darkTheme)
			} else {
				c.SetTheme(lightTheme)
			}
			return
		}
		c.SetThemes(lightTheme, darkTheme)
	}
}

// Resolve applies the settings and the desktop's theme to the frame's theme and
// returns the design.
func Resolve(dark, compact bool, desktop tokens.Desktop) Design {
	c := ui.Current()
	base := *c.Theme()
	palette := tokens.For(dark)
	if desktop.HasAccent {
		palette = palette.Accented(desktop.Accent)
	}
	corners := desktop.Corners()
	c.SetTheme(palette.Apply(&base, compact, corners))
	return Design{P: palette, Compact: compact, Corners: corners}
}

// Radius is a design radius under the desktop's corners. Every hand-drawn
// corner goes through here so the client squares them where the compositor
// rounds nothing (Omarchy's `decoration:rounding 0`) and keeps 999 as a pill.
func (d Design) Radius(r float32) float32 { return d.Corners.Radius(r) }

// PagePadding is the inset of a page at this density.
func (d Design) PagePadding() float32 {
	if d.Compact {
		return tokens.CompactPagePad
	}
	return tokens.PagePadding
}

// SidebarWidth is the navigation rail's width at this density (§4.2: 236).
func (d Design) SidebarWidth() float32 {
	if d.Compact {
		return tokens.CompactSidebar
	}
	return tokens.SidebarWidth
}

// RowHeight is a track row's height at this density (§4.2: 44).
func (d Design) RowHeight() float32 {
	if d.Compact {
		return tokens.CompactRowHeight
	}
	return tokens.TableRowHeight
}

// Bg is the page background.
func (d Design) Bg() ui.Element {
	return ui.Box().Style(style.Width(style.Fill), style.Height(style.Fill), style.Background(d.P.Canvas))
}

// Text is a token-typed text.
func (d Design) Text(role tokens.Role, s string) ui.Element {
	return tokens.Text(role, s)
}

// Textf is a token-typed formatted text.
func (d Design) Textf(role tokens.Role, format string, args ...any) ui.Element {
	return tokens.Textf(role, format, args...)
}

// Muted is Small in the secondary color.
func (d Design) Muted(s string) ui.Element {
	return d.Text(tokens.Small, s).Style(style.TextColor(d.P.TextSecondary))
}

// Tertiary is Overline in the tertiary color (the group label / table header).
func (d Design) Tertiary(s string) ui.Element {
	return d.Text(tokens.Overline, s).Style(style.TextColor(d.P.TextTertiary))
}

// RimColor returns a subtle translucent hairline rim for covers, cards, and glass.
func (d Design) RimColor() style.Color {
	if d.P.Dark {
		return style.RGBA(255, 255, 255, 0.10)
	}
	return style.RGBA(18, 18, 22, 0.08)
}

// HairlineColor returns a soft divider color that separates without harsh lines.
func (d Design) HairlineColor() style.Color {
	if d.P.Dark {
		return style.RGBA(255, 255, 255, 0.07)
	}
	return d.P.Border.Alpha(0.85)
}

// CardShadow returns a refined multi-layer elevation shadow for cards.
func (d Design) CardShadow() style.Attr {
	if d.P.Dark {
		return style.Shadow(
			style.BoxShadow{X: 0, Y: 10, Blur: 28, Spread: -12, Color: style.RGBA(0, 0, 0, 0.48)},
			style.BoxShadow{X: 0, Y: 1, Blur: 2, Spread: 0, Color: style.RGBA(0, 0, 0, 0.35)},
		)
	}
	return style.Shadow(
		style.BoxShadow{X: 0, Y: 8, Blur: 24, Spread: -10, Color: style.RGBA(18, 18, 24, 0.10)},
		style.BoxShadow{X: 0, Y: 1, Blur: 3, Spread: 0, Color: style.RGBA(18, 18, 24, 0.06)},
	)
}

// CoverShadow returns the resting contact + ambient shadow for album artwork.
func (d Design) CoverShadow() style.Attr {
	if d.P.Dark {
		return style.Shadow(
			style.BoxShadow{X: 0, Y: 10, Blur: 24, Spread: -8, Color: style.RGBA(0, 0, 0, 0.55)},
			style.BoxShadow{X: 0, Y: 2, Blur: 6, Spread: -2, Color: style.RGBA(0, 0, 0, 0.38)},
		)
	}
	return style.Shadow(
		style.BoxShadow{X: 0, Y: 8, Blur: 20, Spread: -6, Color: style.RGBA(20, 20, 26, 0.18)},
		style.BoxShadow{X: 0, Y: 2, Blur: 5, Spread: -1, Color: style.RGBA(20, 20, 26, 0.10)},
	)
}

// CoverHoverShadow returns the elevated shadow when hovering an album card.
func (d Design) CoverHoverShadow() style.Attr {
	if d.P.Dark {
		return style.Shadow(
			style.BoxShadow{X: 0, Y: 16, Blur: 34, Spread: -10, Color: style.RGBA(0, 0, 0, 0.68)},
			style.BoxShadow{X: 0, Y: 4, Blur: 10, Spread: -2, Color: style.RGBA(0, 0, 0, 0.45)},
		)
	}
	return style.Shadow(
		style.BoxShadow{X: 0, Y: 14, Blur: 28, Spread: -8, Color: style.RGBA(20, 20, 26, 0.24)},
		style.BoxShadow{X: 0, Y: 4, Blur: 8, Spread: -2, Color: style.RGBA(20, 20, 26, 0.12)},
	)
}

// Button is a secondary control: 32 high, radius 8, label 12/500 (§10-8).
func (d Design) Button(label string) ui.Element {
	return ui.Button(label).Style(
		style.Height(tokens.ToolbarControl),
		style.Radius(d.Radius(tokens.RadiusSM)),
		style.FontSize(12),
		style.FontWeight(500),
		style.Cursor(style.CursorPointer),
		style.Pressed(style.Scale(0.97)),
	)
}

// PrimaryButton is the accent button of a toolbar (§10-8: 主按钮朱红).
func (d Design) PrimaryButton(label string) ui.Element {
	return ui.PrimaryButton(label).Style(
		style.Height(tokens.ToolbarControl),
		style.Radius(d.Radius(tokens.RadiusSM)),
		style.FontSize(12),
		style.FontWeight(600),
		style.Cursor(style.CursorPointer),
		style.Shadow(style.BoxShadow{X: 0, Y: 4, Blur: 12, Spread: -4, Color: d.P.Accent.Alpha(0.45)}),
		style.Pressed(style.Scale(0.97)),
	)
}

// GhostIconButton is a borderless circular/rounded icon button with subtle hover
// and tactile press feedback, eliminating clunky rectangular borders.
func (d Design) GhostIconButton(icon *ui.SVG, size, iconSize float32, color style.Color, label string) ui.Element {
	hoverBg := d.P.Hover
	if d.P.Dark {
		hoverBg = style.RGBA(255, 255, 255, 0.09)
	}
	e := ui.Button("").Style(
		style.Width(size),
		style.Height(size),
		style.Padding(0),
		style.Radius(size/2),
		style.Background(style.Transparent),
		style.BorderWidth(0),
		style.BorderColor(style.Transparent),
		style.Align(style.Center),
		style.Justify(style.Center),
		style.Cursor(style.CursorPointer),
		style.Hover(style.Background(hoverBg)),
		style.Pressed(style.Scale(0.93)),
	).Tooltip(label).Label(label)
	e.Children(func() {
		ui.Icon(icon).Style(style.FontSize(iconSize), style.TextColor(color))
	})
	return e
}

// GlassIconButton is a translucent circular glass control for the Stage and overlays.
func (d Design) GlassIconButton(icon *ui.SVG, size, iconSize float32, color style.Color, label string) ui.Element {
	bg := style.RGBA(255, 255, 255, 0.55)
	hoverBg := style.RGBA(255, 255, 255, 0.78)
	if d.P.Dark {
		bg = style.RGBA(255, 255, 255, 0.08)
		hoverBg = style.RGBA(255, 255, 255, 0.16)
	}
	e := ui.Button("").Style(
		style.Width(size),
		style.Height(size),
		style.Padding(0),
		style.Radius(size/2),
		style.Background(bg),
		style.BorderWidth(1),
		style.BorderColor(d.RimColor()),
		style.Align(style.Center),
		style.Justify(style.Center),
		style.Cursor(style.CursorPointer),
		style.Hover(style.Background(hoverBg)),
		style.Pressed(style.Scale(0.93)),
	).Tooltip(label).Label(label)
	e.Children(func() {
		ui.Icon(icon).Style(style.FontSize(iconSize), style.TextColor(color))
	})
	return e
}

// IconButton is a button showing only an icon, named for assistive technology.
func (d Design) IconButton(icon *ui.SVG, label string) ui.Element {
	return d.GhostIconButton(icon, tokens.ToolbarControl, tokens.IconNormal, d.P.TextSecondary, label)
}

// IconSize is an icon-only element of a given size and color.
func (d Design) IconSize(icon *ui.SVG, size float32, color style.Color) ui.Element {
	return ui.Icon(icon).Style(style.FontSize(size), style.TextColor(color))
}

// BindString wraps a mutable *string into a MyGo 1.0 *ui.Signal[string].
// Callers should also wire OnChange(func() { *ptr = sig.Peek(); ... }) so edits
// land synchronously on *ptr; when sync != nil, external writes to *ptr are
// pulled into the signal whenever sync() changes.
func BindString(ptr *string, sync func() uint64) *ui.Signal[string] {
	sig := ui.NewSignal(*ptr)
	if sync != nil {
		ui.Watch(sync, func(_, _ uint64) {
			if *ptr != sig.Peek() {
				sig.Set(*ptr)
			}
		})
	}
	return sig
}

// SearchBox is a search affordance with the design's own Chinese placeholder:
// MyGo's SearchField fixes "Search"/"Clear" in English, which does not match
// the client, so the magnifier sits beside a normal text input. The callbacks
// run for the inner input.
func (d Design) SearchBox(query *string, label, hint string, autoFocus bool, onChange, onSubmit func(), onKey func(ui.TextKey) bool) ui.Element {
	return d.SearchBoxWidth(query, label, hint, 0, autoFocus, onChange, onSubmit, onKey)
}

// SearchBoxWidth is SearchBox with an explicit width (0 keeps the layout's).
func (d Design) SearchBoxWidth(query *string, label, hint string, width float32, autoFocus bool, onChange, onSubmit func(), onKey func(ui.TextKey) bool) ui.Element {
	return d.SearchBoxSynced(query, nil, label, hint, width, autoFocus, onChange, onSubmit, onKey)
}

// SearchBoxSynced is SearchBoxWidth with an optional signal version to pull external *query edits.
func (d Design) SearchBoxSynced(query *string, sync func() uint64, label, hint string, width float32, autoFocus bool, onChange, onSubmit func(), onKey func(ui.TextKey) bool) ui.Element {
	sig := BindString(query, sync)
	var inputEl ui.Element
	surfaceBg := d.P.SurfaceRaised
	if d.P.Dark {
		surfaceBg = style.RGBA(255, 255, 255, 0.05)
	}
	attrs := []style.Attr{
		style.Align(style.Center),
		style.Gap(tokens.Space8),
		style.Height(tokens.ToolbarControl),
		style.Padding(0, tokens.Space10, 0, tokens.Space10),
		style.Radius(d.Radius(tokens.RadiusSM)),
		style.BorderWidth(1),
		style.BorderColor(func() style.Color {
			if inputEl.Valid() && inputEl.Focused() {
				return d.P.Accent
			}
			return d.P.Border
		}),
		style.Background(surfaceBg),
		style.Cursor(style.CursorText),
	}
	if width > 0 {
		attrs = append(attrs, style.Width(width))
	}
	row := ui.Row().Style(attrs...)
	row.OnClick(func() {
		if inputEl.Valid() {
			inputEl.Focus()
		}
	})
	row.Children(func() {
		ui.Icon(IconSearch).Style(style.FontSize(tokens.IconCompact), style.TextColor(d.P.TextTertiary))
		// Only the outer row owns the search field's decoration.
		input := ui.TextInputBase(sig).Placeholder(hint).OnChange(func() {
			*query = sig.Peek()
			if onChange != nil {
				onChange()
			}
		})
		if onSubmit != nil {
			input.OnSubmit(onSubmit)
		}
		if onKey != nil {
			input.OnTextKey(onKey)
		}
		el := input.Label(label).
			Style(style.Grow(1), style.MinWidth(0), style.Height(style.Fill), style.TextColor(d.P.TextPrimary))
		if autoFocus {
			el.AutoFocus()
		}
		inputEl = el
	})
	return row
}

// Divider is a one-pixel rule.
func (d Design) Divider() ui.Element {
	return ui.Box().Style(style.Height(1), style.Width(style.Fill), style.Background(d.HairlineColor()))
}

// Card is the surface panel the design uses for grouped content.
func (d Design) Card() ui.Element {
	return ui.Column().Style(
		style.Padding(tokens.Space20),
		style.Gap(tokens.Space12),
		style.Radius(d.Radius(tokens.RadiusLG)),
		style.Background(d.P.SurfaceRaised),
		style.BorderWidth(1),
		style.BorderColor(d.P.Border),
		d.CardShadow(),
	)
}

// Tag is a small count/label pill on the sunken surface.
func (d Design) Tag(label string) ui.Element {
	e := ui.Row().Style(style.Padding(tokens.Space8, 3), style.Radius(d.Radius(tokens.RadiusFull)), style.Background(d.P.SurfaceSunken), style.Align(style.Center))
	e.Children(func() {
		tokens.Tabular(d.Text(tokens.NumSm, label)).Style(style.TextColor(d.P.TextSecondary))
	})
	return e
}

// AccentTag is the playing/count pill in the accent soft tint.
func (d Design) AccentTag(label string) ui.Element {
	e := ui.Row().Style(style.Padding(tokens.Space8, 3), style.Radius(d.Radius(tokens.RadiusFull)), style.Background(d.P.AccentSoft), style.Align(style.Center))
	e.Children(func() {
		tokens.Tabular(d.Text(tokens.NumSm, label)).Style(style.TextColor(d.P.Accent))
	})
	return e
}

// ClearGlass is the material of the long surfaces that frame content: the
// sidebar and the transport bar (§10-14). Clear glass keeps the surface's own
// tone instead of frosting it white — the measured reason is in §1.2: Regular
// glass lifts the dark theme to about #555556 whatever its tint, which would
// make a sidebar lighter than the page it frames.
func (d Design) ClearGlass(clarity float32) glass.Glass {
	return glass.Glass{
		Style:   glass.Clear,
		Tint:    d.P.GlassTint.Alpha(d.P.GlassAlpha),
		Clarity: clarity,
	}
}

// Overlay is the popover frame of §10-14: the page under the palette's scrim,
// and the floating panel on top of it. MyGo's own Modal fixes its scrim at 40%
// black, which the dark palette asks to be 56%; DialogBase takes the backdrop's
// own colour, so the tokens decide here.
func (d Design) Overlay(open *ui.Signal[bool], onClose func(), panel func()) {
	ui.Watch(open.Get, func(isOpen, prev bool) {
		if prev && !isOpen && onClose != nil {
			onClose()
		}
	})
	ui.DialogBase(open, func(back, card ui.Element) {
		back.Style(style.Background(d.P.Scrim))
		card.Style(style.Shadow(
			style.BoxShadow{X: 0, Y: 28, Blur: 68, Spread: -18, Color: style.RGBA(0, 0, 0, 0.45)},
			style.BoxShadow{X: 0, Y: 4, Blur: 14, Spread: -2, Color: style.RGBA(0, 0, 0, 0.22)},
		))
		panel()
	})
}

// RegularGlass is the material of a surface floating over content: the command
// palette, the match dialog, the source panel (§10-14). Its frost is the
// elevation cue, so it is only used where a surface really is raised.
func (d Design) RegularGlass() glass.Glass {
	return glass.Glass{
		Style:   glass.Regular,
		Tint:    d.P.GlassTint.Alpha(tokens.GlassPopoverAlpha),
		Clarity: 0.3,
	}
}
