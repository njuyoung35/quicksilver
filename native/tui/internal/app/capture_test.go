package app

import (
	"strings"
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

func appendPayloadMap(t *testing.T, raw []byte) edn.Map {
	t.Helper()
	v, err := edn.ParseBytes(raw)
	if err != nil {
		t.Fatalf("append payload is not EDN: %v\n%s", err, raw)
	}
	m, ok := v.(edn.Map)
	if !ok {
		t.Fatalf("append payload is %T, want map", v)
	}
	return m
}

func serverError(message string) *qsapi.APIError {
	return &qsapi.APIError{
		Kind:    qsapi.KindServer,
		Role:    qsapi.RoleAppend,
		Method:  "POST",
		Path:    "/cmd/log",
		Status:  500,
		Code:    "qs/internal-error",
		Message: message,
	}
}

func insertedResult() *qsapi.AppendResult {
	return &qsapi.AppendResult{
		Status:   201,
		Outcome:  qsapi.OutcomeInserted,
		Inserted: 1,
		Skipped:  0,
		Entries:  nil, // entries may be empty
		TXID:     9,
		HasTXID:  true,
	}
}

func skippedResult() *qsapi.AppendResult {
	return &qsapi.AppendResult{
		Status:   200,
		Outcome:  qsapi.OutcomeSkipped,
		Inserted: 0,
		Skipped:  1,
		Entries:  nil,
		TXID:     10,
		HasTXID:  true,
	}
}

func TestCaptureRetryReusesFrozenPayload(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	for _, r := range "첫 기록" {
		tap(m, press(string(r)))
	}
	first := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if first == nil || m.capture.phase != captureSending || m.capture.payload == nil {
		t.Fatalf("submit state: cmd=%v phase=%v payload=%v", first, m.capture.phase, m.capture.payload)
	}
	payload := m.capture.payload
	if payload.ID != testID || payload.TZ != "Asia/Seoul" || payload.Body != "첫 기록" {
		t.Fatalf("frozen payload = %+v", payload)
	}
	if want := testNow.Truncate(time.Millisecond); !payload.At.Equal(want) {
		t.Fatalf("frozen at = %v, want %v", payload.At, want)
	}
	frozenBytes := append([]byte(nil), payload.Bytes...)
	fc.appendQueue = []appendReply{{err: serverError("temporary failure")}}
	tap(m, runCmd(t, first))
	if m.capture.phase != captureFailed || m.capture.err == nil || m.capture.payload == nil {
		t.Fatalf("failure state: phase=%v err=%v payload=%v", m.capture.phase, m.capture.err, m.capture.payload)
	}
	if len(fc.appendCalls) != 1 || fc.appendToken[0] != "append-env-token" {
		t.Fatalf("append request = calls %d tokens %v", len(fc.appendCalls), fc.appendToken)
	}
	if string(fc.appendCalls[0]) != string(frozenBytes) {
		t.Fatalf("first attempt changed the payload")
	}
	failedView := m.View()
	assertScreenSize(t, failedView, 80, 24)
	if !strings.Contains(failedView, "500 Server error") {
		t.Fatalf("failure not displayed:\n%s", failedView)
	}
	if !strings.Contains(m.renderContext(), "frozen tz Asia/Seoul") {
		t.Fatalf("frozen context missing: %q", m.renderContext())
	}

	// Enter retries the exact frozen payload.
	if again := m.capture.payload; string(again.Bytes) != string(frozenBytes) {
		t.Fatalf("retry payload changed before send")
	}
	second := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if second == nil || m.capture.phase != captureSending {
		t.Fatalf("retry did not start")
	}
	fc.appendQueue = []appendReply{{result: insertedResult()}}
	refresh := tap(m, runCmd(t, second))
	if m.capture.phase != captureSaved || m.capture.receipt == nil || m.capture.payload != nil {
		t.Fatalf("success state: phase=%v receipt=%v payload=%v", m.capture.phase, m.capture.receipt, m.capture.payload)
	}
	if len(fc.appendCalls) != 2 {
		t.Fatalf("append calls = %d", len(fc.appendCalls))
	}
	if string(fc.appendCalls[0]) != string(fc.appendCalls[1]) {
		t.Fatalf("retry payload differs from first attempt:\n%s\n%s", fc.appendCalls[0], fc.appendCalls[1])
	}
	for _, token := range fc.appendToken {
		if token != "append-env-token" {
			t.Fatalf("append used token %q", token)
		}
	}
	for i, raw := range fc.appendCalls {
		m := appendPayloadMap(t, raw)
		if got, _ := m.GetKeyword("log/id"); got != mustUUID(t, testID) {
			t.Fatalf("attempt %d :log/id = %#v", i+1, got)
		}
		if got, _ := m.GetKeyword("log/at"); got != testNow.Truncate(time.Millisecond) {
			t.Fatalf("attempt %d :log/at = %#v", i+1, got)
		}
		if got, _ := m.GetKeyword("log/tz"); got != "Asia/Seoul" {
			t.Fatalf("attempt %d :log/tz = %#v", i+1, got)
		}
		if got, _ := m.GetKeyword("log/body"); got != "첫 기록" {
			t.Fatalf("attempt %d :log/body = %#v", i+1, got)
		}
	}
	if !strings.Contains(m.status.text, "201 inserted") || !strings.Contains(m.status.text, testID) || !strings.Contains(m.status.text, "inserted 1 skipped 0") {
		t.Fatalf("status = %q", m.status.text)
	}
	if !strings.Contains(m.View(), "201 inserted | log "+testID) {
		t.Fatalf("receipt not displayed:\n%s", m.View())
	}
	assertScreenSize(t, m.View(), 80, 24)
	if refresh == nil {
		t.Fatal("success did not schedule a read refresh while a read token is available")
	}
	tap(m, runCmd(t, refresh))
	if len(fc.todayCalls) != 2 {
		t.Fatalf("timeline refresh calls = %d", len(fc.todayCalls))
	}
	// Enter starts a fresh draft; Esc then closes with no pending payload.
	tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if m.capture.phase != captureEditing || m.capture.input.Value() != "" {
		t.Fatalf("new draft state = phase %v value %q", m.capture.phase, m.capture.input.Value())
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone || m.capture.payload != nil {
		t.Fatalf("after close overlay=%v pending=%v", m.overlay, m.capture.payload)
	}
}

func TestCaptureSkippedReceiptWithEmptyEntries(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	for _, r := range "이미 저장된 기록" {
		tap(m, press(string(r)))
	}
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{result: skippedResult()}}
	tap(m, runCmd(t, cmd))
	if m.capture.phase != captureSaved || m.capture.receipt == nil || m.capture.receipt.Outcome != qsapi.OutcomeSkipped {
		t.Fatalf("state = %+v", m.capture)
	}
	view := m.View()
	if !strings.Contains(view, "200 skipped | log "+testID) {
		t.Fatalf("skipped receipt missing:\n%s", view)
	}
	if !strings.Contains(m.status.text, "inserted 0 skipped 1") {
		t.Fatalf("status = %q", m.status.text)
	}
}

func TestCaptureLocalValidationAndFailedDraftRetention(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	if cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter}); cmd != nil {
		t.Fatal("empty body scheduled a request")
	}
	if m.capture.phase != captureEditing || m.capture.localErr == "" {
		t.Fatalf("empty body state = phase %v localErr %q", m.capture.phase, m.capture.localErr)
	}
	if !strings.Contains(m.View(), "Body is empty") {
		t.Fatalf("empty body error not displayed:\n%s", m.View())
	}
	for _, r := range "실패할 초안" {
		tap(m, press(string(r)))
	}
	first := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{err: serverError("temporary failure")}}
	tap(m, runCmd(t, first))
	if m.capture.phase != captureFailed {
		t.Fatalf("phase = %v", m.capture.phase)
	}
	before := m.capture.input.Value()
	tap(m, press("x"))
	if m.capture.phase != captureFailed || m.capture.input.Value() != before {
		t.Fatalf("failed draft accepted typing: %q", m.capture.input.Value())
	}
	// Esc closes the overlay but the frozen payload and body stay in memory.
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.overlay != overlayNone || m.capture.payload == nil || m.capture.input.Value() != before {
		t.Fatalf("pending state lost: overlay=%v payload=%v value=%q", m.overlay, m.capture.payload, m.capture.input.Value())
	}
	if !strings.Contains(m.status.text, "Unsent log "+testID) {
		t.Fatalf("unsent status = %q", m.status.text)
	}
	if !strings.Contains(m.View(), "unsent") {
		t.Fatalf("unsent indicator missing:\n%s", m.View())
	}
	tap(m, press("c"))
	if m.overlay != overlayCapture || m.capture.phase != captureFailed || m.capture.input.Value() != before {
		t.Fatalf("reopen state = overlay %v phase %v value %q", m.overlay, m.capture.phase, m.capture.input.Value())
	}
	// Ctrl+N needs confirmation before it discards the frozen payload.
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlN})
	if m.capture.phase != captureFailed || m.capture.payload == nil ||
		!strings.Contains(m.capture.localErr, "Ctrl+N again") {
		t.Fatalf("first Ctrl+N state = phase %v payload %v localErr %q", m.capture.phase, m.capture.payload, m.capture.localErr)
	}
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlN})
	if m.capture.phase != captureEditing || m.capture.payload != nil || m.capture.input.Value() != before {
		t.Fatalf("Ctrl+N state = phase %v payload %v value %q", m.capture.phase, m.capture.payload, m.capture.input.Value())
	}
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
}

func TestCaptureCancelWhileSendingReusesPayloadOnRetry(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	for _, r := range "취소 테스트" {
		tap(m, press(string(r)))
	}
	first := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if m.capture.phase != captureSending {
		t.Fatalf("phase = %v", m.capture.phase)
	}
	if cmd := tap(m, tea.KeyMsg{Type: tea.KeyEsc}); cmd != nil {
		t.Fatal("cancel scheduled a command")
	}
	if m.capture.phase != captureFailed || m.capture.payload == nil || !strings.Contains(m.capture.localErr, "cancelled") {
		t.Fatalf("cancel state = phase %v localErr %q payload %v", m.capture.phase, m.capture.localErr, m.capture.payload)
	}
	// The late result of the cancelled attempt must be ignored.
	fc.appendQueue = []appendReply{{result: insertedResult()}}
	tap(m, runCmd(t, first))
	if m.capture.phase != captureFailed || m.capture.receipt != nil || m.capture.payload == nil {
		t.Fatalf("late result changed state: phase=%v receipt=%v", m.capture.phase, m.capture.receipt)
	}
	// A retry still uses the same frozen bytes.
	second := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{result: skippedResult()}}
	tap(m, runCmd(t, second))
	if m.capture.phase != captureSaved {
		t.Fatalf("retry phase = %v", m.capture.phase)
	}
	if len(fc.appendCalls) != 2 || string(fc.appendCalls[0]) != string(fc.appendCalls[1]) {
		t.Fatalf("retry payload changed: %d calls", len(fc.appendCalls))
	}
}

func TestCapturePasteIsSanitizedAndCtrlJAddsNewline(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	tap(m, pressPaste("A\x1b[31mB\x07C\nD\tE"))
	want := "ABC\nD    E"
	if got := m.capture.input.Value(); got != want {
		t.Fatalf("pasted value = %q, want %q", got, want)
	}
	if m.overlay != overlayCapture || m.capture.phase != captureEditing {
		t.Fatalf("paste changed state: overlay=%v phase=%v", m.overlay, m.capture.phase)
	}
	if len(fc.appendCalls) != 0 {
		t.Fatal("paste submitted a record")
	}
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlJ})
	if got := m.capture.input.Value(); got != want+"\n" {
		t.Fatalf("Ctrl+J value = %q", got)
	}
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil || m.capture.phase != captureSending {
		t.Fatalf("Enter did not submit: phase=%v", m.capture.phase)
	}
	fc.appendQueue = []appendReply{{result: insertedResult()}}
	tap(m, runCmd(t, cmd))
	if len(fc.appendCalls) != 1 {
		t.Fatalf("append calls = %d", len(fc.appendCalls))
	}
	payload := appendPayloadMap(t, fc.appendCalls[0])
	wantBody := want + "\n"
	if got, _ := payload.GetKeyword("log/body"); got != wantBody {
		t.Fatalf("payload body = %q, want %q", got, wantBody)
	}
	if raw := string(fc.appendCalls[0]); strings.ContainsAny(raw, "\x1b\x07") {
		t.Fatalf("payload contains raw control characters: %q", raw)
	}
}

func TestCaptureAppendAuthErrorUsesAppendCredential(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	for _, r := range "권한 오류" {
		tap(m, press(string(r)))
	}
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{err: authError(qsapi.RoleAppend, "invalid-token", 401)}}
	tap(m, runCmd(t, cmd))
	if m.capture.phase != captureFailed {
		t.Fatalf("phase = %v", m.capture.phase)
	}
	view := m.View()
	if !strings.Contains(view, "401 Unauthorized (append)") || !strings.Contains(view, "QS_APPEND_TOKEN") {
		t.Fatalf("append auth error view:\n%s", view)
	}
	if strings.Contains(view, "QS_READ_TOKEN") {
		t.Fatalf("append auth error mentioned read credential:\n%s", view)
	}
	assertNoSecret(t, view, "read-env-token", "append-env-token")
	if fc.appendToken[0] != "append-env-token" {
		t.Fatalf("append token = %q", fc.appendToken[0])
	}
}

func TestLogBodiesAreSanitizedInEveryView(t *testing.T) {
	t.Parallel()
	day := sampleDayView()
	day.Entries[0].Body = "위험\x1b[2J\x1b[31m색\x07끝"
	fc := &fakeClient{todayView: day}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	view := m.View()
	if strings.ContainsAny(view, "\x1b\x07") {
		t.Fatalf("view contains raw terminal controls:\n%q", view)
	}
	if !strings.Contains(view, "위험색\uFFFD끝") {
		t.Fatalf("sanitized body missing:\n%s", view)
	}
	// The same content is sanitized in the source-log detail overlay.
	tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	detail := m.View()
	if strings.ContainsAny(detail, "\x1b\x07") || !strings.Contains(detail, "위험색\uFFFD끝") {
		t.Fatalf("detail contains raw controls or lost text:\n%q", detail)
	}
}

func mustUUID(t *testing.T, id string) edn.UUID {
	t.Helper()
	u, err := edn.ParseUUID(id)
	if err != nil {
		t.Fatal(err)
	}
	return u
}

func TestCaptureAfterCtrlNUsesFreshIdentity(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	ids := []string{
		"0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e51",
		"0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e52",
	}
	m.newID = func() (string, error) {
		id := ids[0]
		ids = ids[1:]
		return id, nil
	}
	times := []time.Time{
		time.Date(2026, 12, 27, 1, 0, 0, 0, time.UTC),
		time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC),
	}
	m.now = func() time.Time {
		now := times[0]
		if len(times) > 1 {
			times = times[1:]
		}
		return now
	}
	tap(m, press("c"))
	for _, r := range "새 초안" {
		tap(m, press(string(r)))
	}
	first := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{err: serverError("temporary failure")}}
	tap(m, runCmd(t, first))
	if m.capture.phase != captureFailed {
		t.Fatalf("phase = %v", m.capture.phase)
	}
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlN})
	if m.capture.phase != captureFailed || m.capture.payload == nil {
		t.Fatalf("first Ctrl+N discarded state = phase %v payload %v", m.capture.phase, m.capture.payload)
	}
	tap(m, tea.KeyMsg{Type: tea.KeyCtrlN})
	if m.capture.phase != captureEditing || m.capture.payload != nil {
		t.Fatalf("Ctrl+N state = phase %v payload %v", m.capture.phase, m.capture.payload)
	}
	second := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{result: insertedResult()}}
	tap(m, runCmd(t, second))
	if m.capture.phase != captureSaved {
		t.Fatalf("second submit phase = %v", m.capture.phase)
	}
	if len(fc.appendCalls) != 2 {
		t.Fatalf("append calls = %d", len(fc.appendCalls))
	}
	firstMap := appendPayloadMap(t, fc.appendCalls[0])
	secondMap := appendPayloadMap(t, fc.appendCalls[1])
	firstID, _ := firstMap.GetKeyword("log/id")
	secondID, _ := secondMap.GetKeyword("log/id")
	if firstID == secondID {
		t.Fatalf("Ctrl+N reused the frozen UUID: %#v", firstID)
	}
	firstAt, _ := firstMap.GetKeyword("log/at")
	secondAt, _ := secondMap.GetKeyword("log/at")
	if firstAt == secondAt {
		t.Fatalf("Ctrl+N reused the frozen timestamp: %#v", firstAt)
	}
	for _, payloadMap := range []edn.Map{firstMap, secondMap} {
		if got, _ := payloadMap.GetKeyword("log/body"); got != "새 초안" {
			t.Fatalf("body was not retained as a new draft: %#v", got)
		}
	}
}

func TestCtrlCWithUnsentPayloadRequiresConfirmation(t *testing.T) {
	t.Parallel()
	fc := &fakeClient{todayView: sampleDayView()}
	m := newTestModel(fc)
	tap(m, tea.WindowSizeMsg{Width: 80, Height: 24})
	initAndLoad(t, m)
	tap(m, press("c"))
	for _, r := range "보존할 미전송 기록" {
		tap(m, press(string(r)))
	}
	cmd := tap(m, tea.KeyMsg{Type: tea.KeyEnter})
	fc.appendQueue = []appendReply{{err: serverError("temporary failure")}}
	tap(m, runCmd(t, cmd))
	tap(m, tea.KeyMsg{Type: tea.KeyEsc})
	if m.capture.payload == nil {
		t.Fatal("failed payload was not retained")
	}
	if cmd := tap(m, tea.KeyMsg{Type: tea.KeyCtrlC}); cmd != nil {
		t.Fatal("first Ctrl+C quit with an unsent payload")
	}
	if !strings.Contains(m.status.text, "Unsent log "+testID) {
		t.Fatalf("quit warning = %q", m.status.text)
	}
	if m.capture.payload == nil {
		t.Fatal("first Ctrl+C dropped the unsent payload")
	}
	confirm := tap(m, tea.KeyMsg{Type: tea.KeyCtrlC})
	if confirm == nil {
		t.Fatal("second Ctrl+C did not quit")
	}
	if _, ok := confirm().(tea.QuitMsg); !ok {
		t.Fatalf("second Ctrl+C command returned %T", confirm())
	}
}
