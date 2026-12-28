package app

import (
	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/resume"
)

// Update implements tea.Model.
func (m *Model) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.WindowSizeMsg:
		m.resize(msg.Width, msg.Height)
		return m, nil
	case tea.KeyMsg:
		if msg.Type == tea.KeyCtrlC {
			if m.hasUnsentCapture() {
				if m.quitConfirm {
					m.quitConfirm = false
					return m, tea.Quit
				}
				m.quitConfirm = true
				m.setStatus(statusError, m.quitWithUnsentMessage())
				return m, nil
			}
			return m, tea.Quit
		}
		m.quitConfirm = false
		switch m.overlay {
		case overlayCapture:
			return m, m.handleCaptureKey(msg)
		case overlaySettings:
			return m, m.handleSettingsKey(msg)
		case overlayHelp:
			return m, m.handleHelpKey(msg)
		case overlayDetail:
			return m, m.handleDetailKey(msg)
		}
		return m, m.handleBaseKey(msg)
	case dayLoadedMsg:
		m.onDayLoaded(msg)
		return m, nil
	case dayFailedMsg:
		if msg.seq == m.today.seq {
			m.today.loading = false
			m.today.view = nil
			m.today.err = msg.err
		}
		return m, nil
	case horizonLoadedMsg:
		if msg.seq == m.horizon.seq {
			m.horizon.loading = false
			m.horizon.err = nil
			m.horizon.data = msg.data
			if msg.data != nil && len(msg.data.Items) > 0 {
				m.horizon.sel = clampInt(m.horizon.sel, 0, len(msg.data.Items)-1)
			} else {
				m.horizon.sel = 0
			}
		}
		return m, nil
	case horizonFailedMsg:
		if msg.seq == m.horizon.seq {
			m.horizon.loading = false
			m.horizon.data = nil
			m.horizon.err = msg.err
		}
		return m, nil
	case resumeLoadedMsg:
		if msg.seq == m.resume.seq {
			m.resume.loading = false
			m.resume.loaded = true
			m.resume.err = nil
			m.resume.proj = resume.Project(msg.logs)
			if len(m.resume.proj.Notes) > 0 {
				m.resume.sel = clampInt(m.resume.sel, 0, len(m.resume.proj.Notes)-1)
			} else {
				m.resume.sel = 0
			}
		}
		return m, nil
	case resumeFailedMsg:
		if msg.seq == m.resume.seq {
			m.resume.loading = false
			m.resume.loaded = false
			m.resume.err = msg.err
		}
		return m, nil
	case refsLoadedMsg:
		if m.overlay == overlayDetail && m.detail.kind == detailRefs && m.detail.seq == msg.seq {
			m.detail.loading = false
			m.detail.err = nil
			m.detail.refs = msg.refs
			m.refreshDetailContent()
		}
		return m, nil
	case refsFailedMsg:
		if m.overlay == overlayDetail && m.detail.kind == detailRefs && m.detail.seq == msg.seq {
			m.detail.loading = false
			m.detail.err = msg.err
			m.refreshDetailContent()
		}
		return m, nil
	case appendFinishedMsg:
		return m, m.onAppendFinished(msg)
	}
	return m, nil
}

func (m *Model) onDayLoaded(msg dayLoadedMsg) {
	if msg.seq != m.today.seq {
		return
	}
	m.today.loading = false
	m.today.err = nil
	m.today.view = msg.view
	if msg.view == nil {
		m.today.err = &qsapi.APIError{
			Kind: qsapi.KindProtocol, Role: qsapi.RoleRead, Method: "GET", Path: "/q/day",
			Status: 200, Message: "server returned an empty day view",
		}
	} else if !m.today.isToday && m.today.day != "" && msg.view.Day != m.today.day {
		m.today.err = &qsapi.APIError{
			Kind: qsapi.KindProtocol, Role: qsapi.RoleRead, Method: "GET", Path: "/q/day/" + m.today.day,
			Status: 200, Message: "server returned a different day",
		}
		m.today.view = nil
	}
	if m.today.view != nil {
		if n := len(todaySources(m.today.view)); n > 0 {
			m.today.sel = clampInt(m.today.sel, 0, n-1)
		} else {
			m.today.sel = 0
		}
	}
}

// resize recomputes geometry and keeps Bubble components in sync.
func (m *Model) resize(width, height int) {
	if width < 0 {
		width = 0
	}
	if height < 0 {
		height = 0
	}
	m.width = width
	m.height = height
	m.geom = layout.Compute(width, height)
	m.configureCaptureInput()
	switch m.overlay {
	case overlaySettings:
		m.configureSettingsFields()
	case overlayHelp:
		m.configureHelpViewport()
	case overlayDetail:
		m.refreshDetailContent()
	}
}
