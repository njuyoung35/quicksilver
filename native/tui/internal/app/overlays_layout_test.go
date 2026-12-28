package app

import (
	"strings"
	"testing"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
)

func assertScreenSizeANSI(t *testing.T, view string, width, height int) {
	t.Helper()
	lines := strings.Split(view, "\n")
	if len(lines) != height {
		t.Fatalf("view has %d lines, want %d", len(lines), height)
	}
	for i, line := range lines {
		if w := lipgloss.Width(line); w > width {
			t.Fatalf("line %d width = %d > %d: %q", i+1, w, width, line)
		}
	}
}

func TestOverlayScreensFitAcceptanceSizes(t *testing.T) {
	for _, size := range []struct {
		name   string
		width  int
		height int
	}{
		{"60x20", 60, 20},
		{"80x24", 80, 24},
		{"120x32", 120, 32},
		{"160x40", 160, 40},
	} {
		size := size
		t.Run(size.name, func(t *testing.T) {
			fc := &fakeClient{todayView: sampleDayView()}
			m := newTestModel(fc)
			tap(m, tea.WindowSizeMsg{Width: size.width, Height: size.height})
			initAndLoad(t, m)

			// Capture editor with Korean composition text.
			tap(m, press("c"))
			m.capture.input.SetValue("한글 입력 중인 본문")
			assertScreenSizeANSI(t, m.View(), size.width, size.height)
			tap(m, tea.KeyMsg{Type: tea.KeyEsc})

			// Settings (including source lines and config note).
			tap(m, press("s"))
			assertScreenSizeANSI(t, m.View(), size.width, size.height)
			tap(m, tea.KeyMsg{Type: tea.KeyEsc})

			// Help viewport.
			tap(m, press("?"))
			assertScreenSizeANSI(t, m.View(), size.width, size.height)
			tap(m, tea.KeyMsg{Type: tea.KeyEsc})

			// Source log detail viewport.
			tap(m, tea.KeyMsg{Type: tea.KeyEnter})
			assertScreenSizeANSI(t, m.View(), size.width, size.height)
		})
	}
}
