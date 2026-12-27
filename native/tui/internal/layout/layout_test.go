package layout

import "testing"

func TestAcceptanceBreakpoints(t *testing.T) {
	t.Parallel()
	cases := []struct {
		w, h       int
		wantMode   Mode
		wantList   int
		wantBody   int
		wantGutter int
		extended   bool
	}{
		{60, 20, ModeCompact, 0, 60, 0, false},
		{80, 24, ModeSingle, 0, 80, 0, false},
		{120, 32, ModeSplit, 28, 91, 1, false},
		{160, 40, ModeExpanded, 36, 123, 1, true},
	}
	for _, tc := range cases {
		g := Compute(tc.w, tc.h)
		if g.Mode != tc.wantMode {
			t.Errorf("%dx%d mode = %s, want %s", tc.w, tc.h, g.Mode, tc.wantMode)
		}
		if g.ListWidth != tc.wantList || g.BodyWidth != tc.wantBody || g.GutterWidth != tc.wantGutter {
			t.Errorf("%dx%d geometry = %+v", tc.w, tc.h, g)
		}
		if g.ShowExtendedMeta != tc.extended {
			t.Errorf("%dx%d extended = %v", tc.w, tc.h, g.ShowExtendedMeta)
		}
		if g.ContentHeight != tc.h-ChromeRows {
			t.Errorf("%dx%d content height = %d", tc.w, tc.h, g.ContentHeight)
		}
		if g.Mode != ModeSingle && g.Mode != ModeCompact {
			if g.ListWidth+g.GutterWidth+g.BodyWidth != tc.w {
				t.Errorf("%dx%d columns do not add up: %+v", tc.w, tc.h, g)
			}
		}
	}
}

func TestBreakpointBoundaries(t *testing.T) {
	t.Parallel()
	cases := []struct {
		width int
		mode  Mode
	}{
		{0, ModeCompact}, {59, ModeCompact}, {79, ModeCompact},
		{80, ModeSingle}, {119, ModeSingle},
		{120, ModeSplit}, {159, ModeSplit},
		{160, ModeExpanded}, {240, ModeExpanded},
	}
	for _, tc := range cases {
		if got := Compute(tc.width, 24).Mode; got != tc.mode {
			t.Errorf("width %d mode = %s, want %s", tc.width, got, tc.mode)
		}
	}
}

func TestSingleColumnHeightsAddUp(t *testing.T) {
	t.Parallel()
	for _, size := range []struct{ w, h int }{{60, 20}, {79, 24}, {80, 24}, {119, 32}} {
		g := Compute(size.w, size.h)
		if g.Mode != ModeSingle && g.Mode != ModeCompact {
			t.Fatalf("%dx%d is not single column: %s", size.w, size.h, g.Mode)
		}
		if g.ListHeight+g.DividerRows+g.BodyHeight != g.ContentHeight {
			t.Errorf("%dx%d: list %d + divider %d + body %d != content %d", size.w, size.h, g.ListHeight, g.DividerRows, g.BodyHeight, g.ContentHeight)
		}
		if g.ListHeight < 1 || g.BodyHeight < 1 {
			t.Errorf("%dx%d: list/body heights = %d/%d", size.w, size.h, g.ListHeight, g.BodyHeight)
		}
	}
}

func TestTinyTerminalDoesNotPanic(t *testing.T) {
	t.Parallel()
	for w := 0; w <= 12; w++ {
		for h := 0; h <= 8; h++ {
			g := Compute(w, h)
			if g.BodyWidth < 0 || g.ListWidth < 0 || g.GutterWidth < 0 || g.ContentHeight < 0 || g.ListHeight < 0 || g.BodyHeight < 0 {
				t.Fatalf("%dx%d geometry has negative dimensions: %+v", w, h, g)
			}
		}
	}
}

func TestListWindow(t *testing.T) {
	t.Parallel()
	cases := []struct {
		total, selected, height int
		wantStart, wantEnd      int
	}{
		{0, 0, 10, 0, 0},
		{5, 0, 10, 0, 5},
		{100, 0, 10, 0, 10},
		{100, 5, 10, 0, 10},
		{100, 50, 10, 45, 55},
		{100, 99, 10, 90, 100},
		{100, -5, 10, 0, 10},
		{100, 500, 10, 90, 100},
		{100, 5, 0, 0, 0},
		{100, 5, -1, 0, 0},
		{9, 4, 10, 0, 9},
		{10, 9, 10, 0, 10},
	}
	for _, tc := range cases {
		start, end := ListWindow(tc.total, tc.selected, tc.height)
		if start != tc.wantStart || end != tc.wantEnd {
			t.Errorf("ListWindow(%d,%d,%d) = (%d,%d), want (%d,%d)", tc.total, tc.selected, tc.height, start, end, tc.wantStart, tc.wantEnd)
		}
		if end < start {
			t.Errorf("ListWindow returned inverted range")
		}
	}
}
