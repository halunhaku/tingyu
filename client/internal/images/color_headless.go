//go:build tingyu_headless

package images

// Color is the minimal opaque color value the headless build exposes instead
// of mygo/style's Color, so the image pipeline has no UI toolkit dependency.
type Color struct {
	R, G, B, A uint8
}

// Color converts to the headless color type.
func (c RGB) Color() Color { return Color{R: c.R, G: c.G, B: c.B, A: 255} }

// ColorOf converts a headless color back to RGB (alpha is dropped: the
// pipeline only ever handles opaque token colors).
func ColorOf(c Color) RGB { return RGB{R: c.R, G: c.G, B: c.B} }
