//go:build !tingyu_headless

package images

import "github.com/egoist/mygo/style"

// Color converts to the UI's color type.
func (c RGB) Color() style.Color { return style.RGB(c.R, c.G, c.B) }

// ColorOf converts a UI color back to RGB (alpha is dropped: the pipeline only
// ever handles opaque token colors).
func ColorOf(c style.Color) RGB { return RGB{R: c.R, G: c.G, B: c.B} }
