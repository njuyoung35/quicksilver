// Package app implements the Bubble Tea application for qs-tui. It presents
// server results and never recreates planning decisions.
package app

import (
	"context"
	"time"

	"github.com/charmbracelet/bubbles/textarea"
	"github.com/charmbracelet/bubbles/textinput"
	"github.com/charmbracelet/bubbles/viewport"
	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/resume"
	"github.com/njuyoung35/quicksilver/native/tui/internal/uuid7"
)

// DataSource is the subset of the Quicksilver HTTP API used by the TUI. The
// concrete implementation is *qsapi.Client. Tests substitute a fake.
type DataSource interface {
	Today(ctx context.Context, readToken, tz string, includeRetro bool) (*qsapi.DayView, *qsapi.APIError)
	Day(ctx context.Context, readToken, day, tz string, includeRetro bool) (*qsapi.DayView, *qsapi.APIError)
	Logs(ctx context.Context, readToken string) ([]qsapi.LogEntry, *qsapi.APIError)
	Horizon(ctx context.Context, readToken, lens string) (*qsapi.Horizon, *qsapi.APIError)
	Refs(ctx context.Context, readToken, id string) (*qsapi.RefResult, *qsapi.APIError)
	AppendLog(ctx context.Context, appendToken string, payload []byte) (*qsapi.AppendResult, *qsapi.APIError)
}

type viewID int

const (
	viewToday viewID = iota
	viewHorizon
	viewResume
)

func (v viewID) String() string {
	switch v {
	case viewToday:
		return "Today"
	case viewHorizon:
		return "Horizon"
	case viewResume:
		return "Resume"
	default:
		return "?"
	}
}

type overlayID int

const (
	overlayNone overlayID = iota
	overlayCapture
	overlayHelp
	overlaySettings
	overlayDetail
)

type statusKind int

const (
	statusNone statusKind = iota
	statusInfo
	statusSuccess
	statusError
)

type statusMsg struct {
	kind statusKind
	text string
}

// Options configures a Model. Client must be non-nil.
type Options struct {
	Client             DataSource
	URL                string
	ConfigPath         string
	Zone               string
	IncludeRetroactive bool
	ReadCredential     Credential
	AppendCredential   Credential
	Now                func() time.Time
	NewID              func() (string, error)
	Color              bool
}

type todayState struct {
	seq     int
	loading bool
	err     *qsapi.APIError
	view    *qsapi.DayView
	isToday bool
	day     string
	sel     int
}

type horizonState struct {
	seq     int
	loading bool
	err     *qsapi.APIError
	data    *qsapi.Horizon
	lens    string
	sel     int
}

type resumeState struct {
	seq     int
	loading bool
	loaded  bool
	err     *qsapi.APIError
	proj    resume.Projection
	sel     int
}

type capturePhase int

const (
	captureEditing capturePhase = iota
	captureSending
	captureFailed
	captureSaved
)

type capturePayload struct {
	ID    string
	At    time.Time
	TZ    string
	Body  string
	Kind  string
	Bytes []byte
}

type captureState struct {
	phase          capturePhase
	input          textarea.Model
	payload        *capturePayload
	receipt        *qsapi.AppendResult
	receiptID      string
	err            *qsapi.APIError
	localErr       string
	attempt        int
	cancel         context.CancelFunc
	discardConfirm bool
}

type settingsField int

const (
	settingsZone settingsField = iota
	settingsReadToken
	settingsAppendToken
	settingsFieldCount
)

type settingsState struct {
	fields  [settingsFieldCount]textinput.Model
	focus   settingsField
	errText string
	notice  string
}

type detailKind int

const (
	detailLog detailKind = iota
	detailRefs
)

type detailState struct {
	kind     detailKind
	title    string
	log      *qsapi.LogEntry
	entityID string
	loading  bool
	err      *qsapi.APIError
	refs     *qsapi.RefResult
	seq      int
	vp       viewport.Model
}

// Model is the Bubble Tea model.
type Model struct {
	client       DataSource
	url          string
	version      string
	configPath   string
	zone         string
	includeRetro bool

	readCred   Credential
	appendCred Credential

	now   func() time.Time
	newID func() (string, error)

	width  int
	height int
	geom   layout.Geometry
	theme  Theme

	active  viewID
	overlay overlayID

	today    todayState
	horizon  horizonState
	resume   resumeState
	capture  captureState
	settings settingsState
	detail   detailState
	help     viewport.Model

	status      statusMsg
	seq         int
	quitConfirm bool
}

const requestTimeout = 20 * time.Second

// New builds the initial model. It does not start network requests; Init does.
func New(opts Options) *Model {
	now := opts.Now
	if now == nil {
		now = time.Now
	}
	newID := opts.NewID
	if newID == nil {
		newID = uuid7.New
	}
	zone := opts.Zone
	if zone == "" {
		zone = "UTC"
	}
	m := &Model{
		client:       opts.Client,
		url:          opts.URL,
		configPath:   opts.ConfigPath,
		zone:         zone,
		includeRetro: opts.IncludeRetroactive,
		readCred:     opts.ReadCredential,
		appendCred:   opts.AppendCredential,
		now:          now,
		newID:        newID,
		width:        80,
		height:       24,
		theme:        NewTheme(opts.Color),
		active:       viewToday,
		overlay:      overlayNone,
		horizon:      horizonState{lens: "work"},
	}
	m.geom = layout.Compute(m.width, m.height)
	m.capture.input = newCaptureTextarea()
	m.configureCaptureInput()
	return m
}

// Init starts the initial Today load.
func (m *Model) Init() tea.Cmd {
	return m.startTodayToday(true)
}

// nextSeq issues a request sequence number used to discard stale responses.
func (m *Model) nextSeq() int {
	m.seq++
	return m.seq
}

// setStatus records the single status line message.
func (m *Model) setStatus(kind statusKind, text string) {
	m.status = statusMsg{kind: kind, text: text}
}

// hasPendingCapture reports whether an unsent frozen payload is held in memory.
func (m *Model) hasPendingCapture() bool {
	return m.capture.payload != nil
}

// selectedSource returns the selected Today source, if any.
func (m *Model) selectedTodaySource() (daySource, bool) {
	if m.today.view == nil {
		return daySource{}, false
	}
	sources := todaySources(m.today.view)
	if m.today.sel < 0 || m.today.sel >= len(sources) {
		return daySource{}, false
	}
	return sources[m.today.sel], true
}

// selectedHorizonItem returns the selected Horizon item, if any.
func (m *Model) selectedHorizonItem() (qsapi.HorizonItem, bool) {
	if m.horizon.data == nil {
		return qsapi.HorizonItem{}, false
	}
	if m.horizon.sel < 0 || m.horizon.sel >= len(m.horizon.data.Items) {
		return qsapi.HorizonItem{}, false
	}
	return m.horizon.data.Items[m.horizon.sel], true
}

// selectedResumeNote returns the selected Resume note, if any.
func (m *Model) selectedResumeNote() (resume.Note, bool) {
	if m.resume.sel < 0 || m.resume.sel >= len(m.resume.proj.Notes) {
		return resume.Note{}, false
	}
	return m.resume.proj.Notes[m.resume.sel], true
}

func (m *Model) moveTodaySelection(delta int) {
	if m.today.view == nil {
		return
	}
	n := len(todaySources(m.today.view))
	if n == 0 {
		m.today.sel = 0
		return
	}
	m.today.sel = clampInt(m.today.sel+delta, 0, n-1)
}

func (m *Model) moveHorizonSelection(delta int) {
	if m.horizon.data == nil {
		return
	}
	n := len(m.horizon.data.Items)
	if n == 0 {
		m.horizon.sel = 0
		return
	}
	m.horizon.sel = clampInt(m.horizon.sel+delta, 0, n-1)
}

func (m *Model) moveResumeSelection(delta int) {
	n := len(m.resume.proj.Notes)
	if n == 0 {
		m.resume.sel = 0
		return
	}
	m.resume.sel = clampInt(m.resume.sel+delta, 0, n-1)
}

func clampInt(v, low, high int) int {
	if v < low {
		return low
	}
	if v > high {
		return high
	}
	return v
}
