package app

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	tea "github.com/charmbracelet/bubbletea"
)

// TestTodayGoldenTranscripts locks deterministic View output for the four
// acceptance sizes. Run with UPDATE_GOLDEN=1 to regenerate after intentional
// layout changes.
func TestTodayGoldenTranscripts(t *testing.T) {
	sizes := []struct {
		name   string
		width  int
		height int
	}{
		{"60x20", 60, 20},
		{"80x24", 80, 24},
		{"120x32", 120, 32},
		{"160x40", 160, 40},
	}
	for _, size := range sizes {
		size := size
		t.Run(size.name, func(t *testing.T) {
			fc := &fakeClient{todayView: sampleDayView()}
			m := newTestModel(fc)
			tap(m, tea.WindowSizeMsg{Width: size.width, Height: size.height})
			initAndLoad(t, m)
			view := m.View()
			assertScreenSize(t, view, size.width, size.height)
			got := view + "\n"
			path := filepath.Join("testdata", "today-"+size.name+".golden")
			if os.Getenv("UPDATE_GOLDEN") == "1" {
				if err := os.MkdirAll("testdata", 0o755); err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(path, []byte(got), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			want, err := os.ReadFile(path)
			if err != nil {
				t.Fatalf("read golden %s (run UPDATE_GOLDEN=1): %v", path, err)
			}
			if got != string(want) {
				t.Fatalf("golden mismatch for %s\n--- got ---\n%s\n--- want ---\n%s", size.name, got, want)
			}
		})
	}
}

func TestGoldenSanitizesControlCharacters(t *testing.T) {
	// Not a golden file: ensure a transcript never contains terminal controls
	// even when a log body does.
	fc := &fakeClient{todayView: sampleDayView()}
	fc.todayView.Entries[0].Body = "ansi \x1b[31mred\x1b[0m and bell \x07"
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	view := m.View()
	if strings.ContainsAny(view, "\x1b\x07") {
		t.Fatalf("transcript contains terminal controls: %q", view)
	}
	if !strings.Contains(view, "ansi red and bell") {
		t.Fatalf("sanitized content missing:\n%s", view)
	}
}
