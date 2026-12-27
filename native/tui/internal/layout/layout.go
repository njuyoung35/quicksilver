// Package layout computes the responsive screen geometry used by the TUI.
//
// The four named breakpoints mirror the TX-035 acceptance sizes:
//
//	< 80 cols          compact single-column fallback (60x20)
//	80..119 cols       single column (80x24)
//	120..159 cols      list 28 cells + body (120x32)
//	>= 160 cols        expanded list + body (160x40)
//
// Height only affects how many content rows are available. The screen always
// reserves one row each for the tab/header bar, context line, status line and
// key hints.
package layout

// Mode is the responsive presentation mode.
type Mode int

const (
	ModeCompact Mode = iota
	ModeSingle
	ModeSplit
	ModeExpanded
)

func (m Mode) String() string {
	switch m {
	case ModeCompact:
		return "compact"
	case ModeSingle:
		return "single"
	case ModeSplit:
		return "split"
	case ModeExpanded:
		return "expanded"
	default:
		return "unknown"
	}
}

// Chrome rows reserved outside the content area.
const (
	HeaderRows  = 1
	ContextRows = 1
	StatusRows  = 1
	FooterRows  = 1
	ChromeRows  = HeaderRows + ContextRows + StatusRows + FooterRows
)

// Geometry describes how to lay out one frame. Widths are terminal cells.
type Geometry struct {
	Width  int
	Height int
	Mode   Mode

	ContentHeight int

	// PaneWidth is the width available to the active view (full terminal
	// width). BodyWidth in a single/compact layout equals PaneWidth.
	PaneWidth int

	// ListWidth is 0 for single/compact layouts. GutterWidth is 1 when the
	// list and body are side by side.
	ListWidth   int
	GutterWidth int
	BodyWidth   int

	// ListHeight and BodyHeight apply to single/compact layouts, where the
	// list and body are stacked. DividerRows is 1 in that case.
	ListHeight  int
	BodyHeight  int
	DividerRows int

	// ShowExtendedMeta is true for the expanded breakpoint.
	ShowExtendedMeta bool
}

// Compute returns the geometry for a terminal of width x height cells. The
// result never contains negative dimensions.
func Compute(width, height int) Geometry {
	if width < 0 {
		width = 0
	}
	if height < 0 {
		height = 0
	}
	g := Geometry{Width: width, Height: height, PaneWidth: width}
	switch {
	case width >= 160:
		g.Mode = ModeExpanded
	case width >= 120:
		g.Mode = ModeSplit
	case width >= 80:
		g.Mode = ModeSingle
	default:
		g.Mode = ModeCompact
	}

	g.ContentHeight = height - ChromeRows
	if g.ContentHeight < 0 {
		g.ContentHeight = 0
	}

	switch g.Mode {
	case ModeSplit:
		g.ListWidth = 28
		g.GutterWidth = 1
	case ModeExpanded:
		g.ListWidth = 36
		g.GutterWidth = 1
	default:
		g.ListWidth = 0
		g.GutterWidth = 0
	}
	if g.ListWidth > 0 {
		g.BodyWidth = width - g.ListWidth - g.GutterWidth
		if g.BodyWidth < 0 {
			g.BodyWidth = 0
		}
	} else {
		g.BodyWidth = width
		g.ListHeight, g.BodyHeight, g.DividerRows = stackedHeights(g.ContentHeight)
	}
	if g.Mode == ModeExpanded {
		g.ShowExtendedMeta = true
	}
	return g
}

// stackedHeights splits a single-column content area between list, divider and
// body. About two fifths is given to the list, with the rest reserved for the
// selected source body.
func stackedHeights(contentHeight int) (listHeight, bodyHeight, dividerRows int) {
	if contentHeight <= 0 {
		return 0, 0, 0
	}
	if contentHeight <= 2 {
		return contentHeight, 0, 0
	}
	desired := contentHeight * 2 / 5
	if desired < 1 {
		desired = 1
	}
	if desired > contentHeight-2 {
		desired = contentHeight - 2
	}
	return desired, contentHeight - desired - 1, 1
}

// ListWindow returns the half-open range [start,end) of visible rows for a
// list of total rows with the selected row kept in view. It centers the
// selection when possible and never returns an invalid range.
func ListWindow(total, selected, height int) (start, end int) {
	if height <= 0 || total <= 0 {
		return 0, 0
	}
	if selected < 0 {
		selected = 0
	}
	if selected >= total {
		selected = total - 1
	}
	if total <= height {
		return 0, total
	}
	start = selected - height/2
	if start < 0 {
		start = 0
	}
	if start+height > total {
		start = total - height
	}
	return start, start + height
}
