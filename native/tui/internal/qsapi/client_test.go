package qsapi

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

const (
	testReadToken   = "qs_read_SUPER_SECRET"
	testAppendToken = "qs_append_SUPER_SECRET"
)

func mustClient(t *testing.T, base string) *Client {
	t.Helper()
	c, err := NewClient(base, nil)
	if err != nil {
		t.Fatalf("NewClient(%q): %v", base, err)
	}
	return c
}

func writeEDN(w http.ResponseWriter, status int, body string) {
	w.Header().Set("Content-Type", "application/edn")
	w.WriteHeader(status)
	_, _ = io.WriteString(w, body)
}

func TestTodayRequestAndDecode(t *testing.T) {
	t.Parallel()
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			t.Errorf("method = %s", r.Method)
		}
		if r.URL.Path != "/q/today" {
			t.Errorf("path = %s", r.URL.Path)
		}
		if got := r.URL.Query().Get("tz"); got != "Asia/Seoul" {
			t.Errorf("tz = %q", got)
		}
		if got := r.URL.Query().Get("include-retroactive"); got != "true" {
			t.Errorf("include-retroactive = %q", got)
		}
		if got := r.Header.Get("Authorization"); got != "Bearer "+testReadToken {
			t.Errorf("Authorization = %q", got)
		}
		if got := r.Header.Get("Accept"); got != "application/edn" {
			t.Errorf("Accept = %q", got)
		}
		writeEDN(w, http.StatusOK, `{:ok true
 :data {:day "2026-12-27" :zone-id "Asia/Seoul" :focus "오늘의 초점"
        :day-entity {:day/key "2026-12-27" :day/tz "Asia/Seoul" :day/updated-at #inst "2026-12-27T00:00:00.000Z"}
        :entries [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
                   :log/at #inst "2026-12-27T02:34:29.123-00:00"
                   :log/sys-at #inst "2026-12-27T02:34:29.000Z"
                   :log/tz "Asia/Seoul" :log/day "2026-12-27" :log/kind :entry
                   :log/body "한글 본문" :log/tags #{:planning}
                   :log/props {:planning/resume "다음"}}]
        :checkpoints [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e10"
                       :log/at #inst "2026-12-27T03:00:00Z"
                       :log/body "체크포인트" :log/kind :checkpoint}]
        :retroactive-recorded [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e11"
                                :log/at #inst "2026-12-26T23:00:00Z"
                                :log/body "소급" :log/day "2026-12-26"}]}
 :meta {:tx-id 42}}`)
	})
	srv := httptest.NewServer(handler)
	defer srv.Close()
	c := mustClient(t, srv.URL)
	view, apiErr := c.Today(context.Background(), testReadToken, "Asia/Seoul", true)
	if apiErr != nil {
		t.Fatalf("Today: %v", apiErr)
	}
	if view.Day != "2026-12-27" || view.ZoneID != "Asia/Seoul" || !view.HasFocus || view.Focus != "오늘의 초점" {
		t.Fatalf("view = %+v", view)
	}
	if len(view.Entries) != 1 || view.Entries[0].ID != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" || view.Entries[0].Body != "한글 본문" {
		t.Fatalf("entries = %+v", view.Entries)
	}
	if view.Entries[0].Kind != "entry" {
		t.Fatalf("kind = %q", view.Entries[0].Kind)
	}
	if got := view.Entries[0].Tags; len(got) != 1 || got[0] != "planning" {
		t.Fatalf("tags = %v", got)
	}
	if got, _ := view.Entries[0].Props.GetKeyword("planning/resume"); got != "다음" {
		t.Fatalf("props = %v", view.Entries[0].Props)
	}
	if len(view.Checkpoints) != 1 || view.Checkpoints[0].Kind != "checkpoint" {
		t.Fatalf("checkpoints = %+v", view.Checkpoints)
	}
	if len(view.Retroactive) != 1 || view.Retroactive[0].Day != "2026-12-26" {
		t.Fatalf("retroactive = %+v", view.Retroactive)
	}
	if !view.HasTXID || view.TXID != 42 {
		t.Fatalf("txid = %v %v", view.TXID, view.HasTXID)
	}
	if !view.HasDayEntity {
		t.Fatal("day entity missing")
	}
}

func TestDayRequestAndEmptyView(t *testing.T) {
	t.Parallel()
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/q/day/2026-12-26" {
			t.Errorf("path = %s", r.URL.Path)
		}
		if got := r.URL.Query().Get("tz"); got != "America/New_York" {
			t.Errorf("tz = %q", got)
		}
		if got := r.URL.Query().Get("include-retroactive"); got != "false" {
			t.Errorf("include-retroactive = %q", got)
		}
		writeEDN(w, http.StatusOK, `{:ok true :data {:day "2026-12-26" :zone-id "America/New_York" :focus nil :day-entity nil :entries [] :checkpoints [] :retroactive-recorded []} :meta {:tx-id 1}}`)
	})
	srv := httptest.NewServer(handler)
	defer srv.Close()
	c := mustClient(t, srv.URL)
	view, apiErr := c.Day(context.Background(), testReadToken, "2026-12-26", "America/New_York", false)
	if apiErr != nil {
		t.Fatalf("Day: %v", apiErr)
	}
	if view.Day != "2026-12-26" || view.HasFocus || view.HasDayEntity {
		t.Fatalf("view = %+v", view)
	}
	if len(view.Entries) != 0 || len(view.Checkpoints) != 0 || len(view.Retroactive) != 0 {
		t.Fatalf("expected empty lists: %+v", view)
	}
}

func TestLogsHorizonRefsRequestsAndDecode(t *testing.T) {
	t.Parallel()
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/q/logs":
			if got := r.Header.Get("Authorization"); got != "Bearer "+testReadToken {
				t.Errorf("logs Authorization = %q", got)
			}
			writeEDN(w, http.StatusOK, `{:ok true :data [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
			 :log/at #inst "2026-12-27T02:34:29.123Z" :log/body "본문"
			 :log/props {:planning/resume "다시 이어서" :planning/spent-min 30 :planning/outcome :done}}] :meta {:tx-id 2}}`)
		case "/q/horizon":
			if got := r.URL.Query().Get("lens"); got != "review" {
				t.Errorf("lens = %q", got)
			}
			writeEDN(w, http.StatusOK, `{:ok true :data {:lens {:lens/id :lens/review :lens/desc "검토 시야"}
			 :as-of #inst "2026-12-27T02:00:00Z"
			 :summary {:lens-id :lens/review :total 1 :visible 1 :focus-wip 1 :wip-max 3 :wip-overflow? false :flagged-count 1
			           :counts-by-tier {:focus 1 :surface 0 :horizon 0 :reference 0 :deep 0}}
			 :items [{:entity/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e20"
			          :ttt/state :active :ttt/rule :rule/effort :ttt/entered-at #inst "2026-12-20T00:00:00Z"
			          :ttt/touched-at #inst "2026-12-26T00:00:00Z" :tier :focus :rank 1 :visible? true
			          :idle-days 1 :age-days 7 :due-in-days 12.5 :flags #{:cooling :zombie}
			          :facts/display-sign "@work" :facts/tags #{:work}}]} :meta {:tx-id 3}}`)
		case "/q/refs":
			if got := r.URL.Query().Get("id"); got != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e20" {
				t.Errorf("id = %q", got)
			}
			if got := r.URL.Query().Get("sign"); got != "" {
				t.Errorf("unexpected sign = %q", got)
			}
			writeEDN(w, http.StatusOK, `{:ok true :data {:resolution {:status :resolved :via :active
			           :anchor {:anchor/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e20" :anchor/status :active}}
			 :keys ["code:WORK"] :logs [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
			 :log/at #inst "2026-12-27T02:34:29.123Z" :log/body "근거"}] :count 1} :meta {:tx-id 4}}`)
		default:
			t.Errorf("unexpected path %s", r.URL.Path)
			http.NotFound(w, r)
		}
	})
	srv := httptest.NewServer(handler)
	defer srv.Close()
	c := mustClient(t, srv.URL)

	logs, apiErr := c.Logs(context.Background(), testReadToken)
	if apiErr != nil {
		t.Fatalf("Logs: %v", apiErr)
	}
	if len(logs) != 1 || logs[0].Body != "본문" {
		t.Fatalf("logs = %+v", logs)
	}
	if got, _ := logs[0].Props.GetKeyword("planning/resume"); got != "다시 이어서" {
		t.Fatalf("resume prop = %v", got)
	}

	horizon, apiErr := c.Horizon(context.Background(), testReadToken, "review")
	if apiErr != nil {
		t.Fatalf("Horizon: %v", apiErr)
	}
	if horizon.Lens.ID != "lens/review" || horizon.Lens.Desc != "검토 시야" || !horizon.HasAsOf {
		t.Fatalf("horizon = %+v", horizon)
	}
	if len(horizon.Items) != 1 {
		t.Fatalf("items = %+v", horizon.Items)
	}
	item := horizon.Items[0]
	if item.EntityID != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e20" || item.DisplaySign != "@work" || item.Tier != "focus" || item.State != "active" {
		t.Fatalf("item = %+v", item)
	}
	if !item.HasIdle || item.IdleDays != 1 || !item.HasAge || item.AgeDays != 7 || !item.HasDue || item.DueInDays != 12.5 {
		t.Fatalf("metrics = %+v", item)
	}
	if got := strings.Join(item.Flags, ","); got != "cooling,zombie" {
		t.Fatalf("flags = %q", got)
	}

	refs, apiErr := c.Refs(context.Background(), testReadToken, "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e20")
	if apiErr != nil {
		t.Fatalf("Refs: %v", apiErr)
	}
	if refs.Resolution == nil || refs.Count != 1 || len(refs.Logs) != 1 || refs.Logs[0].Body != "근거" {
		t.Fatalf("refs = %+v", refs)
	}
	if got := refs.Keys; len(got) != 1 || got[0] != "code:WORK" {
		t.Fatalf("keys = %v", got)
	}
}

func TestLogsEmptyData(t *testing.T) {
	t.Parallel()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		writeEDN(w, http.StatusOK, `{:ok true :data [] :meta {:tx-id 1}}`)
	}))
	defer srv.Close()
	logs, apiErr := mustClient(t, srv.URL).Logs(context.Background(), testReadToken)
	if apiErr != nil {
		t.Fatalf("Logs: %v", apiErr)
	}
	if len(logs) != 0 {
		t.Fatalf("logs = %+v", logs)
	}
}

func TestAppendInsertedAndExactPayload(t *testing.T) {
	t.Parallel()
	payload, err := EncodeLogInput(LogInput{
		ID:   "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f",
		At:   time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC),
		TZ:   "Asia/Seoul",
		Body: "첫 기록",
	})
	if err != nil {
		t.Fatal(err)
	}
	var gotBody []byte
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost || r.URL.Path != "/cmd/log" {
			t.Errorf("request = %s %s", r.Method, r.URL.Path)
		}
		if got := r.Header.Get("Authorization"); got != "Bearer "+testAppendToken {
			t.Errorf("Authorization = %q", got)
		}
		if got := r.Header.Get("Content-Type"); got != "application/edn" {
			t.Errorf("Content-Type = %q", got)
		}
		gotBody, _ = io.ReadAll(r.Body)
		if !strings.Contains(string(gotBody), `#uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"`) {
			t.Errorf("payload missing uuid: %s", gotBody)
		}
		writeEDN(w, http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0
 :entries [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
            :log/at #inst "2026-12-27T02:34:29.123Z" :log/sys-at #inst "2026-12-27T02:34:29.500Z"
            :log/tz "Asia/Seoul" :log/day "2026-12-27" :log/kind :entry :log/body "첫 기록"}]}
 :meta {:tx-id 9}}`)
	})
	srv := httptest.NewServer(handler)
	defer srv.Close()
	result, apiErr := mustClient(t, srv.URL).AppendLog(context.Background(), testAppendToken, payload)
	if apiErr != nil {
		t.Fatalf("AppendLog: %v", apiErr)
	}
	if string(gotBody) != string(payload) {
		t.Fatalf("sent body differs:\n got %s\nwant %s", gotBody, payload)
	}
	if result.Status != http.StatusCreated || result.Outcome != OutcomeInserted || result.Inserted != 1 || result.Skipped != 0 {
		t.Fatalf("result = %+v", result)
	}
	if len(result.Entries) != 1 || result.Entries[0].ID != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" {
		t.Fatalf("entries = %+v", result.Entries)
	}
	if !result.HasTXID || result.TXID != 9 {
		t.Fatalf("txid = %v", result.TXID)
	}
}

func TestAppendSkippedEmptyEntries(t *testing.T) {
	t.Parallel()
	payload := []byte(`{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" :log/at #inst "2026-12-27T02:34:29.123Z" :log/tz "Asia/Seoul" :log/kind :entry :log/body "x"}`)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if got := r.Header.Get("Authorization"); got != "Bearer "+testAppendToken {
			t.Errorf("Authorization = %q", got)
		}
		writeEDN(w, http.StatusOK, `{:ok true :data {:inserted 0 :skipped 1 :entries []} :meta {:tx-id 10}}`)
	}))
	defer srv.Close()
	result, apiErr := mustClient(t, srv.URL).AppendLog(context.Background(), testAppendToken, payload)
	if apiErr != nil {
		t.Fatalf("AppendLog: %v", apiErr)
	}
	if result.Status != http.StatusOK || result.Outcome != OutcomeSkipped || result.Inserted != 0 || result.Skipped != 1 {
		t.Fatalf("result = %+v", result)
	}
	if len(result.Entries) != 0 {
		t.Fatalf("entries = %+v", result.Entries)
	}
}

func TestAppendRetryReusesSamePayload(t *testing.T) {
	t.Parallel()
	payload, err := EncodeLogInput(LogInput{
		ID:   "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e30",
		At:   time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC),
		TZ:   "Asia/Seoul",
		Body: "재시도 본문",
	})
	if err != nil {
		t.Fatal(err)
	}
	var mu sync.Mutex
	var bodies [][]byte
	attempts := 0
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		mu.Lock()
		bodies = append(bodies, body)
		attempts++
		attempt := attempts
		mu.Unlock()
		if attempt == 1 {
			writeEDN(w, http.StatusInternalServerError, `{:ok false :error {:code :qs/internal-error :message "temporary" :details {}}}`)
			return
		}
		writeEDN(w, http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0
 :entries [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e30"
            :log/at #inst "2026-12-27T02:34:29Z" :log/body "재시도 본문"}]} :meta {:tx-id 11}}`)
	}))
	defer srv.Close()
	c := mustClient(t, srv.URL)
	_, firstErr := c.AppendLog(context.Background(), testAppendToken, payload)
	if firstErr == nil || firstErr.Kind != KindServer || firstErr.Status != 500 {
		t.Fatalf("first error = %+v", firstErr)
	}
	result, secondErr := c.AppendLog(context.Background(), testAppendToken, payload)
	if secondErr != nil {
		t.Fatalf("second AppendLog: %v", secondErr)
	}
	if result.Outcome != OutcomeInserted {
		t.Fatalf("second result = %+v", result)
	}
	if len(bodies) != 2 || string(bodies[0]) != string(bodies[1]) {
		t.Fatalf("retry bodies differ:\n%q\n%q", bodies[0], bodies[1])
	}
	if string(bodies[0]) != string(payload) {
		t.Fatalf("sent body mutated: %s", bodies[0])
	}
	if !strings.Contains(string(bodies[1]), `#uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e30"`) {
		t.Fatalf("retry lost the frozen UUID: %s", bodies[1])
	}
}

func TestAuthErrors(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name       string
		status     int
		body       string
		token      string
		wantKind   ErrorKind
		wantReason string
		wantRole   Role
		wantReq    string
		wantCur    string
		expectNoAu bool
	}{
		{
			name:       "401 missing token",
			status:     http.StatusUnauthorized,
			body:       `{:ok false :error {:code :qs/unauthorized :message "missing token" :details {:reason :missing-token}}}`,
			wantKind:   KindUnauthorized,
			wantReason: "missing-token",
			wantRole:   RoleRead,
			expectNoAu: true,
		},
		{
			name:       "401 invalid token",
			status:     http.StatusUnauthorized,
			body:       `{:ok false :error {:code :qs/unauthorized :message "invalid token" :details {:reason :invalid-token}}}`,
			token:      "INVALID_READ_SECRET",
			wantKind:   KindUnauthorized,
			wantReason: "invalid-token",
			wantRole:   RoleRead,
		},
		{
			name:       "403 insufficient role",
			status:     http.StatusForbidden,
			body:       `{:ok false :error {:code :qs/unauthorized :message "insufficient role" :details {:reason :insufficient-role :required-role :read :current-role :append}}}`,
			token:      testReadToken,
			wantKind:   KindForbidden,
			wantReason: "insufficient-role",
			wantRole:   RoleRead,
			wantReq:    "read",
			wantCur:    "append",
		},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if tc.expectNoAu && r.Header.Get("Authorization") != "" {
					t.Errorf("Authorization sent for missing-token case: %q", r.Header.Get("Authorization"))
				}
				writeEDN(w, tc.status, tc.body)
			}))
			defer srv.Close()
			_, apiErr := mustClient(t, srv.URL).Today(context.Background(), tc.token, "Asia/Seoul", false)
			if apiErr == nil {
				t.Fatal("expected error")
			}
			if apiErr.Kind != tc.wantKind || apiErr.Status != tc.status || apiErr.Reason != tc.wantReason || apiErr.Role != tc.wantRole {
				t.Fatalf("error = %+v", apiErr)
			}
			if apiErr.RequiredRole != tc.wantReq || apiErr.CurrentRole != tc.wantCur {
				t.Fatalf("roles = %+v", apiErr)
			}
			for _, secret := range []string{testReadToken, testAppendToken, "INVALID_READ_SECRET"} {
				if strings.Contains(apiErr.Error(), secret) {
					t.Fatalf("error leaks token: %q", apiErr.Error())
				}
			}
			if apiErr.Error() == "" {
				t.Fatal("empty error string")
			}
		})
	}
}

func TestAppendForbiddenUsesAppendRole(t *testing.T) {
	t.Parallel()
	payload, err := EncodeLogInput(LogInput{
		ID:   "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e31",
		At:   time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC),
		TZ:   "Asia/Seoul",
		Body: "x",
	})
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		writeEDN(w, http.StatusForbidden, `{:ok false :error {:code :qs/unauthorized :message "insufficient role" :details {:reason :insufficient-role :required-role :append :current-role :read}}}`)
	}))
	defer srv.Close()
	_, apiErr := mustClient(t, srv.URL).AppendLog(context.Background(), testReadToken, payload)
	if apiErr == nil {
		t.Fatal("expected error")
	}
	if apiErr.Kind != KindForbidden || apiErr.Role != RoleAppend || apiErr.RequiredRole != "append" || apiErr.CurrentRole != "read" {
		t.Fatalf("error = %+v", apiErr)
	}
	if strings.Contains(apiErr.Error(), testReadToken) {
		t.Fatalf("error leaks token: %q", apiErr.Error())
	}
}

func TestConnectionFailure(t *testing.T) {
	t.Parallel()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {}))
	base := srv.URL
	srv.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	_, apiErr := mustClient(t, base).Today(ctx, testReadToken, "Asia/Seoul", true)
	if apiErr == nil {
		t.Fatal("expected connection error")
	}
	if apiErr.Kind != KindConnection || apiErr.Status != 0 || apiErr.Role != RoleRead {
		t.Fatalf("error = %+v", apiErr)
	}
	if !strings.Contains(apiErr.Message, "connection failed") {
		t.Fatalf("message = %q", apiErr.Message)
	}
	if strings.Contains(apiErr.Error(), testReadToken) {
		t.Fatalf("error leaks token: %q", apiErr.Error())
	}
	if !errors.Is(apiErr, apiErr.Err) {
		t.Fatal("wrapped error is not reachable")
	}
}

func TestProtocolAndEnvelopeErrors(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name       string
		status     int
		body       string
		wantKind   ErrorKind
		wantStatus int
	}{
		{"invalid EDN", http.StatusOK, "{not edn", KindProtocol, http.StatusOK},
		{"empty body", http.StatusOK, "", KindProtocol, http.StatusOK},
		{"missing ok", http.StatusOK, `{:data []}`, KindProtocol, http.StatusOK},
		{"ok false with 200", http.StatusOK, `{:ok false :error {:code :qs/invalid-input :message "bad" :details {}}}`, KindProtocol, http.StatusOK},
		{"non-EDN 500", http.StatusInternalServerError, "oops", KindServer, http.StatusInternalServerError},
		{"html 404", http.StatusNotFound, "<html></html>", KindNotFound, http.StatusNotFound},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if tc.body == "" {
					w.WriteHeader(tc.status)
					return
				}
				writeEDN(w, tc.status, tc.body)
			}))
			defer srv.Close()
			_, apiErr := mustClient(t, srv.URL).Logs(context.Background(), testReadToken)
			if apiErr == nil {
				t.Fatal("expected error")
			}
			if apiErr.Kind != tc.wantKind || apiErr.Status != tc.wantStatus {
				t.Fatalf("error = %+v", apiErr)
			}
		})
	}
}

func TestAppendSuccessContractIsStrict(t *testing.T) {
	t.Parallel()
	payload := []byte(`{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" :log/at #inst "2026-12-27T02:34:29.123Z" :log/tz "Asia/Seoul" :log/kind :entry :log/body "x"}`)
	matching := `{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" :log/at #inst "2026-12-27T02:34:29.123Z" :log/tz "Asia/Seoul" :log/kind :entry :log/body "x"}`
	cases := []struct {
		name   string
		status int
		body   string
		ok     bool
	}{
		{"201 wrong counts inserted zero", http.StatusCreated, `{:ok true :data {:inserted 0 :skipped 0 :entries []} :meta {:tx-id 1}}`, false},
		{"201 wrong counts inserted two", http.StatusCreated, `{:ok true :data {:inserted 2 :skipped 0 :entries []} :meta {:tx-id 1}}`, false},
		{"201 wrong counts skipped one", http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 1 :entries []} :meta {:tx-id 1}}`, false},
		{"200 wrong counts inserted one", http.StatusOK, `{:ok true :data {:inserted 1 :skipped 0 :entries []} :meta {:tx-id 1}}`, false},
		{"200 wrong entries", http.StatusOK, `{:ok true :data {:inserted 0 :skipped 1 :entries [` + matching + `]} :meta {:tx-id 1}}`, false},
		{"201 wrong entry id", http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0 :entries [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e00" :log/at #inst "2026-12-27T02:34:29.123Z" :log/body "x"}]} :meta {:tx-id 1}}`, false},
		{"201 wrong entry body", http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0 :entries [{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" :log/at #inst "2026-12-27T02:34:29.123Z" :log/body "other"}]} :meta {:tx-id 1}}`, false},
		{"201 empty entries allowed", http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0 :entries []} :meta {:tx-id 1}}`, true},
		{"201 matching entries", http.StatusCreated, `{:ok true :data {:inserted 1 :skipped 0 :entries [` + matching + `]} :meta {:tx-id 1}}`, true},
		{"200 empty entries", http.StatusOK, `{:ok true :data {:inserted 0 :skipped 1 :entries []} :meta {:tx-id 1}}`, true},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				writeEDN(w, tc.status, tc.body)
			}))
			defer srv.Close()
			_, apiErr := mustClient(t, srv.URL).AppendLog(context.Background(), testAppendToken, payload)
			if tc.ok {
				if apiErr != nil {
					t.Fatalf("AppendLog: %+v", apiErr)
				}
				return
			}
			if apiErr == nil || apiErr.Kind != KindProtocol || apiErr.Status != tc.status {
				t.Fatalf("error = %+v", apiErr)
			}
		})
	}
}

func TestMalformedAppendDataIsProtocolError(t *testing.T) {
	t.Parallel()
	payload := []byte(`{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" :log/at #inst "2026-12-27T02:34:29Z" :log/tz "Asia/Seoul" :log/kind :entry :log/body "x"}`)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		writeEDN(w, http.StatusCreated, `{:ok true :data {:skipped 0 :entries []} :meta {:tx-id 1}}`)
	}))
	defer srv.Close()
	_, apiErr := mustClient(t, srv.URL).AppendLog(context.Background(), testAppendToken, payload)
	if apiErr == nil || apiErr.Kind != KindProtocol || apiErr.Status != http.StatusCreated {
		t.Fatalf("error = %+v", apiErr)
	}
}

func TestUnexpectedSuccessStatus(t *testing.T) {
	t.Parallel()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		writeEDN(w, http.StatusCreated, `{:ok true :data [] :meta {:tx-id 1}}`)
	}))
	defer srv.Close()
	_, apiErr := mustClient(t, srv.URL).Logs(context.Background(), testReadToken)
	if apiErr == nil || apiErr.Kind != KindProtocol {
		t.Fatalf("error = %+v", apiErr)
	}
}

func TestNewClientValidation(t *testing.T) {
	t.Parallel()
	valid := []string{"http://127.0.0.1:18081", "https://qs.example.test/", "https://qs.example.test/base/"}
	for _, raw := range valid {
		if _, err := NewClient(raw, nil); err != nil {
			t.Errorf("NewClient(%q): %v", raw, err)
		}
	}
	invalid := []string{"", "ftp://example.test", "example.test:18081", "http://user:pass@example.test", "http://example.test/?a=1", "http://example.test/#frag"}
	for _, raw := range invalid {
		if _, err := NewClient(raw, nil); err == nil {
			t.Errorf("NewClient(%q) succeeded, want error", raw)
		}
	}
}

func TestBasePathAndRedirectNotFollowed(t *testing.T) {
	t.Parallel()
	var mu sync.Mutex
	targetHits := 0
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		targetHits++
		mu.Unlock()
		t.Errorf("redirect target was contacted")
	}))
	defer target.Close()
	var sawPath string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		sawPath = r.URL.Path
		if r.URL.Path == "/base/q/today" {
			http.Redirect(w, r, target.URL+"/steal", http.StatusFound)
			return
		}
		t.Errorf("unexpected path %s", r.URL.Path)
	}))
	defer srv.Close()
	c := mustClient(t, srv.URL+"/base/")
	_, apiErr := c.Today(context.Background(), testReadToken, "Asia/Seoul", true)
	if apiErr == nil {
		t.Fatal("expected redirect error")
	}
	if sawPath != "/base/q/today" {
		t.Fatalf("path = %q", sawPath)
	}
	mu.Lock()
	defer mu.Unlock()
	if targetHits != 0 {
		t.Fatalf("redirect target received %d requests", targetHits)
	}
	if strings.Contains(apiErr.Error(), testReadToken) {
		t.Fatalf("error leaks token: %q", apiErr.Error())
	}
}

func TestRequestValidation(t *testing.T) {
	t.Parallel()
	c := mustClient(t, "http://127.0.0.1:18081")
	if _, err := c.Day(context.Background(), testReadToken, "2026-2-3", "Asia/Seoul", true); err == nil || err.Kind != KindRequest {
		t.Fatalf("bad day error = %+v", err)
	}
	if _, err := c.Day(context.Background(), testReadToken, "2026-02-30", "Asia/Seoul", true); err == nil || err.Kind != KindRequest {
		t.Fatalf("bad date error = %+v", err)
	}
	if _, err := c.Today(context.Background(), testReadToken, "", true); err == nil || err.Kind != KindRequest {
		t.Fatalf("empty tz error = %+v", err)
	}
	if _, err := c.Horizon(context.Background(), testReadToken, "weekly"); err == nil || err.Kind != KindRequest {
		t.Fatalf("bad lens error = %+v", err)
	}
	if _, err := c.Refs(context.Background(), testReadToken, "not-a-uuid"); err == nil || err.Kind != KindRequest {
		t.Fatalf("bad id error = %+v", err)
	}
	if _, err := c.AppendLog(context.Background(), testAppendToken, nil); err == nil || err.Kind != KindRequest {
		t.Fatalf("empty payload error = %+v", err)
	}
}
