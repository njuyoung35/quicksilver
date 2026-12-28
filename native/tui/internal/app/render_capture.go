package app

import (
	"strings"
)

func (m *Model) renderCaptureContent() []string {
	height := m.geom.ContentHeight
	statusLines := m.captureStatusLines()
	textareaHeight := height - captureStatusLines
	if textareaHeight < 0 {
		textareaHeight = 0
	}

	var component []string
	if m.capture.phase != captureSaved {
		component = strings.Split(m.capture.input.View(), "\n")
		component = clampLines(component, textareaHeight)
	} else {
		component = make([]string, textareaHeight)
	}
	out := make([]string, 0, height)
	out = append(out, component...)
	out = append(out, statusLines...)
	out = clampLines(out, height)
	// The component rows are already width-fitted by Bubbles. Only the status
	// rows need fitting, which captureStatusLines has done.
	return out
}

func (m *Model) captureStatusLines() []string {
	info := m.theme.Info
	muted := m.theme.Muted
	body := m.theme.Body
	errorStyle := m.theme.Error
	success := m.theme.Success

	saved := m.capture.phase == captureSaved
	failed := m.capture.phase == captureFailed
	sending := m.capture.phase == captureSending

	var lines []string
	switch {
	case saved:
		headline := receiptHeadline(m.capture.receipt, m.capture.receiptID)
		lines = append(lines,
			m.fitPlainLine(headline, success),
			m.fitPlainLine(receiptCounts(m.capture.receipt), body),
		)
		if m.readCred.Token() == "" {
			lines = append(lines, m.fitPlainLine("Read credential missing: views were not refreshed.", muted))
		} else {
			lines = append(lines, m.fitPlainLine("Enter: new draft | Esc: close", muted))
		}
	case failed:
		errText := m.capture.localErr
		if m.capture.err != nil {
			errText = errorSummary(m.capture.err)
		}
		if strings.TrimSpace(errText) == "" {
			errText = "The send failed."
		}
		id := ""
		if m.capture.payload != nil {
			id = m.capture.payload.ID
		}
		lines = append(lines,
			m.fitPlainLine(errText, errorStyle),
			m.fitPlainLine("ID: "+id, body),
			m.fitPlainLine("Retry reuses the same UUID, at, tz and body.", muted),
		)
	case sending:
		id := ""
		if m.capture.payload != nil {
			id = m.capture.payload.ID
		}
		lines = append(lines,
			m.fitPlainLine("Sending...", info),
			m.fitPlainLine("ID: "+id, body),
			m.fitPlainLine("Esc cancels; a failed send keeps the same payload.", muted),
		)
	default:
		if strings.TrimSpace(m.capture.localErr) != "" {
			lines = append(lines,
				m.fitPlainLine(m.capture.localErr, errorStyle),
				"",
				"",
			)
		} else {
			lines = append(lines,
				m.fitPlainLine("Frozen on save: UUIDv7, at, tz and body. Retries reuse the exact payload.", info),
				"",
				"",
			)
		}
	}
	// Guarantee three status rows even at tiny heights.
	for len(lines) < captureStatusLines {
		lines = append(lines, "")
	}
	if len(lines) > captureStatusLines {
		lines = lines[:captureStatusLines]
	}
	return lines
}
