package app

import (
	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

// handleBaseKey processes keys in the normal Today/Horizon/Resume views. A
// focused text field never reaches this function, so j/k/c/t/? are safe while
// composing.
func (m *Model) handleBaseKey(msg tea.KeyMsg) tea.Cmd {
	switch msg.Type {
	case tea.KeyEnter:
		if msg.Alt {
			return nil
		}
		switch m.active {
		case viewToday:
			if src, ok := m.selectedTodaySource(); ok {
				return m.openLogDetail(src.log)
			}
		case viewResume:
			if note, ok := m.selectedResumeNote(); ok {
				return m.openLogDetail(note.Log)
			}
		case viewHorizon:
			if item, ok := m.selectedHorizonItem(); ok {
				return m.openRefsDetail(item)
			}
		}
		return nil
	case tea.KeyEsc:
		m.status = statusMsg{}
		return nil
	case tea.KeyCtrlR:
		return m.reloadActiveView(false)
	case tea.KeyUp:
		m.moveSelection(-1)
		return nil
	case tea.KeyDown:
		m.moveSelection(1)
		return nil
	case tea.KeyLeft:
		if m.active == viewToday {
			return m.navigateDay(-1)
		}
		return nil
	case tea.KeyRight:
		if m.active == viewToday {
			return m.navigateDay(1)
		}
		return nil
	}
	switch msg.String() {
	case "c":
		return m.openCapture()
	case "t":
		m.active = viewToday
		m.status = statusMsg{}
		return m.startTodayToday(true)
	case "h":
		m.active = viewHorizon
		m.status = statusMsg{}
		return m.startHorizon(true)
	case "r":
		m.active = viewResume
		m.status = statusMsg{}
		return m.startResume(true)
	case "s":
		return m.openSettings()
	case "?":
		return m.openHelp()
	case "j":
		m.moveSelection(1)
	case "k":
		m.moveSelection(-1)
	case "[":
		if m.active == viewToday {
			return m.navigateDay(-1)
		}
	case "]":
		if m.active == viewToday {
			return m.navigateDay(1)
		}
	case "i":
		if m.active == viewToday {
			m.includeRetro = !m.includeRetro
			m.status = statusMsg{}
			return m.reloadTodayContext(true)
		}
	case "l":
		if m.active == viewHorizon {
			m.cycleLens()
			m.status = statusMsg{}
			return m.startHorizon(true)
		}
	}
	return nil
}

func (m *Model) moveSelection(delta int) {
	switch m.active {
	case viewToday:
		m.moveTodaySelection(delta)
	case viewHorizon:
		m.moveHorizonSelection(delta)
	case viewResume:
		m.moveResumeSelection(delta)
	}
}

func (m *Model) cycleLens() {
	switch m.horizon.lens {
	case "work":
		m.horizon.lens = "review"
	case "review":
		m.horizon.lens = "all"
	default:
		m.horizon.lens = "work"
	}
}

func (m *Model) navigateDay(delta int) tea.Cmd {
	day := m.todayCurrentDay()
	next, err := tz.ShiftDay(day, m.zone, delta)
	if err != nil {
		m.setStatus(statusError, "Cannot change day: "+sanitize.SingleLine(err.Error()))
		return nil
	}
	m.status = statusMsg{}
	return m.startDay(next, true)
}

func (m *Model) todayCurrentDay() string {
	if m.today.view != nil {
		return m.today.view.Day
	}
	if m.today.day != "" {
		return m.today.day
	}
	return tz.Today(m.now(), m.zone)
}
