package qsapi_test

import (
	"context"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/resume"
	"github.com/njuyoung35/quicksilver/native/tui/internal/uuid7"
)

// TestLiveM4Responses exercises the real HTTP/EDN client against a disposable
// M4 backend. It is skipped unless QS_LIVE_URL, QS_LIVE_READ_TOKEN and
// QS_LIVE_APPEND_TOKEN are set. Never point it at production data: it appends
// two unique logs with the append role. If QS_LIVE_ANCHOR_ID names an existing
// anchor, the test also checks GET /q/refs and real Horizon item decoding.
func TestLiveM4Responses(t *testing.T) {
	baseURL := os.Getenv("QS_LIVE_URL")
	readToken := os.Getenv("QS_LIVE_READ_TOKEN")
	appendToken := os.Getenv("QS_LIVE_APPEND_TOKEN")
	anchorID := os.Getenv("QS_LIVE_ANCHOR_ID")
	if baseURL == "" || readToken == "" || appendToken == "" {
		t.Skip("set QS_LIVE_URL, QS_LIVE_READ_TOKEN and QS_LIVE_APPEND_TOKEN to run the live smoke test")
	}
	client, err := qsapi.NewClient(baseURL, nil)
	if err != nil {
		t.Fatalf("NewClient: %v", err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()

	id1, err := uuid7.New()
	if err != nil {
		t.Fatal(err)
	}
	id2, err := uuid7.New()
	if err != nil {
		t.Fatal(err)
	}
	at := time.Now().UTC().Truncate(time.Millisecond)
	day := at.Format("2006-01-02")
	nonce := strings.ReplaceAll(id2, "-", "")[:12]

	// A plain TUI-style capture payload, encoded exactly once.
	body1 := "qs-tui live smoke " + nonce + " 한글 본문"
	payload1, err := qsapi.EncodeLogInput(qsapi.LogInput{ID: id1, At: at, TZ: "UTC", Body: body1})
	if err != nil {
		t.Fatalf("EncodeLogInput: %v", err)
	}

	// Detect the auth mode through a public read. An auth-disabled server
	// accepts this; an auth-enabled server returns its real 401 envelope.
	if _, apiErr := client.Today(ctx, "", "UTC", true); apiErr != nil {
		if apiErr.Kind != qsapi.KindUnauthorized || apiErr.Reason != "missing-token" {
			t.Fatalf("auth-mode probe: %v", apiErr)
		}
		// Missing/invalid token must be 401 with distinct reasons, and a
		// read token must not be accepted for the append role.
		if _, e := client.Today(ctx, "qs_invalid_live_smoke", "UTC", true); e == nil || e.Kind != qsapi.KindUnauthorized || e.Reason != "invalid-token" {
			t.Fatalf("invalid-token response = %v", e)
		}
		forbiddenPayload, err := qsapi.EncodeLogInput(qsapi.LogInput{
			ID: id1, At: at, TZ: "UTC", Body: "must not be stored with the read role",
		})
		if err != nil {
			t.Fatal(err)
		}
		_, e := client.AppendLog(ctx, readToken, forbiddenPayload)
		if e == nil || e.Kind != qsapi.KindForbidden || e.Role != qsapi.RoleAppend || e.RequiredRole != "append" || e.CurrentRole != "read" {
			t.Fatalf("read token on append = %v", e)
		}
		if strings.Contains(e.Error(), readToken) || strings.Contains(e.Error(), appendToken) {
			t.Fatal("error leaked a token")
		}
	}

	// 201 inserted, then the same frozen bytes give 200 skipped with empty entries.
	first, apiErr := client.AppendLog(ctx, appendToken, payload1)
	if apiErr != nil {
		t.Fatalf("first append: %v", apiErr)
	}
	if first.Status != 201 || first.Outcome != qsapi.OutcomeInserted || first.Inserted < 1 || first.Skipped != 0 {
		t.Fatalf("first append result = %+v", first)
	}
	second, apiErr := client.AppendLog(ctx, appendToken, payload1)
	if apiErr != nil {
		t.Fatalf("retry append: %v", apiErr)
	}
	if second.Status != 200 || second.Outcome != qsapi.OutcomeSkipped || second.Skipped < 1 || second.Inserted != 0 {
		t.Fatalf("retry append result = %+v", second)
	}
	if len(second.Entries) != 0 {
		t.Fatalf("skipped append returned entries: %+v", second.Entries)
	}

	// A props-bearing log verifies keyword/set/map decoding and Resume.
	props := edn.Map{}
	props.SetKeyword("planning/resume", "live 다음 재개 "+nonce)
	props.SetKeyword("planning/spent-min", int64(7))
	props.SetKeyword("planning/outcome", edn.Keyword("partial"))
	props.SetKeyword("planning/evidence", "live evidence "+nonce)
	tags := edn.Set{}
	tags[":smoke"] = edn.Keyword("smoke")
	payload2Map := edn.Map{}
	uuid2, err := edn.ParseUUID(id2)
	if err != nil {
		t.Fatal(err)
	}
	payload2Map.SetKeyword("log/id", uuid2)
	payload2Map.SetKeyword("log/at", at)
	payload2Map.SetKeyword("log/tz", "UTC")
	payload2Map.SetKeyword("log/kind", edn.Keyword("entry"))
	payload2Map.SetKeyword("log/body", "live props log "+nonce)
	payload2Map.SetKeyword("log/tags", tags)
	payload2Map.SetKeyword("log/props", props)
	payload2, err := edn.EncodeBytes(payload2Map)
	if err != nil {
		t.Fatal(err)
	}
	propsResult, apiErr := client.AppendLog(ctx, appendToken, payload2)
	if apiErr != nil {
		t.Fatalf("props append: %v", apiErr)
	}
	if propsResult.Status != 201 || propsResult.Outcome != qsapi.OutcomeInserted {
		t.Fatalf("props append result = %+v", propsResult)
	}

	logs, apiErr := client.Logs(ctx, readToken)
	if apiErr != nil {
		t.Fatalf("Logs: %v", apiErr)
	}
	var foundPlain, foundProps *qsapi.LogEntry
	for i := range logs {
		switch logs[i].ID {
		case id1:
			foundPlain = &logs[i]
		case id2:
			foundProps = &logs[i]
		}
	}
	if foundPlain == nil || foundPlain.Body != body1 || foundPlain.Kind != "entry" {
		t.Fatalf("plain log not returned correctly: %+v", foundPlain)
	}
	if foundProps == nil || foundProps.Body != "live props log "+nonce {
		t.Fatalf("props log not returned correctly: %+v", foundProps)
	}
	if got, _ := foundProps.Props.GetKeyword("planning/resume"); got != "live 다음 재개 "+nonce {
		t.Fatalf("real :planning/resume = %#v", got)
	}
	if got, _ := foundProps.Props.GetKeyword("planning/spent-min"); got != int64(7) {
		t.Fatalf("real :planning/spent-min = %#v", got)
	}
	if got, _ := foundProps.Props.GetKeyword("planning/outcome"); got != edn.Keyword("partial") {
		t.Fatalf("real :planning/outcome = %#v", got)
	}
	if len(foundProps.Tags) != 1 || foundProps.Tags[0] != "smoke" {
		t.Fatalf("real tags = %v", foundProps.Tags)
	}

	view, apiErr := client.Day(ctx, readToken, day, "UTC", true)
	if apiErr != nil {
		t.Fatalf("Day: %v", apiErr)
	}
	if view.Day != day || view.ZoneID != "UTC" {
		t.Fatalf("day view = %+v", view)
	}
	var dayLog *qsapi.LogEntry
	for _, group := range [][]qsapi.LogEntry{view.Entries, view.Checkpoints, view.Retroactive} {
		for i := range group {
			if group[i].ID == id1 {
				dayLog = &group[i]
			}
		}
	}
	if dayLog == nil || dayLog.Body != body1 {
		t.Fatalf("appended log missing from day view %s: %+v", day, view)
	}
	if _, apiErr := client.Today(ctx, readToken, "UTC", true); apiErr != nil {
		t.Fatalf("Today: %v", apiErr)
	}

	projection := resume.Project(logs)
	var note *resume.Note
	for i := range projection.Notes {
		if projection.Notes[i].Log.ID == id2 {
			note = &projection.Notes[i]
		}
	}
	if note == nil {
		t.Fatalf("live log with explicit resume prop was not projected")
	}
	if !note.HasSpent || note.SpentMin != int64(7) || !note.HasOutcome || note.Outcome != edn.Keyword("partial") {
		t.Fatalf("resume note = %+v", note)
	}
	if len(note.Extra) == 0 {
		t.Fatalf("explicit evidence prop was not preserved: %+v", note)
	}

	for _, lens := range []string{"work", "review", "all"} {
		h, apiErr := client.Horizon(ctx, readToken, lens)
		if apiErr != nil {
			t.Fatalf("Horizon(%s): %v", lens, apiErr)
		}
		if h == nil || h.Lens.ID == "" {
			t.Fatalf("Horizon(%s) response = %+v", lens, h)
		}
	}
	if anchorID != "" {
		refs, apiErr := client.Refs(ctx, readToken, anchorID)
		if apiErr != nil {
			t.Fatalf("Refs(%s): %v", anchorID, apiErr)
		}
		if refs == nil || refs.Resolution == nil {
			t.Fatalf("Refs response = %+v", refs)
		}
		h, apiErr := client.Horizon(ctx, readToken, "all")
		if apiErr != nil {
			t.Fatalf("Horizon(all) for anchor: %v", apiErr)
		}
		found := false
		for _, item := range h.Items {
			if item.EntityID == anchorID {
				found = true
				if item.Tier == "" || item.State == "" {
					t.Fatalf("real horizon item fields not decoded: %+v", item)
				}
			}
		}
		if !found {
			t.Fatalf("anchor %s missing from Horizon all items", anchorID)
		}
	}
}
