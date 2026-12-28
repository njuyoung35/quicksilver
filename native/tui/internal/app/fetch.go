package app

import (
	"context"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

// Message types for asynchronous requests. Each carries the request sequence
// so a late response can be discarded.

type dayLoadedMsg struct {
	seq  int
	view *qsapi.DayView
}

type dayFailedMsg struct {
	seq int
	err *qsapi.APIError
}

type horizonLoadedMsg struct {
	seq  int
	data *qsapi.Horizon
}

type horizonFailedMsg struct {
	seq int
	err *qsapi.APIError
}

type resumeLoadedMsg struct {
	seq  int
	logs []qsapi.LogEntry
}

type resumeFailedMsg struct {
	seq int
	err *qsapi.APIError
}

type refsLoadedMsg struct {
	seq  int
	refs *qsapi.RefResult
}

type refsFailedMsg struct {
	seq int
	err *qsapi.APIError
}

type appendFinishedMsg struct {
	attempt int
	result  *qsapi.AppendResult
	err     *qsapi.APIError
}

func (m *Model) startTodayToday(resetSelection bool) tea.Cmd {
	m.today.seq = m.nextSeq()
	m.today.loading = true
	m.today.err = nil
	m.today.view = nil
	m.today.isToday = true
	m.today.day = ""
	if resetSelection {
		m.today.sel = 0
	}
	seq := m.today.seq
	token := m.readCred.Token()
	zone := m.zone
	include := m.includeRetro
	client := m.client
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
		defer cancel()
		view, apiErr := client.Today(ctx, token, zone, include)
		if apiErr != nil {
			return dayFailedMsg{seq: seq, err: apiErr}
		}
		return dayLoadedMsg{seq: seq, view: view}
	}
}

func (m *Model) startDay(day string, resetSelection bool) tea.Cmd {
	m.today.seq = m.nextSeq()
	m.today.loading = true
	m.today.err = nil
	m.today.view = nil
	m.today.isToday = false
	m.today.day = day
	if resetSelection {
		m.today.sel = 0
	}
	seq := m.today.seq
	token := m.readCred.Token()
	zone := m.zone
	include := m.includeRetro
	client := m.client
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
		defer cancel()
		view, apiErr := client.Day(ctx, token, day, zone, include)
		if apiErr != nil {
			return dayFailedMsg{seq: seq, err: apiErr}
		}
		return dayLoadedMsg{seq: seq, view: view}
	}
}

func (m *Model) startHorizon(resetSelection bool) tea.Cmd {
	m.horizon.seq = m.nextSeq()
	m.horizon.loading = true
	m.horizon.err = nil
	m.horizon.data = nil
	if resetSelection {
		m.horizon.sel = 0
	}
	seq := m.horizon.seq
	token := m.readCred.Token()
	lens := m.horizon.lens
	client := m.client
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
		defer cancel()
		data, apiErr := client.Horizon(ctx, token, lens)
		if apiErr != nil {
			return horizonFailedMsg{seq: seq, err: apiErr}
		}
		return horizonLoadedMsg{seq: seq, data: data}
	}
}

func (m *Model) startResume(resetSelection bool) tea.Cmd {
	m.resume.seq = m.nextSeq()
	m.resume.loading = true
	m.resume.loaded = false
	m.resume.err = nil
	if resetSelection {
		m.resume.sel = 0
	}
	seq := m.resume.seq
	token := m.readCred.Token()
	client := m.client
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
		defer cancel()
		logs, apiErr := client.Logs(ctx, token)
		if apiErr != nil {
			return resumeFailedMsg{seq: seq, err: apiErr}
		}
		return resumeLoadedMsg{seq: seq, logs: logs}
	}
}

// reloadActiveView starts a fresh request for the active view, preserving or
// resetting row selection according to resetSelection.
func (m *Model) reloadActiveView(resetSelection bool) tea.Cmd {
	switch m.active {
	case viewToday:
		return m.reloadTodayContext(resetSelection)
	case viewHorizon:
		return m.startHorizon(resetSelection)
	case viewResume:
		return m.startResume(resetSelection)
	default:
		return nil
	}
}

// reloadTodayContext reloads /q/today when the last request targeted today,
// otherwise the selected /q/day/:day.
func (m *Model) reloadTodayContext(resetSelection bool) tea.Cmd {
	if m.today.isToday || m.today.day == "" {
		return m.startTodayToday(resetSelection)
	}
	return m.startDay(m.today.day, resetSelection)
}
