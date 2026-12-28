package app

import (
	"strings"

	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

const settingsLabelColumn = 13 // widest label (12) plus one separating space

var settingsLabels = [settingsFieldCount]string{
	settingsZone:        "Time zone",
	settingsReadToken:   "Read token",
	settingsAppendToken: "Append token",
}

func newSettingInput(placeholder string, password bool) textinput.Model {
	in := textinput.New()
	in.Prompt = ""
	in.Placeholder = placeholder
	in.CharLimit = 0
	if password {
		in.EchoMode = textinput.EchoPassword
		in.EchoCharacter = '*'
	}
	in.PromptStyle = lipgloss.Style{}
	in.TextStyle = lipgloss.Style{}
	in.PlaceholderStyle = lipgloss.Style{}
	in.CompletionStyle = lipgloss.Style{}
	in.Cursor.Style = lipgloss.Style{}
	return in
}

func (m *Model) tokenPlaceholder(c Credential) string {
	switch {
	case c.memory != "":
		return "set in memory; type to replace"
	case c.roleToken != "" || c.sharedToken != "":
		return "env set; type to override"
	default:
		return "enter token"
	}
}

func (m *Model) openSettings() tea.Cmd {
	m.overlay = overlaySettings
	m.settings = settingsState{}
	zone := newSettingInput("IANA time zone, e.g. Asia/Seoul", false)
	zone.SetValue(m.zone)
	read := newSettingInput(m.tokenPlaceholder(m.readCred), true)
	appendToken := newSettingInput(m.tokenPlaceholder(m.appendCred), true)
	m.settings.fields[settingsZone] = zone
	m.settings.fields[settingsReadToken] = read
	m.settings.fields[settingsAppendToken] = appendToken
	m.settings.focus = settingsZone
	m.configureSettingsFields()
	m.settings.fields[settingsZone].Focus()
	return nil
}

func (m *Model) configureSettingsFields() {
	width := m.geom.Width - settingsLabelColumn
	if width < 1 {
		width = 1
	}
	for i := range m.settings.fields {
		m.settings.fields[i].Width = width
	}
}

func (m *Model) handleSettingsKey(msg tea.KeyMsg) tea.Cmd {
	switch msg.Type {
	case tea.KeyEsc:
		m.overlay = overlayNone
		m.settings = settingsState{}
		return nil
	case tea.KeyTab:
		m.moveSettingsFocus(1)
		return nil
	case tea.KeyShiftTab:
		m.moveSettingsFocus(-1)
		return nil
	case tea.KeyEnter:
		if msg.Alt {
			return nil
		}
		return m.saveSettings()
	}
	if msg.String() == "ctrl+x" {
		m.readCred.ClearMemory()
		m.appendCred.ClearMemory()
		m.settings.fields[settingsReadToken].SetValue("")
		m.settings.fields[settingsAppendToken].SetValue("")
		m.settings.errText = ""
		m.settings.notice = "In-memory credentials cleared; env fallback applies."
		return nil
	}
	if msg.Type == tea.KeyRunes {
		cleaned := singleLineRunes(msg.Runes)
		if len(cleaned) == 0 {
			return nil
		}
		msg.Runes = cleaned
	}
	m.settings.errText = ""
	m.settings.notice = ""
	m.settings.fields[m.settings.focus], _ = m.settings.fields[m.settings.focus].Update(msg)
	return nil
}

func (m *Model) moveSettingsFocus(delta int) {
	old := int(m.settings.focus)
	m.settings.fields[old].Blur()
	next := (old + delta) % int(settingsFieldCount)
	if next < 0 {
		next += int(settingsFieldCount)
	}
	m.settings.focus = settingsField(next)
	m.settings.fields[next].Focus()
}

func (m *Model) saveSettings() tea.Cmd {
	zone := strings.TrimSpace(m.settings.fields[settingsZone].Value())
	if !tz.Valid(zone) {
		m.settings.errText = "Invalid IANA time zone: " + sanitize.SingleLine(zone)
		return nil
	}
	m.zone = zone
	if token := strings.TrimSpace(m.settings.fields[settingsReadToken].Value()); token != "" {
		m.readCred.SetMemory(token)
	}
	if token := strings.TrimSpace(m.settings.fields[settingsAppendToken].Value()); token != "" {
		m.appendCred.SetMemory(token)
	}
	m.overlay = overlayNone
	m.settings = settingsState{}
	m.setStatus(statusInfo, "Settings applied in memory. Tokens are never persisted.")
	return m.reloadActiveView(false)
}

func singleLineRunes(runes []rune) []rune {
	s := sanitize.ForSubmit(string(runes))
	s = strings.Map(func(r rune) rune {
		switch r {
		case '\n', '\r', '\t':
			return -1
		default:
			return r
		}
	}, s)
	return []rune(s)
}
