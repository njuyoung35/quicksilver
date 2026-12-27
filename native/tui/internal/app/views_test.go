package app

import (
	"strings"
	"testing"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

func TestHorizonLensesSelectionAndAnchorRefs(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView(), horizonData: sampleHorizon(), refs: sampleRefs()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 120, Height: 32})
	initAndLoad(t, m)

	cmd := tap(m, press("h"))
	if m.active != viewHorizon || cmd == nil {
		t.Fatalf("h did not start Horizon load: active=%v cmd=%v", m.active, cmd)
	}
	tap(m, runCmd(t, cmd))
	if m.horizon.loading || m.horizon.data == nil {
		t.Fatalf("horizon state = %+v", m.horizon)
	}
	view := m.View()
	for _, want := range []string{"Tier: focus", "Rank: 1", "Sign: @work", "State: :active | Rule: :rule/effort", "Flags: cooling, zombie", "Mentions (30d): 3", "Enter: load anchor references"} {
		if !strings.Contains(view, want) {
			t.Errorf("horizon view missing %q:\n%s", want, view)
		}
	}
	assertScreenSize(t, view, 120, 32)
	// Selection changes the body.
	tap(m, press("j"))
	second := m.View()
	if m.horizon.sel != 1 || !strings.Contains(second, "Tier: surface") || !strings.Contains(second, "Sign: @study") {
		t.Fatalf("selection did not change horizon body:\n%s", second)
	}
	tap(m, press("k"))
	if m.horizon.sel != 0 {
		t.Fatalf("selection = %d", m.horizon.sel)
	}

	// Every lens is reachable in order.
	lenses := []struct{ key, lens, desc string }{
		{"review", "review", "검토 시야"},
		{"all", "all", "전체 시야"},
		{"work", "work", "작업 시야"},
	}
	for i, tc := range lenses {
		next := tap(m, press("l"))
		if next == nil {
			t.Fatalf("lens cycle %d returned nil", i)
		}
		if m.horizon.lens != tc.key {
			t.Fatalf("lens after cycle %d = %q, want %q", i, m.horizon.lens, tc.key)
		}
		fc.horizonData.Lens = qsapi.LensInfo{ID: "lens/" + tc.key, Desc: tc.desc}
		tap(m, runCmd(t, next))
	}
	if got := strings.Join(fc.horizonCalls, ","); got != "work,review,all,work" {
		t.Fatalf("horizon calls = %s", got)
	}

	// Enter fetches /q/refs for the selected anchor and opens the overlay.
	if len(fc.refsCalls) != 0 {
		t.Fatalf("refs fetched before Enter: %v", fc.refsCalls)
	}
	refsCmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if refsCmd == nil || m.overlay != overlayDetail || m.detail.kind != detailRefs {
		t.Fatalf("refs overlay state: cmd=%v overlay=%v kind=%v", refsCmd, m.overlay, m.detail.kind)
	}
	if !strings.Contains(m.View(), "Loading references for anchor") {
		t.Fatalf("refs loading state missing:\n%s", m.View())
	}
	tap(m, runCmd(t, refsCmd))
	if m.detail.loading || m.detail.refs == nil {
		t.Fatalf("detail state = %+v", m.detail)
	}
	if len(fc.refsCalls) != 1 || fc.refsCalls[0] != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10" {
		t.Fatalf("refs calls = %+v", fc.refsCalls)
	}
	if fc.refsTokens[0] != "read-env-token" {
		t.Fatalf("refs token = %q", fc.refsTokens[0])
	}
	refsView := m.View()
	for _, want := range []string{"Anchor ID: 0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10", "Referenced logs: 1", "앵커를 언급한 근거 기록", "code:WORK"} {
		if !strings.Contains(refsView, want) {
			t.Errorf("refs view missing %q:\n%s", want, refsView)
		}
	}
	if strings.Contains(refsView, "read-env-token") {
		t.Fatal("refs view leaked read token")
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone {
		t.Fatal("refs overlay did not close")
	}
}

func TestHorizonEmptyAndErrorStates(t *testing.T) {
	t.Parallel()
	t.Run("empty", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{
			todayView:   sampleDayView(),
			horizonData: &qsapi.Horizon{Lens: qsapi.LensInfo{ID: "lens/work", Desc: "작업 시야"}},
		}
		m := newTestModel(fc)
		initAndLoad(t, m)
		cmd := tap(m, press("h"))
		tap(m, runCmd(t, cmd))
		if view := m.View(); !strings.Contains(view, "No items for lens work") {
			t.Fatalf("empty horizon view:\n%s", view)
		}
	})
	t.Run("error", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: sampleDayView(), horizonErr: authError("read", "invalid-token", 401)}
		m := newTestModel(fc)
		initAndLoad(t, m)
		cmd := tap(m, press("h"))
		tap(m, runCmd(t, cmd))
		view := m.View()
		if !strings.Contains(view, "401 Unauthorized (read credential)") || !strings.Contains(view, "QS_READ_TOKEN") {
			t.Fatalf("horizon error view:\n%s", view)
		}
	})
}

func TestResumeUsesOnlyExplicitPlanningProps(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView(), logs: sampleResumeLogs()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 120, Height: 32})
	initAndLoad(t, m)
	cmd := tap(m, press("r"))
	if m.active != viewResume || cmd == nil {
		t.Fatalf("r did not start Resume: active=%v cmd=%v", m.active, cmd)
	}
	if view := m.View(); !strings.Contains(view, "Loading logs for Resume") {
		t.Fatalf("loading state missing:\n%s", view)
	}
	tap(m, runCmd(t, cmd))
	if fc.logsCalls != 1 || fc.logsTokens[0] != "read-env-token" {
		t.Fatalf("logs request = %d tokens %v", fc.logsCalls, fc.logsTokens)
	}
	view := m.View()
	for _, want := range []string{
		"1 explicit resume notes", "3 logs scanned",
		"12장부터 계속", "Source: 2026-12-27 12:00:00 KST (Asia/Seoul)",
		"Spent: 35", "Outcome: :partial", "planning/evidence", "planning/target", "Source log body",
	} {
		if !strings.Contains(view, want) {
			t.Errorf("resume view missing %q:\n%s", want, view)
		}
	}
	if strings.Contains(view, "완료만 있음") || strings.Contains(view, "본문 1") {
		t.Fatalf("resume view included logs without an explicit resume prop:\n%s", view)
	}
	assertScreenSize(t, view, 120, 32)

	// Enter opens the full source log detail.
	tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if m.overlay != overlayDetail || m.detail.kind != detailLog {
		t.Fatalf("detail state overlay=%v kind=%v", m.overlay, m.detail.kind)
	}
	detail := m.View()
	for _, want := range []string{"Log ID: 0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e23", "재개 메모의 출처 본문", ":planning/resume", ":planning/outcome"} {
		if !strings.Contains(detail, want) {
			t.Errorf("source detail missing %q:\n%s", want, detail)
		}
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone {
		t.Fatal("source detail did not close")
	}
}

func TestResumeEmptyStates(t *testing.T) {
	t.Parallel()
	t.Run("no logs", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: sampleDayView()}
		m := newTestModel(fc)
		initAndLoad(t, m)
		cmd := tap(m, press("r"))
		tap(m, runCmd(t, cmd))
		if view := m.View(); !strings.Contains(view, "No logs have been recorded yet") {
			t.Fatalf("empty resume view:\n%s", view)
		}
	})
	t.Run("no explicit prop", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: sampleDayView(), logs: sampleResumeLogs()[:2]}
		m := newTestModel(fc)
		initAndLoad(t, m)
		cmd := tap(m, press("r"))
		tap(m, runCmd(t, cmd))
		view := m.View()
		if !strings.Contains(view, "No explicit :planning/resume prop") || !strings.Contains(view, "does not infer completion") {
			t.Fatalf("no-explicit-prop view:\n%s", view)
		}
	})
	t.Run("error", func(t *testing.T) {
		t.Parallel()
		fc := &fakeClient{todayView: sampleDayView(), logsErr: authError("read", "missing-token", 401)}
		m := newTestModel(fc)
		initAndLoad(t, m)
		cmd := tap(m, press("r"))
		tap(m, runCmd(t, cmd))
		view := m.View()
		if !strings.Contains(view, "401 Unauthorized (read credential)") || !strings.Contains(view, "QS_READ_TOKEN") {
			t.Fatalf("resume error view:\n%s", view)
		}
	})
}

func TestForbiddenAndConnectionErrorsAreDistinct(t *testing.T) {
	t.Parallel()
	forbidden := &qsapi.APIError{
		Kind:         qsapi.KindForbidden,
		Role:         qsapi.RoleRead,
		Method:       "GET",
		Path:         "/q/today",
		Status:       403,
		Code:         "qs/unauthorized",
		Message:      "insufficient role",
		Reason:       "insufficient-role",
		RequiredRole: "read",
		CurrentRole:  "append",
	}
	conn := connectionError()
	cases := []struct {
		name  string
		err   *qsapi.APIError
		wants []string
		avoid []string
	}{
		{
			name:  "forbidden",
			err:   forbidden,
			wants: []string{"403 Forbidden (read credential)", "required role: read", "current role: append", "press s"},
			avoid: []string{"401 Unauthorized", "Connection failed"},
		},
		{
			name:  "connection",
			err:   conn,
			wants: []string{"Connection failed", "Check QS_URL (http://127.0.0.1:18081)"},
			avoid: []string{"401 Unauthorized", "403 Forbidden"},
		},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			fc := &fakeClient{todayView: sampleDayView(), todayErr: tc.err}
			m := newTestModel(fc)
			initAndLoad(t, m)
			view := m.View()
			for _, want := range tc.wants {
				if !strings.Contains(view, want) {
					t.Errorf("view missing %q:\n%s", want, view)
				}
			}
			for _, avoid := range tc.avoid {
				if strings.Contains(view, avoid) {
					t.Errorf("view unexpectedly contains %q:\n%s", avoid, view)
				}
			}
			assertNoSecret(t, view, "read-env-token", "append-env-token")
		})
	}
}

func TestHorizonBodyExpandedShowsOtherFacts(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView(), horizonData: sampleHorizon()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 160, Height: 40})
	initAndLoad(t, m)
	cmd := tap(m, press("h"))
	tap(m, runCmd(t, cmd))
	view := m.View()
	if !strings.Contains(view, "Other facts") {
		t.Fatalf("expanded horizon view has no other facts:\n%s", view)
	}
	assertScreenSize(t, view, 160, 40)
}
