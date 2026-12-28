package app

import (
	"fmt"
	"strings"

	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/textw"
)

func (m *Model) renderSettingsContent() []string {
	width := m.geom.Width
	var lines []string
	lines = m.appendSettingsText(lines, "Server URL: "+m.url, m.theme.Muted, 0)
	if m.configPath != "" {
		lines = m.appendSettingsText(lines, "Config file (url/tz only; tokens ignored): "+m.configPath, m.theme.Muted, 0)
	}
	for i := settingsField(0); i < settingsFieldCount; i++ {
		label := fmt.Sprintf("%-*s", settingsLabelColumn, settingsLabels[i])
		inputView := m.settings.fields[i].View()
		if width >= settingsLabelColumn+1 {
			lines = append(lines, m.theme.Label.Render(label)+inputView)
		} else {
			lines = append(lines, m.theme.Label.Render(strings.TrimSpace(label)))
			lines = append(lines, inputView)
		}
		switch i {
		case settingsReadToken:
			lines = m.appendSettingsText(lines, "source: "+m.readCred.Source(), m.theme.Muted, settingsLabelColumn)
		case settingsAppendToken:
			lines = m.appendSettingsText(lines, "source: "+m.appendCred.Source(), m.theme.Muted, settingsLabelColumn)
		}
	}
	lines = append(lines, "")
	lines = m.appendSettingsText(lines,
		"Tokens stay in memory only and are never written to disk. Empty token fields keep the current credential.",
		m.theme.Muted, 0)
	if strings.TrimSpace(m.settings.errText) != "" {
		lines = m.appendSettingsText(lines, m.settings.errText, m.theme.Error, 0)
	}
	if strings.TrimSpace(m.settings.notice) != "" {
		lines = m.appendSettingsText(lines, m.settings.notice, m.theme.Info, 0)
	}
	return clampLines(lines, m.geom.ContentHeight)
}

func (m *Model) appendSettingsText(lines []string, text string, style lipgloss.Style, indent int) []string {
	width := m.geom.Width
	if width < 1 {
		return lines
	}
	if indent < 0 {
		indent = 0
	}
	if indent >= width {
		indent = width - 1
	}
	available := width - indent
	if available < 1 {
		available = 1
	}
	for _, wrapped := range textw.Wrap(sanitize.Display(text), available) {
		line := strings.Repeat(" ", indent) + wrapped
		line = textw.Truncate(line, width)
		lines = append(lines, style.Render(line))
	}
	return lines
}
