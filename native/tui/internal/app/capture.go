package app

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/charmbracelet/bubbles/textarea"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
)

const captureStatusLines = 3

func newCaptureTextarea() textarea.Model {
	ta := textarea.New()
	ta.Prompt = ""
	ta.ShowLineNumbers = false
	ta.CharLimit = 0
	ta.Placeholder = "What happened? Enter saves; Ctrl+J adds a line."
	ta.FocusedStyle = textarea.Style{}
	ta.BlurredStyle = textarea.Style{}
	ta.Cursor.Style = lipgloss.Style{}
	ta.Cursor.TextStyle = lipgloss.Style{}
	ta.KeyMap.InsertNewline.SetKeys("ctrl+j", "alt+enter")
	return ta
}

func (m *Model) configureCaptureInput() {
	height := m.geom.ContentHeight - captureStatusLines
	if height < 1 {
		height = 1
	}
	width := m.geom.Width - 1
	if width < 1 {
		width = 1
	}
	m.capture.input.SetWidth(width)
	m.capture.input.SetHeight(height)
}

func (m *Model) openCapture() tea.Cmd {
	m.overlay = overlayCapture
	m.capture.discardConfirm = false
	m.status = statusMsg{}
	m.configureCaptureInput()
	if m.capture.payload != nil {
		m.capture.phase = captureFailed
		m.capture.input.SetValue(m.capture.payload.Body)
		m.capture.input.Blur()
	} else {
		m.resetCaptureEditor()
		m.capture.phase = captureEditing
		m.capture.input.SetValue("")
		m.capture.input.Focus()
	}
	return nil
}

func (m *Model) resetCaptureEditor() tea.Cmd {
	if m.capture.cancel != nil {
		m.capture.cancel()
		m.capture.cancel = nil
	}
	m.capture.phase = captureEditing
	m.capture.discardConfirm = false
	m.capture.payload = nil
	m.capture.receipt = nil
	m.capture.receiptID = ""
	m.capture.err = nil
	m.capture.localErr = ""
	return nil
}

// handleCaptureKey routes keys while the capture overlay is open. Only
// Ctrl+C (handled before this call), Esc, Enter and the failed-draft Ctrl+N are
// intercepted; every other key goes to the textarea, so navigation letters
// can be typed safely.
func (m *Model) handleCaptureKey(msg tea.KeyMsg) tea.Cmd {
	switch m.capture.phase {
	case captureEditing:
		switch msg.Type {
		case tea.KeyEsc:
			m.capture.input.Blur()
			_ = m.resetCaptureEditor()
			m.capture.input.SetValue("")
			m.overlay = overlayNone
			m.setStatus(statusInfo, "Capture cancelled.")
			return nil
		case tea.KeyEnter:
			if msg.Alt {
				break
			}
			return m.submitCapture()
		}
		if msg.Type == tea.KeyRunes {
			cleaned := []rune(sanitizeCaptureText(string(msg.Runes)))
			if len(cleaned) == 0 {
				return nil
			}
			msg.Runes = cleaned
		}
		m.capture.localErr = ""
		m.capture.input, _ = m.capture.input.Update(msg)
		return nil
	case captureSending:
		if msg.Type == tea.KeyEsc {
			m.cancelAppend("Request cancelled. The log may or may not have been stored. Enter retries the same payload.")
		}
		return nil
	case captureFailed:
		switch {
		case msg.Type == tea.KeyEnter && !msg.Alt:
			if m.capture.payload == nil {
				// Defensive: without a frozen payload there is nothing to
				// retry, so return to editing.
				m.resetCaptureEditor()
				m.capture.input.Focus()
				return nil
			}
			return m.beginAppend()
		case msg.Type == tea.KeyEsc:
			m.capture.input.Blur()
			m.overlay = overlayNone
			if m.capture.payload != nil {
				m.setStatus(statusError, "Unsent log "+m.capture.payload.ID+" kept in memory (press c).")
			}
			return nil
		case msg.String() == "ctrl+n":
			if !m.capture.discardConfirm {
				m.capture.discardConfirm = true
				m.capture.localErr = "Frozen payload kept. Press Ctrl+N again to discard it and start a new draft."
				return nil
			}
			body := m.capture.input.Value()
			if m.capture.payload != nil {
				body = m.capture.payload.Body
			}
			m.capture.discardConfirm = false
			m.capture.payload = nil
			m.capture.receipt = nil
			m.capture.receiptID = ""
			m.capture.err = nil
			m.capture.localErr = ""
			m.capture.phase = captureEditing
			m.capture.input.SetValue(body)
			m.capture.input.Focus()
			m.configureCaptureInput()
			return nil
		}
		if msg.String() != "ctrl+n" {
			m.capture.discardConfirm = false
		}
		return nil
	case captureSaved:
		switch {
		case msg.Type == tea.KeyEnter && !msg.Alt:
			_ = m.resetCaptureEditor()
			m.status = statusMsg{}
			m.capture.input.SetValue("")
			m.capture.input.Focus()
			m.configureCaptureInput()
			return nil
		case msg.Type == tea.KeyEsc:
			m.capture.input.Blur()
			_ = m.resetCaptureEditor()
			m.capture.input.SetValue("")
			m.overlay = overlayNone
			return nil
		}
		return nil
	}
	return nil
}

func (m *Model) submitCapture() tea.Cmd {
	body := sanitizeCaptureText(m.capture.input.Value())
	if strings.TrimSpace(body) == "" {
		m.capture.localErr = "Body is empty. Type something before saving."
		return nil
	}
	id, err := m.newID()
	if err != nil {
		m.capture.localErr = "Could not create a log ID: " + sanitize.SingleLine(err.Error())
		return nil
	}
	at := m.now().UTC().Truncate(time.Millisecond)
	payload := &capturePayload{
		ID:   id,
		At:   at,
		TZ:   m.zone,
		Body: body,
		Kind: "entry",
	}
	data, err := qsapi.EncodeLogInput(qsapi.LogInput{
		ID:   payload.ID,
		At:   payload.At,
		TZ:   payload.TZ,
		Body: payload.Body,
		Kind: payload.Kind,
	})
	if err != nil {
		m.capture.localErr = "Could not encode the log: " + sanitize.SingleLine(err.Error())
		return nil
	}
	payload.Bytes = data
	m.capture.payload = payload
	m.capture.receipt = nil
	m.capture.receiptID = ""
	m.capture.err = nil
	m.capture.localErr = ""
	m.capture.input.SetValue(body)
	return m.beginAppend()
}

func (m *Model) beginAppend() tea.Cmd {
	if m.capture.payload == nil {
		return nil
	}
	m.capture.discardConfirm = false
	m.capture.attempt++
	attempt := m.capture.attempt
	m.capture.phase = captureSending
	m.capture.receipt = nil
	m.capture.err = nil
	m.capture.localErr = ""
	m.capture.input.Blur()
	ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
	m.capture.cancel = cancel
	payload := m.capture.payload
	token := m.appendCred.Token()
	client := m.client
	return func() tea.Msg {
		result, apiErr := client.AppendLog(ctx, token, payload.Bytes)
		return appendFinishedMsg{attempt: attempt, result: result, err: apiErr}
	}
}

func (m *Model) cancelAppend(message string) {
	if m.capture.cancel != nil {
		m.capture.cancel()
		m.capture.cancel = nil
	}
	m.capture.attempt++
	m.capture.phase = captureFailed
	m.capture.err = nil
	m.capture.localErr = message
	m.capture.input.Blur()
}

func (m *Model) onAppendFinished(msg appendFinishedMsg) tea.Cmd {
	if m.capture.phase != captureSending || msg.attempt != m.capture.attempt {
		return nil
	}
	m.capture.discardConfirm = false
	if m.capture.cancel != nil {
		m.capture.cancel()
		m.capture.cancel = nil
	}
	if msg.err != nil {
		m.capture.phase = captureFailed
		m.capture.err = msg.err
		m.capture.localErr = ""
		m.capture.input.Blur()
		return nil
	}
	if msg.result == nil || m.capture.payload == nil {
		m.capture.phase = captureFailed
		m.capture.localErr = "The server returned an empty append result."
		m.capture.input.Blur()
		return nil
	}
	receiptID := m.capture.payload.ID
	m.capture.phase = captureSaved
	m.capture.receipt = msg.result
	m.capture.receiptID = receiptID
	m.capture.err = nil
	m.capture.localErr = ""
	m.capture.payload = nil
	m.capture.input.SetValue("")
	m.capture.input.Blur()

	status := receiptStatus(msg.result, receiptID) + " | " + receiptCounts(msg.result)
	refresh := tea.Cmd(nil)
	if m.readCred.Token() == "" {
		status += " | read credential missing: views not refreshed"
	} else {
		refresh = m.reloadActiveView(false)
	}
	m.setStatus(statusSuccess, sanitize.SingleLine(status))
	return refresh
}

func receiptHeadline(result *qsapi.AppendResult, id string) string {
	if result == nil {
		return "append finished"
	}
	return fmt.Sprintf("%d %s | log %s", result.Status, result.Outcome, id)
}

func receiptCounts(result *qsapi.AppendResult) string {
	if result == nil {
		return ""
	}
	return fmt.Sprintf("inserted %d skipped %d", result.Inserted, result.Skipped)
}

func receiptStatus(result *qsapi.AppendResult, id string) string {
	return receiptHeadline(result, id)
}

// sanitizeCaptureText neutralizes terminal controls and turns tabs into
// spaces so neither the stored body nor the composer can emit a raw tab.
func sanitizeCaptureText(s string) string {
	return strings.ReplaceAll(sanitize.ForSubmit(s), "\t", "    ")
}

func shortID(id string) string {
	if len(id) <= 8 {
		return id
	}
	return id[:8]
}

// hasUnsentCapture reports whether a quit would discard a draft or a frozen
// payload whose server outcome may still be unknown. Ctrl+C must confirm in
// those cases and still allow a second Ctrl+C to exit immediately afterwards.
func (m *Model) hasUnsentCapture() bool {
	if m.capture.payload != nil {
		return true
	}
	return m.overlay == overlayCapture &&
		m.capture.phase == captureEditing &&
		strings.TrimSpace(m.capture.input.Value()) != ""
}

func (m *Model) quitWithUnsentMessage() string {
	if m.capture.payload != nil {
		return "Unsent log " + m.capture.payload.ID +
			" is still in memory. Press Ctrl+C again to quit without sending."
	}
	return "Unsaved capture draft is still in memory. Press Ctrl+C again to quit and discard it."
}
