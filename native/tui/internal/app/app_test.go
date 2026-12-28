package app

import (
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

func TestInitialLoadPopulatesToday(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 120, Height: 32})
	cmd := initAndLoad(t, m)
	if cmd != nil {
		t.Fatal("initial load should not schedule another command")
	}
	if m.overlay != overlayNone || m.today.loading || m.today.err != nil || m.today.view == nil {
		t.Fatalf("state after load = %+v", m.today)
	}
	if len(fc.todayCalls) != 1 {
		t.Fatalf("today calls = %d", len(fc.todayCalls))
	}
	call := fc.todayCalls[0]
	if call.token != "read-env-token" || call.tz != "Asia/Seoul" || !call.includeRetro {
		t.Fatalf("today request = %+v", call)
	}
	if fc.appendToken != nil {
		t.Fatal("read request used an append token")
	}
	view := m.View()
	for _, want := range []string{"Entries (2)", "Checkpoints (1)", "Retroactive (1)", "장 시작 전 정리", "12장 정리", "Today"} {
		if !strings.Contains(view, want) {
			t.Errorf("view missing %q:\n%s", want, view)
		}
	}
	assertScreenSize(t, view, 120, 32)
}

func TestTodayEmptyAndErrorStatesAreDistinct(t *testing.T) {
	t.Parallel()
	t.Run("loading", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: sampleDayView()}
		m := newTestModel(fc)
		cmd := m.Init()
		if cmd == nil {
			t.Fatal("Init returned nil")
		}
		view := m.View()
		if !strings.Contains(view, "Loading Today") {
			t.Fatalf("loading view:\n%s", view)
		}
	})
	t.Run("empty", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: &qsapi.DayView{Day: "2026-12-27", ZoneID: "Asia/Seoul"}}
		m := newTestModel(fc)
		initAndLoad(t, m)
		view := m.View()
		if !strings.Contains(view, "No logs recorded") || !strings.Contains(view, "does not establish") {
			t.Fatalf("empty view:\n%s", view)
		}
	})
	t.Run("error", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayErr: authError("read", "missing-token", 401)}
		m := newTestModel(fc)
		initAndLoad(t, m)
		view := m.View()
		if !strings.Contains(view, "401 Unauthorized (read credential)") || !strings.Contains(view, "QS_READ_TOKEN") {
			t.Fatalf("auth error view:\n%s", view)
		}
		assertNoSecret(t, view, "read-env-token", "append-env-token")
	})
}

func TestDayNavigationAndStaleResponses(t *testing.T) {
	t.Parallel()
	v28 := *sampleDayView()
	v28.Day = "2026-12-28"
	v29 := *sampleDayView()
	v29.Day = "2026-12-29"
	fc := &fakeClient{
		todayView: sampleDayView(),
		dayViews: map[string]*qsapi.DayView{
			"2026-12-28": &v28,
			"2026-12-29": &v29,
		},
	}
	m := newTestModel(fc)
	initAndLoad(t, m)

	first := tap(m, press("]"))
	if first == nil {
		t.Fatal("day navigation returned nil")
	}
	if !m.today.loading || m.today.day != "2026-12-28" || m.today.isToday {
		t.Fatalf("loading state = %+v", m.today)
	}
	second := tap(m, press("]"))
	if second == nil {
		t.Fatal("second day navigation returned nil")
	}
	if m.today.day != "2026-12-29" {
		t.Fatalf("second target = %q", m.today.day)
	}
	// The first response is now stale and must be ignored.
	msg := runCmd(t, first)
	tap(m, msg)
	if !m.today.loading || m.today.day != "2026-12-29" || m.today.view != nil {
		t.Fatalf("stale response overrode current request: %+v", m.today)
	}
	msg = runCmd(t, second)
	tap(m, msg)
	if m.today.loading || m.today.day != "2026-12-29" || m.today.view == nil {
		t.Fatalf("second response not applied: %+v", m.today)
	}
	if len(fc.dayCalls) != 2 || fc.dayCalls[0].day != "2026-12-28" || fc.dayCalls[1].day != "2026-12-29" {
		t.Fatalf("day calls = %+v", fc.dayCalls)
	}
	for _, call := range fc.dayCalls {
		if call.token != "read-env-token" || call.tz != "Asia/Seoul" || !call.includeRetro {
			t.Fatalf("day request = %+v", call)
		}
	}
	// t returns to /q/today.
	todayCmd := tap(m, press("t"))
	if todayCmd == nil {
		t.Fatal("t returned nil")
	}
	runCmd(t, todayCmd)
	if len(fc.todayCalls) != 2 {
		t.Fatalf("today calls = %d", len(fc.todayCalls))
	}
	// i toggles include-retroactive and reloads the current context.
	toggle := tap(m, press("i"))
	if toggle == nil || m.includeRetro {
		t.Fatalf("toggle returned %v includeRetro=%v", toggle, m.includeRetro)
	}
	runCmd(t, toggle)
	if got := fc.todayCalls[len(fc.todayCalls)-1]; got.includeRetro {
		t.Fatalf("toggle request = %+v", got)
	}
}

func TestCaptureComposerKeepsTypedShortcuts(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	if m.active != viewToday {
		t.Fatalf("active = %v", m.active)
	}
	tap(m, press("c"))
	if m.overlay != overlayCapture || m.capture.phase != captureEditing {
		t.Fatalf("capture overlay not open: overlay=%v phase=%v", m.overlay, m.capture.phase)
	}
	typed := "cthrs?jk[]"
	for _, r := range typed {
		tap(m, press(string(r)))
	}
	if got := m.capture.input.Value(); got != typed {
		t.Fatalf("textarea value = %q, want %q", got, typed)
	}
	if m.active != viewToday || m.overlay != overlayCapture {
		t.Fatalf("typed shortcuts changed navigation: active=%v overlay=%v", m.active, m.overlay)
	}
	if len(fc.todayCalls) != 1 || len(fc.horizonCalls) != 0 || fc.logsCalls != 0 {
		t.Fatalf("typed keys caused requests: today=%d horizon=%d logs=%d", len(fc.todayCalls), len(fc.horizonCalls), fc.logsCalls)
	}
	// Esc cancels the composer without leaving the Today view.
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone || m.active != viewToday {
		t.Fatalf("after Esc active=%v overlay=%v", m.active, m.overlay)
	}
	if m.capture.input.Value() != "" {
		t.Fatalf("cancelled draft retained: %q", m.capture.input.Value())
	}
	// Help is modal too.
	tap(m, press("?"))
	if m.overlay != overlayHelp {
		t.Fatalf("help not open: %v", m.overlay)
	}
	tap(m, press("c"))
	if m.overlay != overlayHelp {
		t.Fatalf("c while help open changed overlay to %v", m.overlay)
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone {
		t.Fatalf("help did not close: %v", m.overlay)
	}
}

func TestCtrlCQuitsEverywhere(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)

	checkQuit := func(stage string) {
		t.Helper()
		cmd := tap(m, tea.KeyMsg{Type: tea.KeyCtrlC})
		if cmd == nil {
			t.Fatalf("%s: nil quit command", stage)
		}
		msg := cmd()
		if _, ok := msg.(tea.QuitMsg); !ok {
			t.Fatalf("%s: command returned %T, want tea.QuitMsg", stage, msg)
		}
	}
	checkQuit("base view")
	tap(m, press("c"))
	tap(m, press("x"))
	if cmd := tap(m, tea.KeyMsg{Type: tea.KeyCtrlC}); cmd != nil {
		t.Fatal("capture: first Ctrl+C quit while a draft was in memory")
	}
	if !strings.Contains(m.status.text, "Unsaved capture draft") {
		t.Fatalf("capture: quit warning = %q", m.status.text)
	}
	checkQuit("capture after confirmation")
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	tap(m, press("s"))
	checkQuit("settings")
}

func TestSelectingTodaySourceChangesBody(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 120, Height: 32})
	initAndLoad(t, m)
	first := m.View()
	if !strings.Contains(first, "장 시작 전 정리") {
		t.Fatalf("first selection missing:\n%s", first)
	}
	tap(m, press("j"))
	second := m.View()
	if m.today.sel != 1 {
		t.Fatalf("selection = %d", m.today.sel)
	}
	if !strings.Contains(second, "긴 본문") {
		t.Fatalf("second selection missing:\n%s", second)
	}
	if strings.Contains(second, "장 시작 전 정리\n둘째 줄") {
		t.Fatalf("stale body still present:\n%s", second)
	}
	// Enter opens the source log detail overlay.
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if cmd != nil {
		t.Fatal("log detail unexpectedly scheduled a command")
	}
	if m.overlay != overlayDetail || m.detail.kind != detailLog {
		t.Fatalf("detail overlay = %v kind=%v", m.overlay, m.detail.kind)
	}
	detailView := m.View()
	if !strings.Contains(detailView, "Log ID: 0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e02") || !strings.Contains(detailView, "긴 본문") {
		t.Fatalf("detail view:\n%s", detailView)
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone {
		t.Fatal("detail did not close")
	}
}

func TestWindowResizeChangesLayout(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 60, Height: 20})
	initAndLoad(t, m)
	if m.geom.Mode != layout.ModeCompact {
		t.Fatalf("mode = %v", m.geom.Mode)
	}
	small := m.View()
	assertScreenSize(t, small, 60, 20)
	tap(m, tea.WindowSizeMsg{Width: 160, Height: 40})
	if m.geom.Mode != layout.ModeExpanded {
		t.Fatalf("mode = %v", m.geom.Mode)
	}
	large := m.View()
	assertScreenSize(t, large, 160, 40)
	if strings.Count(large, "\n")+1 != 40 {
		t.Fatalf("large view height = %d", strings.Count(large, "\n")+1)
	}
}

func TestSettingsTokenIsMaskedAndAppliedInMemory(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("s"))
	if m.overlay != overlaySettings {
		t.Fatalf("settings not open: %v", m.overlay)
	}
	view := m.View()
	if !strings.Contains(view, "Tokens stay in memory only") {
		t.Fatalf("settings view missing note:\n%s", view)
	}
	assertNoSecret(t, view, "read-env-token", "append-env-token")
	tap(m, tea.KeyMsg{Type: tea.KeyTab})
	if m.settings.focus != settingsReadToken {
		t.Fatalf("focus = %v", m.settings.focus)
	}
	secret := "MEMORY_READ_SECRET"
	for _, r := range secret {
		tap(m, press(string(r)))
	}
	if got := m.settings.fields[settingsReadToken].Value(); got != secret {
		t.Fatalf("token field = %q", got)
	}
	if m.active != viewToday || m.overlay != overlaySettings {
		t.Fatalf("typing in settings navigated: active=%v overlay=%v", m.active, m.overlay)
	}
	assertNoSecret(t, m.View(), secret)
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil {
		t.Fatal("saving settings did not schedule a reload")
	}
	if m.overlay != overlayNone {
		t.Fatalf("overlay after save = %v", m.overlay)
	}
	if m.readCred.Token() != secret || m.readCred.Source() != "memory (not persisted)" {
		t.Fatalf("credential = %q source %q", m.readCred.Token(), m.readCred.Source())
	}
	if m.appendCred.Token() != "append-env-token" {
		t.Fatalf("append credential changed: %q", m.appendCred.Token())
	}
	assertNoSecret(t, m.View(), secret)

	// Ctrl+X clears memory overrides so environment fallback applies again.
	tap(m, press("s"))
	if m.overlay != overlaySettings {
		t.Fatal("settings did not reopen")
	}
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlX})
	if m.overlay != overlaySettings {
		t.Fatalf("Ctrl+X should keep settings open, overlay=%v", m.overlay)
	}
	if m.readCred.Token() != "read-env-token" || m.readCred.Source() != "env QS_READ_TOKEN" {
		t.Fatalf("memory clear did not fall back: %q %q", m.readCred.Token(), m.readCred.Source())
	}
	if m.appendCred.Token() != "append-env-token" {
		t.Fatalf("append credential = %q", m.appendCred.Token())
	}
}

func TestSettingsRejectsInvalidZone(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("s"))
	m.settings.fields[settingsZone].SetValue("Not/AZone")
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if cmd != nil {
		t.Fatal("invalid zone scheduled a reload")
	}
	if m.overlay != overlaySettings || !strings.Contains(m.settings.errText, "Invalid IANA time zone") {
		t.Fatalf("error state = overlay %v err %q", m.overlay, m.settings.errText)
	}
	if !strings.Contains(m.View(), "Invalid IANA time zone") {
		t.Fatal("validation error not shown")
	}
	if m.zone != "Asia/Seoul" {
		t.Fatalf("zone changed to %q", m.zone)
	}
}

func TestTodayPreservesOriginalLogTimezone(t *testing.T) {
	t.Parallel()
	log := sampleLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e41", time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC), "뉴욕에서 기록함")
	log.TZ = "America/New_York"
	log.Day = "2026-12-26"
	view := &qsapi.DayView{
		Day:         "2026-12-27",
		ZoneID:      "Asia/Seoul",
		Retroactive: []qsapi.LogEntry{log},
	}
	fc := &fakeClient{todayView: view}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	screen := m.View()
	if !strings.Contains(screen, "Retroactive | 21:00 America/New_York") {
		t.Fatalf("original log timezone not preserved in body:\n%s", screen)
	}
	if !strings.Contains(screen, "RT 21:00") {
		t.Fatalf("list used the wrong timezone:\n%s", screen)
	}
	if !strings.Contains(m.renderContext(), "Asia/Seoul") {
		t.Fatalf("view context lost the query zone: %s", m.renderContext())
	}
}
