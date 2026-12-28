package app

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/textw"
)

var testNow = time.Date(2026, 12, 27, 2, 34, 29, 123456789, time.UTC)

const testID = "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"

type dayCall struct {
	day          string
	tz           string
	includeRetro bool
	token        string
}

type todayCall struct {
	tz           string
	includeRetro bool
	token        string
}

type appendReply struct {
	result *qsapi.AppendResult
	err    *qsapi.APIError
}

type fakeClient struct {
	todayView *qsapi.DayView
	todayErr  *qsapi.APIError
	dayViews  map[string]*qsapi.DayView
	dayErr    *qsapi.APIError
	logs      []qsapi.LogEntry
	logsErr   *qsapi.APIError

	horizonData *qsapi.Horizon
	horizonErr  *qsapi.APIError
	refs        *qsapi.RefResult
	refsErr     *qsapi.APIError

	appendQueue []appendReply
	appendCalls [][]byte
	appendToken []string

	todayCalls    []todayCall
	dayCalls      []dayCall
	logsCalls     int
	logsTokens    []string
	horizonCalls  []string
	horizonTokens []string
	refsCalls     []string
	refsTokens    []string
}

func (f *fakeClient) Today(ctx context.Context, readToken, tz string, includeRetro bool) (*qsapi.DayView, *qsapi.APIError) {
	f.todayCalls = append(f.todayCalls, todayCall{tz: tz, includeRetro: includeRetro, token: readToken})
	if f.todayErr != nil {
		return nil, f.todayErr
	}
	if f.todayView == nil {
		return nil, &qsapi.APIError{Kind: qsapi.KindProtocol, Role: qsapi.RoleRead, Method: "GET", Path: "/q/today", Status: 200, Message: "test client has no today view"}
	}
	return f.todayView, nil
}

func (f *fakeClient) Day(ctx context.Context, readToken, day, tz string, includeRetro bool) (*qsapi.DayView, *qsapi.APIError) {
	f.dayCalls = append(f.dayCalls, dayCall{day: day, tz: tz, includeRetro: includeRetro, token: readToken})
	if f.dayErr != nil {
		return nil, f.dayErr
	}
	if view, ok := f.dayViews[day]; ok {
		return view, nil
	}
	return nil, &qsapi.APIError{Kind: qsapi.KindNotFound, Role: qsapi.RoleRead, Method: "GET", Path: "/q/day/" + day, Status: 404, Message: "test day not found"}
}

func (f *fakeClient) Logs(ctx context.Context, readToken string) ([]qsapi.LogEntry, *qsapi.APIError) {
	f.logsCalls++
	f.logsTokens = append(f.logsTokens, readToken)
	if f.logsErr != nil {
		return nil, f.logsErr
	}
	return f.logs, nil
}

func (f *fakeClient) Horizon(ctx context.Context, readToken, lens string) (*qsapi.Horizon, *qsapi.APIError) {
	f.horizonCalls = append(f.horizonCalls, lens)
	f.horizonTokens = append(f.horizonTokens, readToken)
	if f.horizonErr != nil {
		return nil, f.horizonErr
	}
	if f.horizonData == nil {
		return nil, &qsapi.APIError{Kind: qsapi.KindProtocol, Role: qsapi.RoleRead, Method: "GET", Path: "/q/horizon", Status: 200, Message: "test client has no horizon data"}
	}
	return f.horizonData, nil
}

func (f *fakeClient) Refs(ctx context.Context, readToken, id string) (*qsapi.RefResult, *qsapi.APIError) {
	f.refsCalls = append(f.refsCalls, id)
	f.refsTokens = append(f.refsTokens, readToken)
	if f.refsErr != nil {
		return nil, f.refsErr
	}
	if f.refs == nil {
		return nil, &qsapi.APIError{Kind: qsapi.KindProtocol, Role: qsapi.RoleRead, Method: "GET", Path: "/q/refs", Status: 200, Message: "test client has no refs"}
	}
	return f.refs, nil
}

func (f *fakeClient) AppendLog(ctx context.Context, appendToken string, payload []byte) (*qsapi.AppendResult, *qsapi.APIError) {
	f.appendToken = append(f.appendToken, appendToken)
	copied := append([]byte(nil), payload...)
	f.appendCalls = append(f.appendCalls, copied)
	if len(f.appendQueue) == 0 {
		return nil, &qsapi.APIError{Kind: qsapi.KindProtocol, Role: qsapi.RoleAppend, Method: "POST", Path: "/cmd/log", Message: "test client has no append reply"}
	}
	reply := f.appendQueue[0]
	f.appendQueue = f.appendQueue[1:]
	return reply.result, reply.err
}

func newTestModel(client DataSource) *Model {
	return New(Options{
		Client:             client,
		URL:                "http://127.0.0.1:18081",
		ConfigPath:         "/tmp/qs-config.edn",
		Zone:               "Asia/Seoul",
		IncludeRetroactive: true,
		ReadCredential:     NewCredential("read-env-token", "QS_READ_TOKEN", "", "QS_TOKEN"),
		AppendCredential:   NewCredential("append-env-token", "QS_APPEND_TOKEN", "", "QS_TOKEN"),
		Now:                func() time.Time { return testNow },
		NewID:              func() (string, error) { return testID, nil },
		Color:              false,
	})
}

// mustProps parses a static test fixture. Invalid fixture EDN panics so a
// broken fixture fails the whole test run loudly.
func mustProps(src string) edn.Map {
	v, err := edn.Parse(src)
	if err != nil {
		panic("bad props fixture: " + err.Error())
	}
	m, ok := v.(edn.Map)
	if !ok {
		panic("props fixture is not a map")
	}
	return m
}

func runCmd(t *testing.T, cmd tea.Cmd) tea.Msg {
	t.Helper()
	if cmd == nil {
		t.Fatal("expected a command, got nil")
	}
	return cmd()
}

func initAndLoad(t *testing.T, m *Model) tea.Cmd {
	t.Helper()
	cmd := m.Init()
	msg := runCmd(t, cmd)
	_, next := m.Update(msg)
	return next
}

func press(s string) tea.KeyMsg {
	return tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(s)}
}

func pressPaste(s string) tea.KeyMsg {
	return tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune(s), Paste: true}
}

func sampleLog(id string, at time.Time, body string) qsapi.LogEntry {
	return qsapi.LogEntry{
		ID:     id,
		At:     at,
		SysAt:  at.Add(time.Minute),
		HasSys: true,
		TZ:     "Asia/Seoul",
		Day:    at.In(time.FixedZone("KST", 9*60*60)).Format("2006-01-02"),
		Kind:   "entry",
		Body:   body,
	}
}

func sampleDayView() *qsapi.DayView {
	entry1 := sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e01", time.Date(2026, 12, 27, 0, 30, 0, 0, time.UTC), "장 시작 전 정리\n둘째 줄")
	entry1.Props = mustProps(`{:tui/example "expanded-only detail"}`)
	entry2 := sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e02", time.Date(2026, 12, 27, 5, 0, 0, 0, time.UTC), "긴 본문: 한글 폭과 줄바꿈을 확인하는 두 번째 기록입니다")
	entry2.Tags = []string{"work"}
	checkpoint := sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e03", time.Date(2026, 12, 27, 6, 0, 0, 0, time.UTC), "오후 점검")
	checkpoint.Kind = "checkpoint"
	retro := sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e04", time.Date(2026, 12, 26, 15, 0, 0, 0, time.UTC), "소급 기록")
	retro.Day = "2026-12-26"
	return &qsapi.DayView{
		Day:         "2026-12-27",
		ZoneID:      "Asia/Seoul",
		Focus:       "12장 정리",
		HasFocus:    true,
		Entries:     []qsapi.LogEntry{entry1, entry2},
		Checkpoints: []qsapi.LogEntry{checkpoint},
		Retroactive: []qsapi.LogEntry{retro},
		TXID:        42,
		HasTXID:     true,
	}
}

func sampleHorizon() *qsapi.Horizon {
	raw1 := mustProps(`{:entity/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10" :ttt/state :active :tier :focus :rank 1 :idle-days 1 :age-days 7 :due-in-days 12.5 :flags #{:cooling :zombie} :facts/display-sign "@work" :facts/mention-count-30d 3 :facts/tags #{:work}}`)
	item1 := qsapi.HorizonItem{
		EntityID:    "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10",
		DisplaySign: "@work",
		Tier:        "focus",
		State:       "active",
		Rule:        "rule/effort",
		Flags:       []string{"cooling", "zombie"},
		IdleDays:    1,
		HasIdle:     true,
		AgeDays:     7,
		HasAge:      true,
		DueInDays:   12.5,
		HasDue:      true,
		Raw:         raw1,
	}
	item2 := qsapi.HorizonItem{
		EntityID:    "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e11",
		DisplaySign: "@study",
		Tier:        "surface",
		State:       "inbox",
		Rule:        "rule/manual",
		Flags:       []string{"needs-triage"},
		Raw:         mustProps(`{:entity/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e11" :ttt/state :inbox :tier :surface :facts/display-sign "@study"}`),
	}
	return &qsapi.Horizon{
		Lens:    qsapi.LensInfo{ID: "lens/work", Desc: "작업 시야"},
		AsOf:    time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC),
		HasAsOf: true,
		Summary: mustProps(`{:total 2 :visible 2 :focus-wip 1 :wip-max 3 :wip-overflow? false}`),
		Items:   []qsapi.HorizonItem{item1, item2},
	}
}

func sampleResumeLogs() []qsapi.LogEntry {
	makeNote := func(id string, at time.Time, body string, props edn.Map) qsapi.LogEntry {
		l := sampleLog(id, at, body)
		l.Props = props
		return l
	}
	return []qsapi.LogEntry{
		makeNote("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e21", time.Date(2026, 12, 27, 1, 0, 0, 0, time.UTC), "본문 1", nil),
		makeNote("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e22", time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC), "완료만 있음",
			mustProps(`{:planning/outcome :done :planning/spent-min 30}`)),
		makeNote("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e23", time.Date(2026, 12, 27, 3, 0, 0, 0, time.UTC), "재개 메모의 출처 본문",
			mustProps(`{:planning/resume "12장부터 계속" :planning/spent-min 35 :planning/outcome :partial :planning/target #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10" :planning/evidence "p. 120"}`)),
	}
}

func sampleRefs() *qsapi.RefResult {
	return &qsapi.RefResult{
		Resolution: mustProps(`{:status :resolved :via :active :anchor {:anchor/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10"}}`),
		Keys:       []edn.Value{"code:WORK"},
		Logs:       []qsapi.LogEntry{sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e31", time.Date(2026, 12, 27, 2, 30, 0, 0, time.UTC), "앵커를 언급한 근거 기록")},
		Count:      1,
		HasCount:   true,
	}
}

func authError(role qsapi.Role, reason string, status int) *qsapi.APIError {
	k := qsapi.KindUnauthorized
	if status == 403 {
		k = qsapi.KindForbidden
	}
	return &qsapi.APIError{
		Kind:         k,
		Role:         role,
		Method:       "GET",
		Path:         "/q/today",
		Status:       status,
		Code:         "qs/unauthorized",
		Message:      "unauthorized",
		Reason:       reason,
		RequiredRole: "read",
		CurrentRole:  "append",
	}
}

func connectionError() *qsapi.APIError {
	return &qsapi.APIError{
		Kind:    qsapi.KindConnection,
		Role:    qsapi.RoleRead,
		Method:  "GET",
		Path:    "/q/today",
		Message: "connection failed: dial tcp 127.0.0.1:18081: connect: connection refused",
		Err:     errors.New("dial tcp: connection refused"),
	}
}

func tap(m *Model, msg tea.Msg) tea.Cmd {
	_, cmd := m.Update(msg)
	return cmd
}

func assertScreenSize(t *testing.T, view string, width, height int) {
	t.Helper()
	lines := strings.Split(view, "\n")
	if len(lines) != height {
		t.Fatalf("view has %d lines, want %d", len(lines), height)
	}
	for i, line := range lines {
		if w := textw.LineWidth(line); w > width {
			t.Fatalf("line %d width = %d > %d: %q", i+1, w, width, line)
		}
	}
}

func assertNoSecret(t *testing.T, view string, secrets ...string) {
	t.Helper()
	for _, secret := range secrets {
		if strings.Contains(view, secret) {
			t.Fatalf("view leaked credential %q", secret)
		}
	}
}
