package app

import (
	"strings"

	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/textw"
)

type styledText struct {
	text  string
	style lipgloss.Style
}

type paneLine struct {
	text  string
	style lipgloss.Style
}

// wrapStyledLines sanitizes every line, wraps it to width, and carries the
// line style to each wrapped row. Display-width measurement happens after
// control-sequence removal and tab expansion.
func wrapStyledLines(lines []styledText, width int) []paneLine {
	out := make([]paneLine, 0, len(lines))
	for _, line := range lines {
		text := sanitize.Display(line.text)
		for _, wrapped := range textw.Wrap(text, width) {
			out = append(out, paneLine{text: wrapped, style: line.style})
		}
	}
	return out
}

// fitPane returns exactly height rows of exactly width cells. Each row is
// styled after fitting so ANSI escapes can never change the layout width.
func fitPane(lines []paneLine, width, height int) []string {
	if width < 0 {
		width = 0
	}
	if height < 0 {
		height = 0
	}
	out := make([]string, 0, height)
	blank := strings.Repeat(" ", width)
	for i := 0; i < height; i++ {
		if i >= len(lines) {
			out = append(out, blank)
			continue
		}
		text := sanitize.Display(lines[i].text)
		text = textw.Truncate(text, width)
		if used := textw.LineWidth(text); used < width {
			text += strings.Repeat(" ", width-used)
		}
		out = append(out, lines[i].style.Render(text))
	}
	return out
}

// clipPaneWithHint keeps content within height rows and uses the last row for
// an overflow hint when the content does not fit.
func clipPaneWithHint(lines []paneLine, height int, hint paneLine) []paneLine {
	if height <= 0 || len(lines) <= height {
		return lines
	}
	if height == 1 {
		return lines[:1]
	}
	out := make([]paneLine, 0, height)
	out = append(out, lines[:height-1]...)
	out = append(out, hint)
	return out
}

// renderMessage renders a full-width, full-height text block.
func (m *Model) renderMessage(parts []styledText) []string {
	return fitPane(wrapStyledLines(parts, m.geom.Width), m.geom.Width, m.geom.ContentHeight)
}

// fitPlainLine truncates a single chrome line and styles it. Used for header
// context/status/footer lines, which are not padded to the full width.
func (m *Model) fitPlainLine(text string, style lipgloss.Style) string {
	text = sanitize.SingleLine(text)
	text = textw.Truncate(text, m.geom.Width)
	return style.Render(text)
}

// wrapText sanitizes text and wraps it to width while preserving explicit
// newlines. Used by help and viewport-backed detail content.
func wrapText(text string, width int) string {
	if width <= 0 {
		return ""
	}
	text = sanitize.Display(text)
	return strings.Join(textw.Wrap(text, width), "\n")
}

func clampLines(lines []string, height int) []string {
	if height < 0 {
		height = 0
	}
	if len(lines) > height {
		return lines[:height]
	}
	for len(lines) < height {
		lines = append(lines, "")
	}
	return lines
}
