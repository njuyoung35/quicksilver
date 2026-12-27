package app

import "github.com/charmbracelet/lipgloss"

// Theme holds the Lip Gloss styles used by the TUI. With color disabled every
// style is the zero style so View output is plain and deterministic.
type Theme struct {
	Brand       lipgloss.Style
	TabActive   lipgloss.Style
	TabInactive lipgloss.Style
	Context     lipgloss.Style
	Footer      lipgloss.Style
	Info        lipgloss.Style
	Success     lipgloss.Style
	Error       lipgloss.Style
	ListHeader  lipgloss.Style
	ListItem    lipgloss.Style
	Selected    lipgloss.Style
	Body        lipgloss.Style
	BodyTitle   lipgloss.Style
	Label       lipgloss.Style
	Muted       lipgloss.Style
}

// NewTheme builds the color palette. The colors reuse the light/dark semantic
// roles from the M5 web design tokens where practical.
func NewTheme(color bool) Theme {
	if !color {
		return Theme{}
	}
	accent := lipgloss.AdaptiveColor{Light: "#246185", Dark: "#8CC7F5"}
	muted := lipgloss.AdaptiveColor{Light: "#495D73", Dark: "#AAB9CC"}
	errorColor := lipgloss.AdaptiveColor{Light: "#B42318", Dark: "#FF8A80"}
	successColor := lipgloss.AdaptiveColor{Light: "#1B7F3B", Dark: "#7ADB9A"}
	text := lipgloss.AdaptiveColor{Light: "#1B293B", Dark: "#EDF3FA"}
	return Theme{
		Brand:       lipgloss.NewStyle().Foreground(text).Bold(true),
		TabActive:   lipgloss.NewStyle().Foreground(accent).Bold(true),
		TabInactive: lipgloss.NewStyle().Foreground(muted),
		Context:     lipgloss.NewStyle().Foreground(muted),
		Footer:      lipgloss.NewStyle().Foreground(muted),
		Info:        lipgloss.NewStyle().Foreground(accent),
		Success:     lipgloss.NewStyle().Foreground(successColor).Bold(true),
		Error:       lipgloss.NewStyle().Foreground(errorColor).Bold(true),
		ListHeader:  lipgloss.NewStyle().Foreground(muted).Bold(true),
		ListItem:    lipgloss.NewStyle().Foreground(text),
		Selected:    lipgloss.NewStyle().Foreground(accent).Bold(true),
		Body:        lipgloss.NewStyle().Foreground(text),
		BodyTitle:   lipgloss.NewStyle().Foreground(accent).Bold(true),
		Label:       lipgloss.NewStyle().Foreground(muted),
		Muted:       lipgloss.NewStyle().Foreground(muted),
	}
}
