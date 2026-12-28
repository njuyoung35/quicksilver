package app

import (
	"fmt"
	"strings"

	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/textw"
	"github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

// View implements tea.Model. It is deterministic for a given state and
// terminal size; no clock reads, network access or randomness happen here.
func (m *Model) View() string {
	header := m.renderHeader()
	context := m.renderContext()
	content := m.renderContent()
	content = clampLines(content, m.geom.ContentHeight)
	statusLine := m.renderStatus()
	footer := m.renderFooter()

	lines := make([]string, 0, m.height)
	lines = append(lines, header, context)
	lines = append(lines, content...)
	lines = append(lines, statusLine, footer)
	if len(lines) > m.height {
		lines = lines[:m.height]
	}
	for len(lines) < m.height {
		lines = append(lines, "")
	}
	for i := range lines {
		lines[i] = strings.TrimRight(lines[i], " ")
	}
	return strings.Join(lines, "\n")
}

func (m *Model) renderContent() []string {
	switch m.overlay {
	case overlayCapture:
		return m.renderCaptureContent()
	case overlaySettings:
		return m.renderSettingsContent()
	case overlayHelp:
		return strings.Split(m.help.View(), "\n")
	case overlayDetail:
		return strings.Split(m.detail.vp.View(), "\n")
	}
	switch m.active {
	case viewToday:
		return m.renderTodayContent()
	case viewHorizon:
		return m.renderHorizonContent()
	case viewResume:
		return m.renderResumeContent()
	}
	return nil
}

type headerSegment struct {
	text  string
	style lipgloss.Style
}

func (m *Model) renderHeader() string {
	if m.width <= 0 {
		return ""
	}
	pending := m.capture.payload != nil
	unsentSuffix := ""
	if pending {
		unsentSuffix = " | unsent"
	}
	read := m.readCred.SourceShort()
	appendSource := m.appendCred.SourceShort()
	fullRight := "read:" + read + " append:" + appendSource + unsentSuffix
	mediumRight := "r:" + read + " a:" + appendSource + unsentSuffix

	// Full tab row.
	segments := []headerSegment{
		{text: "qs-tui", style: m.theme.Brand},
		{text: "  ", style: m.theme.Muted},
	}
	leftWidth := textw.LineWidth("qs-tui") + 2
	for i, view := range []viewID{viewToday, viewHorizon, viewResume} {
		if i > 0 {
			segments = append(segments, headerSegment{text: "  ", style: m.theme.Muted})
			leftWidth += 2
		}
		text := view.String()
		style := m.theme.TabInactive
		if view == m.active {
			text = "[" + text + "]"
			style = m.theme.TabActive
		}
		segments = append(segments, headerSegment{text: text, style: style})
		leftWidth += textw.LineWidth(text)
	}

	if leftWidth <= m.width {
		candidates := []string{fullRight, mediumRight}
		if pending {
			candidates = append(candidates, "unsent")
		}
		candidates = append(candidates, "read:"+read+" append:"+appendSource, "r:"+read+" a:"+appendSource, "")
		right := ""
		for _, candidate := range candidates {
			if candidate == "" {
				right = ""
				break
			}
			if leftWidth+1+textw.LineWidth(candidate) <= m.width {
				right = candidate
				break
			}
		}
		var b strings.Builder
		for _, segment := range segments {
			b.WriteString(segment.style.Render(segment.text))
		}
		if right != "" {
			gap := m.width - leftWidth - textw.LineWidth(right)
			b.WriteString(strings.Repeat(" ", gap))
			b.WriteString(m.theme.Muted.Render(right))
		}
		return b.String()
	}

	// Narrow fallback: active tab only, plus an unsent marker when it fits.
	active := "[" + m.active.String() + "]"
	shortSuffix := ""
	if pending {
		shortSuffix = " unsent"
	}
	for _, candidate := range []string{"qs-tui " + active + shortSuffix, active + shortSuffix, active} {
		if textw.LineWidth(candidate) <= m.width {
			return m.theme.TabActive.Render(candidate)
		}
	}
	return m.theme.TabActive.Render(textw.Truncate(active, m.width))
}

func (m *Model) renderContext() string {
	text := ""
	switch m.overlay {
	case overlayCapture:
		if p := m.capture.payload; p != nil {
			text = fmt.Sprintf("Capture | frozen tz %s | at %s", sanitize.SingleLine(p.TZ), tz.FormatStamp(p.At, p.TZ))
		} else {
			text = "Capture | tz " + sanitize.SingleLine(m.zone)
		}
	case overlaySettings:
		text = "Settings | " + sanitize.SingleLine(m.url)
	case overlayHelp:
		text = "Help | keys, capture, credentials, data, limits"
	case overlayDetail:
		text = m.detail.title
	default:
		switch m.active {
		case viewToday:
			text = m.todayContextText()
		case viewHorizon:
			text = m.horizonContextText()
		case viewResume:
			text = m.resumeContextText()
		}
	}
	return m.fitPlainLine(text, m.theme.Context)
}

func (m *Model) todayContextText() string {
	parts := []string{"Today"}
	switch {
	case m.today.loading:
		if !m.today.isToday && m.today.day != "" {
			parts = append(parts, m.today.day)
		}
		parts = append(parts, m.zone, "loading")
	case m.today.view != nil:
		v := m.today.view
		parts = append(parts, v.Day, v.ZoneID, retroLabel(m.includeRetro, m.geom.Mode == layout.ModeCompact))
		if v.HasFocus {
			parts = append(parts, "focus: "+sanitize.SingleLine(v.Focus))
		}
		parts = append(parts, fmt.Sprintf("entries %d", len(v.Entries)))
		parts = append(parts, fmt.Sprintf("checkpoints %d", len(v.Checkpoints)))
		parts = append(parts, fmt.Sprintf("retro %d", len(v.Retroactive)))
	case m.today.err != nil:
		if !m.today.isToday && m.today.day != "" {
			parts = append(parts, m.today.day)
		}
		parts = append(parts, m.zone, "error")
	default:
		if !m.today.isToday && m.today.day != "" {
			parts = append(parts, m.today.day)
		}
		parts = append(parts, m.zone)
	}
	return strings.Join(parts, " | ")
}

func retroLabel(on, compact bool) string {
	if compact {
		if on {
			return "retro on"
		}
		return "retro off"
	}
	if on {
		return "retroactive on"
	}
	return "retroactive off"
}

func (m *Model) horizonContextText() string {
	parts := []string{"Horizon"}
	lens := m.horizon.lens
	if m.horizon.data != nil && m.horizon.data.Lens.ID != "" {
		lens = strings.TrimPrefix(m.horizon.data.Lens.ID, "lens/")
	}
	parts = append(parts, "lens "+lens)
	if m.horizon.loading {
		parts = append(parts, "loading")
		return strings.Join(parts, " | ")
	}
	if m.horizon.err != nil {
		parts = append(parts, "error")
		return strings.Join(parts, " | ")
	}
	if m.horizon.data != nil {
		v := m.horizon.data
		if v.Lens.Desc != "" {
			parts = append(parts, sanitize.SingleLine(v.Lens.Desc))
		}
		if v.HasAsOf {
			parts = append(parts, "as-of "+tz.FormatStamp(v.AsOf, m.zone))
		}
		parts = append(parts, fmt.Sprintf("items %d", len(v.Items)))
		if total, ok := summaryInt(v, "total"); ok {
			if visible, ok := summaryInt(v, "visible"); ok {
				parts = append(parts, fmt.Sprintf("visible %d/%d", visible, total))
			} else {
				parts = append(parts, fmt.Sprintf("total %d", total))
			}
		}
		if overflow, ok := summaryBool(v, "wip-overflow?"); ok && overflow {
			parts = append(parts, "WIP overflow")
		}
	}
	return strings.Join(parts, " | ")
}

func (m *Model) resumeContextText() string {
	parts := []string{"Resume"}
	switch {
	case m.resume.loading:
		parts = append(parts, "loading logs")
	case m.resume.err != nil:
		parts = append(parts, "error")
	case !m.resume.loaded:
		parts = append(parts, "not loaded")
	case !m.resume.proj.HasLogs:
		parts = append(parts, "no logs")
	case len(m.resume.proj.Notes) == 0:
		parts = append(parts, fmt.Sprintf("no explicit :planning/resume in %d logs", m.resume.proj.Scanned))
	default:
		parts = append(parts, fmt.Sprintf("%d explicit resume notes", len(m.resume.proj.Notes)))
		parts = append(parts, fmt.Sprintf("%d logs scanned", m.resume.proj.Scanned))
	}
	return strings.Join(parts, " | ")
}

func (m *Model) renderStatus() string {
	if m.status.kind == statusNone || m.status.text == "" {
		return ""
	}
	style := m.theme.Info
	switch m.status.kind {
	case statusSuccess:
		style = m.theme.Success
	case statusError:
		style = m.theme.Error
	case statusInfo:
		style = m.theme.Info
	}
	return m.fitPlainLine(m.status.text, style)
}

func (m *Model) renderFooter() string {
	return m.fitPlainLine(m.footerText(), m.theme.Footer)
}

func (m *Model) footerText() string {
	compact := m.geom.Mode == layout.ModeCompact
	switch m.overlay {
	case overlayCapture:
		switch m.capture.phase {
		case captureEditing:
			if compact {
				return "Enter save | Ctrl+J newline | Esc cancel"
			}
			return "Enter save | Ctrl+J newline | Esc cancel | Ctrl+C quit"
		case captureSending:
			return "Esc cancel request | Ctrl+C quit"
		case captureFailed:
			if compact {
				return "Enter retry | Ctrl+N new | Esc close"
			}
			return "Enter retry same payload | Ctrl+N twice new draft | Esc close (keeps unsent) | Ctrl+C quit"
		case captureSaved:
			if compact {
				return "Enter new | Esc close"
			}
			return "Enter new draft | Esc close | Ctrl+C quit"
		}
	case overlaySettings:
		if compact {
			return "Tab next | Enter save | Esc cancel"
		}
		return "Tab next | Enter save | Esc cancel | Ctrl+X clear memory tokens | Ctrl+C quit"
	case overlayHelp:
		if compact {
			return "j/k scroll | Esc close"
		}
		return "j/k or PgUp/PgDn scroll | Esc close | Ctrl+C quit"
	case overlayDetail:
		if compact {
			return "j/k scroll | Esc close"
		}
		return "j/k or PgUp/PgDn scroll | Esc close | Ctrl+C quit"
	}
	switch m.active {
	case viewToday:
		if compact {
			return "c cap | j/k | [ ] day | ? help"
		}
		if m.geom.Mode == layout.ModeSingle {
			return "j/k select | Enter detail | [ ] day | i retro | c capture | r resume | ? help"
		}
		return "c capture | t today | h horizon | r resume | s settings | i retro | [ ] day | j/k select | Enter detail | ? help"
	case viewHorizon:
		if compact {
			return "j/k | Enter refs | l lens | ? help"
		}
		if m.geom.Mode == layout.ModeSingle {
			return "j/k select | Enter refs | l lens | c capture | t today | ? help"
		}
		return "c capture | t today | r resume | s settings | l lens | j/k select | Enter anchor refs | ? help"
	case viewResume:
		if compact {
			return "j/k | Enter source | c cap | ? help"
		}
		if m.geom.Mode == layout.ModeSingle {
			return "j/k select | Enter source | c capture | t today | ? help"
		}
		return "c capture | t today | h horizon | s settings | j/k select | Enter source log | ? help"
	}
	return "? help | Ctrl+C quit"
}
