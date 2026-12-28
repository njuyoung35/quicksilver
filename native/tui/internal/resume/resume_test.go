package resume_test

import (
	"reflect"
	"testing"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/resume"
)

func mustProps(t *testing.T, src string) edn.Map {
	t.Helper()
	if src == "" {
		return edn.Map{}
	}
	v, err := edn.Parse(src)
	if err != nil {
		t.Fatalf("props EDN %q: %v", src, err)
	}
	m, ok := v.(edn.Map)
	if !ok {
		t.Fatalf("props EDN is %T, want map", v)
	}
	return m
}

func makeLog(id string, at time.Time, sysAt time.Time, hasSys bool, body string, props edn.Map) qsapi.LogEntry {
	return qsapi.LogEntry{
		ID:     id,
		At:     at,
		SysAt:  sysAt,
		HasSys: hasSys,
		TZ:     "Asia/Seoul",
		Day:    "2026-12-27",
		Kind:   "entry",
		Body:   body,
		Tags:   []string{"work"},
		Props:  props,
	}
}

func TestProjectOnlyExplicitResumeProp(t *testing.T) {
	t.Parallel()
	base := time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC)
	logs := []qsapi.LogEntry{
		makeLog("id1", base, time.Time{}, false, "planning/resume 이 본문에 있어도 무시", nil),
		makeLog("id2", base.Add(time.Hour), time.Time{}, false, "outcome only",
			mustProps(t, `{:planning/outcome :done :planning/spent-min 30}`)),
		makeLog("id3", base.Add(2*time.Hour), time.Time{}, false, "resume explicit",
			mustProps(t, `{:planning/resume "12장부터 계속" :planning/spent-min 35 :planning/outcome :partial}`)),
		makeLog("id4", base.Add(3*time.Hour), time.Time{}, false, "resume nil",
			mustProps(t, `{:planning/resume nil}`)),
		makeLog("id5", base.Add(4*time.Hour), time.Time{}, false, "resume empty",
			mustProps(t, `{:planning/resume ""}`)),
		makeLog("id6", base.Add(5*time.Hour), time.Time{}, false, "other ns",
			mustProps(t, `{:other/resume "no"}`)),
	}
	p := resume.Project(logs)
	if p.Scanned != len(logs) || !p.HasLogs {
		t.Fatalf("projection meta = %+v", p)
	}
	if len(p.Notes) != 2 {
		t.Fatalf("notes = %d, want 2 (explicit non-nil resume props only): %+v", len(p.Notes), p.Notes)
	}
	// Newest first: id5 (empty but explicit) then id3.
	if p.Notes[0].Log.ID != "id5" || p.Notes[1].Log.ID != "id3" {
		t.Fatalf("order = %s, %s", p.Notes[0].Log.ID, p.Notes[1].Log.ID)
	}
	if p.Notes[0].Resume != "" {
		t.Fatalf("empty resume value = %#v", p.Notes[0].Resume)
	}
	if p.Notes[1].Resume != "12장부터 계속" {
		t.Fatalf("resume value = %#v", p.Notes[1].Resume)
	}
}

func TestProjectPreservesRawFieldsAndExtraPlanningProps(t *testing.T) {
	t.Parallel()
	at := time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC)
	sys := at.Add(time.Minute)
	props := mustProps(t, `{:planning/resume "이어서 3장"
 :planning/spent-min 45
 :planning/outcome :done
 :planning/target #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
 :planning/evidence "p. 120"
 :planning/expected-min 30
 :session/id 7}`)
	log := makeLog("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e40", at, sys, true, "본문", props)
	p := resume.Project([]qsapi.LogEntry{log})
	if len(p.Notes) != 1 {
		t.Fatalf("notes = %+v", p.Notes)
	}
	n := p.Notes[0]
	if n.Resume != "이어서 3장" {
		t.Fatalf("resume = %#v", n.Resume)
	}
	if !n.HasSpent || n.SpentMin != int64(45) {
		t.Fatalf("spent = %#v %v", n.SpentMin, n.HasSpent)
	}
	if !n.HasOutcome || n.Outcome != edn.Keyword("done") {
		t.Fatalf("outcome = %#v %v", n.Outcome, n.HasOutcome)
	}
	if n.Log.Body != "본문" || !n.Log.HasSys || !n.Log.SysAt.Equal(sys) || n.Log.TZ != "Asia/Seoul" {
		t.Fatalf("source log = %+v", n.Log)
	}
	var extra []string
	for _, prop := range n.Extra {
		extra = append(extra, prop.Name)
	}
	want := []string{"planning/evidence", "planning/expected-min", "planning/target"}
	if !reflect.DeepEqual(extra, want) {
		t.Fatalf("extra props = %v, want %v", extra, want)
	}
	for _, prop := range n.Extra {
		switch prop.Name {
		case "planning/evidence":
			if prop.Value != "p. 120" {
				t.Fatalf("evidence = %#v", prop.Value)
			}
		case "planning/expected-min":
			if prop.Value != int64(30) {
				t.Fatalf("expected-min = %#v", prop.Value)
			}
		case "planning/target":
			if _, ok := prop.Value.(edn.UUID); !ok {
				t.Fatalf("target = %#v", prop.Value)
			}
		}
	}
}

func TestProjectDoesNotInferMissingValues(t *testing.T) {
	t.Parallel()
	at := time.Date(2026, 12, 27, 2, 0, 0, 0, time.UTC)
	logs := []qsapi.LogEntry{
		makeLog("id1", at, time.Time{}, false, "본문만", mustProps(t, `{:planning/resume "메모"}`)),
		makeLog("id2", at.Add(time.Hour), time.Time{}, false, "완료만", mustProps(t, `{:planning/outcome :done}`)),
		makeLog("id3", at.Add(2*time.Hour), time.Time{}, false, "spent only", mustProps(t, `{:planning/spent-min 30}`)),
	}
	p := resume.Project(logs)
	if len(p.Notes) != 1 {
		t.Fatalf("notes = %+v", p.Notes)
	}
	n := p.Notes[0]
	if n.HasSpent || n.HasOutcome {
		t.Fatalf("projection inferred missing values: %+v", n)
	}
	if n.SpentMin != nil || n.Outcome != nil {
		t.Fatalf("missing values are not nil: %#v %#v", n.SpentMin, n.Outcome)
	}
	if len(n.Extra) != 0 {
		t.Fatalf("unexpected extra props: %+v", n.Extra)
	}
}

func TestSortNewestFirst(t *testing.T) {
	t.Parallel()
	at := func(hour int) time.Time { return time.Date(2026, 12, 27, hour, 0, 0, 0, time.UTC) }
	sys12 := at(13)
	sys13 := at(14)
	logs := []qsapi.LogEntry{
		makeLog("id-001", at(10), time.Time{}, false, "old", mustProps(t, `{:planning/resume "a"}`)),
		makeLog("id-005", at(11), time.Time{}, false, "no sys", mustProps(t, `{:planning/resume "b"}`)),
		makeLog("id-003", at(11), sys12, true, "sys 12 low id", mustProps(t, `{:planning/resume "c"}`)),
		makeLog("id-004", at(11), sys12, true, "sys 12 high id", mustProps(t, `{:planning/resume "d"}`)),
		makeLog("id-002", at(11), sys13, true, "sys 13", mustProps(t, `{:planning/resume "e"}`)),
	}
	p := resume.Project(logs)
	var ids []string
	for _, note := range p.Notes {
		ids = append(ids, note.Log.ID)
	}
	want := []string{"id-002", "id-004", "id-003", "id-005", "id-001"}
	if !reflect.DeepEqual(ids, want) {
		t.Fatalf("order = %v, want %v", ids, want)
	}
}

func TestText(t *testing.T) {
	t.Parallel()
	v, err := edn.Parse(`[1 2]`)
	if err != nil {
		t.Fatal(err)
	}
	cases := []struct {
		in   edn.Value
		want string
	}{
		{"다음", "다음"},
		{edn.Keyword("done"), ":done"},
		{int64(30), "30"},
		{float64(1.5), "1.5"},
		{v, "[1 2]"},
		{nil, ""},
	}
	for _, tc := range cases {
		if got := resume.Text(tc.in); got != tc.want {
			t.Errorf("Text(%#v) = %q, want %q", tc.in, got, tc.want)
		}
	}
}

func TestEmptyAndNoResumeLogs(t *testing.T) {
	t.Parallel()
	if p := resume.Project(nil); p.HasLogs || p.Scanned != 0 || len(p.Notes) != 0 {
		t.Fatalf("empty projection = %+v", p)
	}
	logs := []qsapi.LogEntry{
		makeLog("id1", time.Now(), time.Time{}, false, "body", mustProps(t, `{:planning/outcome :done}`)),
	}
	p := resume.Project(logs)
	if !p.HasLogs || p.Scanned != 1 || len(p.Notes) != 0 {
		t.Fatalf("no-resume projection = %+v", p)
	}
}
