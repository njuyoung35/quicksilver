package app

import (
	"context"
	"os"
	"strings"
	"testing"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/uuid7"
)

// TestLiveCaptureThroughApp drives the real Model against a disposable M4
// backend. It is skipped unless QS_LIVE_URL, QS_LIVE_READ_TOKEN and
// QS_LIVE_APPEND_TOKEN are set. It appends one unique log, so it must not be
// pointed at production data.
func TestLiveCaptureThroughApp(t *testing.T) {
	baseURL := os.Getenv("QS_LIVE_URL")
	readToken := os.Getenv("QS_LIVE_READ_TOKEN")
	appendToken := os.Getenv("QS_LIVE_APPEND_TOKEN")
	if baseURL == "" || readToken == "" || appendToken == "" {
		t.Skip("set QS_LIVE_URL, QS_LIVE_READ_TOKEN and QS_LIVE_APPEND_TOKEN to run the live app test")
	}
	client, err := qsapi.NewClient(baseURL, nil)
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	m := New(Options{
		Client:             client,
		URL:                baseURL,
		Zone:               "UTC",
		IncludeRetroactive: true,
		ReadCredential:     NewCredential(readToken, "QS_READ_TOKEN", "", "QS_TOKEN"),
		AppendCredential:   NewCredential(appendToken, "QS_APPEND_TOKEN", "", "QS_TOKEN"),
		Color:              false,
	})
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	init := m.Init()
	tap(m, runCmd(t, init))
	if m.today.err != nil {
		t.Fatalf("initial Today request failed: %v", m.today.err)
	}

	unique, err := uuid7.New()
	if err != nil {
		t.Fatal(err)
	}
	nonce := strings.ReplaceAll(unique, "-", "")[:10]
	body := "tui live capture " + nonce + " 한글"
	tap(m, press("c"))
	for _, r := range body {
		tap(m, press(string(r)))
	}
	submit := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if submit == nil || m.capture.phase != captureSending {
		t.Fatalf("capture did not start submitting: phase=%v", m.capture.phase)
	}
	refresh := tap(m, runCmd(t, submit))
	if m.capture.phase != captureSaved || m.capture.receipt == nil {
		t.Fatalf("capture did not finish: phase=%v err=%v", m.capture.phase, m.capture.err)
	}
	id := m.capture.receiptID
	if len(id) != 36 || id[14] != '7' {
		t.Fatalf("receipt id is not a UUIDv7: %q", id)
	}
	if m.capture.receipt.Status != 201 || m.capture.receipt.Outcome != qsapi.OutcomeInserted {
		t.Fatalf("capture receipt = %+v", m.capture.receipt)
	}
	if !strings.Contains(m.status.text, "201 inserted") || !strings.Contains(m.status.text, id) {
		t.Fatalf("receipt status = %q", m.status.text)
	}
	view := m.View()
	if !strings.Contains(view, "201 inserted | log "+id) {
		t.Fatalf("receipt not displayed:\n%s", view)
	}
	assertNoSecret(t, view, readToken, appendToken)
	if refresh != nil {
		tap(m, runCmd(t, refresh))
	}
	// Close the saved overlay and reload Today; its response must still decode.
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone {
		t.Fatalf("capture overlay did not close: %v", m.overlay)
	}
	reload := tap(m, press("t"))
	if reload != nil {
		tap(m, runCmd(t, reload))
	}
	if m.today.err != nil || m.today.view == nil {
		t.Fatalf("Today reload after live capture failed: %v", m.today.err)
	}
	// The same ID and body are visible through the real read API.
	logs, apiErr := client.Logs(context.Background(), readToken)
	if apiErr != nil {
		t.Fatalf("Logs: %v", apiErr)
	}
	found := false
	for _, log := range logs {
		if log.ID == id && log.Body == body {
			found = true
		}
	}
	if !found {
		t.Fatalf("captured log %s / %q was not returned by /q/logs", id, body)
	}
}
