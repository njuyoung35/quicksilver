package app

import (
	"bytes"
	"strings"
	"sync"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

type syncBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (b *syncBuffer) Write(p []byte) (int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.Write(p)
}

func (b *syncBuffer) String() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.buf.String()
}

// TestBubbleTeaProgramEmitsTerminalRestoreOnCtrlC runs the real Bubble Tea
// program loop with an in-memory output writer (no TTY is required). It checks
// that the alternate screen is entered and that exiting via Ctrl+C causes
// Bubble Tea to emit the alt-screen exit and cursor-show sequences. A real
// pseudo-terminal/SSH session is not available in this test environment.
func TestBubbleTeaProgramEmitsTerminalRestoreOnCtrlC(t *testing.T) {
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	out := &syncBuffer{}
	p := tea.NewProgram(m, tea.WithInput(nil), tea.WithOutput(out), tea.WithAltScreen())
	errCh := make(chan error, 1)
	go func() {
		_, err := p.Run()
		errCh <- err
	}()

	deadline := time.Now().Add(3 * time.Second)
	for !strings.Contains(out.String(), "\x1b[?1049h") && time.Now().Before(deadline) {
		time.Sleep(5 * time.Millisecond)
	}
	if !strings.Contains(out.String(), "\x1b[?1049h") {
		t.Fatal("program never entered the alternate screen")
	}
	go p.Send(tea.KeyMsg{Type: tea.KeyCtrlC})
	select {
	case err := <-errCh:
		if err != nil {
			t.Fatalf("program returned error: %v", err)
		}
	case <-time.After(3 * time.Second):
		p.Kill()
		t.Fatal("program did not exit after Ctrl+C")
	}
	output := out.String()
	for _, seq := range []string{
		"\x1b[?1049l", // leave alternate screen
		"\x1b[?25h",   // show cursor
	} {
		if !strings.Contains(output, seq) {
			t.Fatalf("program output missing terminal restore sequence %q", seq)
		}
	}
}
