// Package textw provides display-width-aware text helpers. Terminal cells are
// measured with go-runewidth so Hangul and other wide characters are counted
// as two cells.
package textw

import (
	"strings"

	"github.com/mattn/go-runewidth"
)

// widthCondition fixes ambiguous-width characters to one cell and treats
// emoji neutral characters narrowly. This keeps View output deterministic
// regardless of the terminal locale while still counting Hangul/CJK wide
// characters as two cells.
var widthCondition = &runewidth.Condition{EastAsianWidth: false, StrictEmojiNeutral: true}

// LineWidth returns the display width of a single line. ANSI escapes are not
// present in inputs; callers sanitize and style text separately.
func LineWidth(s string) int {
	return widthCondition.StringWidth(s)
}

// Width returns the widest line in s.
func Width(s string) int {
	max := 0
	for _, line := range strings.Split(s, "\n") {
		if w := LineWidth(line); w > max {
			max = w
		}
	}
	return max
}

// RuneWidth returns the number of terminal cells used by r.
func RuneWidth(r rune) int {
	return widthCondition.RuneWidth(r)
}

// Truncate returns s cut to at most w cells, appending "…" when content was
// removed. If s already fits, it is returned unchanged. The result never
// exceeds w cells.
func Truncate(s string, w int) string {
	if w <= 0 {
		return ""
	}
	if LineWidth(s) <= w {
		return s
	}
	budget := w - 1 // reserve one cell for the ellipsis
	if budget < 0 {
		return ""
	}
	var b strings.Builder
	used := 0
	for _, r := range s {
		rw := widthCondition.RuneWidth(r)
		if used+rw > budget {
			break
		}
		b.WriteRune(r)
		used += rw
	}
	b.WriteRune('…')
	return b.String()
}

// PadRight truncates or pads s with spaces to exactly w cells.
func PadRight(s string, w int) string {
	if w <= 0 {
		return ""
	}
	s = Truncate(s, w)
	used := LineWidth(s)
	if used < w {
		s += strings.Repeat(" ", w-used)
	}
	return s
}

// Wrap breaks s into lines of at most w cells, preserving explicit newlines.
// Empty lines are retained. A wide rune that cannot fit on an empty line is
// replaced with "?" rather than overflowing the width.
func Wrap(s string, w int) []string {
	if w <= 0 {
		return nil
	}
	logical := strings.Split(s, "\n")
	out := make([]string, 0, len(logical))
	for _, line := range logical {
		if line == "" {
			out = append(out, "")
			continue
		}
		var b strings.Builder
		used := 0
		flush := func() {
			out = append(out, b.String())
			b.Reset()
			used = 0
		}
		for _, r := range line {
			rw := widthCondition.RuneWidth(r)
			if rw == 0 {
				b.WriteRune(r)
				continue
			}
			if used+rw > w {
				flush()
				if rw > w {
					// Cannot represent this rune in the requested width.
					b.WriteByte('?')
					used = 1
					continue
				}
			}
			b.WriteRune(r)
			used += rw
		}
		// Always flush the remainder, even when it is empty, so that a line
		// ending exactly on the boundary does not disappear.
		out = append(out, b.String())
	}
	return out
}

// RuneCount returns the number of runes in s, ignoring display width.
func RuneCount(s string) int { return len([]rune(s)) }
