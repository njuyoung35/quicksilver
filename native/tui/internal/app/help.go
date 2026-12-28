package app

import (
	"github.com/charmbracelet/bubbles/viewport"
	tea "github.com/charmbracelet/bubbletea"
)

func (m *Model) openHelp() tea.Cmd {
	m.overlay = overlayHelp
	width := m.geom.Width
	if width < 1 {
		width = 1
	}
	height := m.geom.ContentHeight
	if height < 1 {
		height = 1
	}
	m.help = viewport.New(width, height)
	m.help.SetContent(helpText(width))
	m.help.YOffset = 0
	return nil
}

func (m *Model) configureHelpViewport() {
	width := m.geom.Width
	if width < 1 {
		width = 1
	}
	height := m.geom.ContentHeight
	if height < 1 {
		height = 1
	}
	if m.help.Width != width || m.help.Height != height {
		m.help.Width = width
		m.help.Height = height
	}
	m.help.SetContent(helpText(width))
}

func (m *Model) handleHelpKey(msg tea.KeyMsg) tea.Cmd {
	if msg.Type == tea.KeyEsc || msg.String() == "?" || msg.String() == "q" {
		m.overlay = overlayNone
		return nil
	}
	m.help, _ = m.help.Update(msg)
	return nil
}

const helpIntro = `qs-tui help

Keys (normal views)
  c            Capture a new log
  t            Today / Timeline
  h            Horizon
  r            Resume
  s            Settings (timezone and in-memory credentials)
  ?            Help
  j / k        Move selection (Up / Down also work)
  Enter        Today/Resume: open source log detail
               Horizon: fetch /q/refs?id=<anchor UUID> and show refs
  [ / ]        Previous / next day in Today (Left / Right also work)
  i            Include or exclude retroactive-recorded logs in Today
  l            Cycle Horizon lens: work -> review -> all
  Ctrl+R       Reload the active view
  Esc          Clear status; in Capture or overlays: close or cancel
  Ctrl+C       Quit; confirms if a capture draft or unsent payload is in memory

Capture
  c opens the composer. Enter saves. Ctrl+J adds a line. Esc cancels.
  When you first press Enter, UUIDv7, at, tz and body are frozen and the
  exact EDN bytes are reused for every retry. A failed attempt keeps the
  body and the frozen payload in memory. Esc closes the overlay but keeps
  the unsent payload (the header shows unsent; c reopens it). Ctrl+N turns
  the failed draft into a new draft with a new UUID and timestamp. There
  is no offline spool.

Credentials
  QS_READ_TOKEN is used only for GET queries. QS_APPEND_TOKEN is used only
  for POST /cmd/log. QS_TOKEN is a shared fallback when the role-specific
  variable is unset. s can replace either token in memory; Ctrl+X clears
  both in-memory overrides. Tokens are never printed, written to disk, or
  included in errors.

Server and data
  QS_URL (default http://127.0.0.1:18081) and QS_TZ set the server and the
  IANA zone used by /q/today and /q/day/:day. Flags: --url, --tz, --config.
  QS_CONFIG or the XDG quicksilver/config.edn file is read only for :url
  and :tz; token keys in it are ignored. The TUI displays server results
  for /q/today, /q/day/:day, /q/horizon, /q/logs and /q/refs?id=UUID. It
  does not reproduce planning decisions, infer completion, or compare
  expected and actual effort. Resume shows only logs whose :log/props
  contain an explicit :planning/resume value; :planning/spent-min and
  :planning/outcome are shown only when present. Other explicit
  :planning/* props (for example a target or evidence) are shown verbatim.

Layout and limits
  Breakpoints: <80 cols compact, 80-119 single column, 120-159 list 28
  cells + body, >=160 expanded. Hangul and other wide characters count
  as two cells. Unverified: real SSH sessions, actual devices, IME
  composition, and right-to-left scripts.
`

func helpText(width int) string {
	return wrapText(helpIntro, width)
}
