package qsapi

import (
	"strings"
	"testing"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
)

func TestEncodeLogInputShape(t *testing.T) {
	t.Parallel()
	seoul := time.FixedZone("KST", 9*60*60)
	in := LogInput{
		ID:   "0193F4D1-7A2B-7C3D-8E4F-5A6B7C8D9E0F",
		At:   time.Date(2026, 12, 27, 11, 34, 29, 123000000, seoul),
		TZ:   "Asia/Seoul",
		Body: "한글 \"quoted\"\n둘째 줄",
	}
	a, err := EncodeLogInput(in)
	if err != nil {
		t.Fatal(err)
	}
	b, err := EncodeLogInput(in)
	if err != nil {
		t.Fatal(err)
	}
	if string(a) != string(b) {
		t.Fatalf("encoding is not deterministic:\n%s\n%s", a, b)
	}
	encoded := string(a)
	if !strings.Contains(encoded, `#uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"`) {
		t.Fatalf("expected canonical lowercase UUID, got %s", encoded)
	}
	if !strings.Contains(encoded, `#inst "2026-12-27T02:34:29.123Z"`) {
		t.Fatalf("expected UTC instant, got %s", encoded)
	}
	v, err := edn.Parse(encoded)
	if err != nil {
		t.Fatalf("payload is not valid EDN: %v\n%s", err, encoded)
	}
	m, ok := v.(edn.Map)
	if !ok {
		t.Fatalf("payload is %T, want map", v)
	}
	wantKeys := map[string]bool{
		":log/id": true, ":log/at": true, ":log/tz": true, ":log/kind": true, ":log/body": true,
	}
	if m.Len() != len(wantKeys) {
		t.Fatalf("payload has %d keys, want %d: %s", m.Len(), len(wantKeys), encoded)
	}
	for _, entry := range m.Entries() {
		if !wantKeys[entry.Key] {
			t.Fatalf("unexpected payload key %s", entry.Key)
		}
	}
	if got, _ := m.GetKeyword("log/kind"); got != edn.Keyword("entry") {
		t.Fatalf("kind = %#v", got)
	}
	if got, _ := m.GetKeyword("log/body"); got != in.Body {
		t.Fatalf("body = %#v", got)
	}
	if got, _ := m.GetKeyword("log/tz"); got != "Asia/Seoul" {
		t.Fatalf("tz = %#v", got)
	}
	// The server owns :log/sys-at and :log/day; the TUI must not send them.
	for _, forbidden := range []string{":log/sys-at", ":log/day", ":log/tags", ":log/props"} {
		if strings.Contains(encoded, forbidden) {
			t.Fatalf("payload contains client-owned field %s: %s", forbidden, encoded)
		}
	}
}

func TestEncodeLogInputDefaultsAndEscapes(t *testing.T) {
	t.Parallel()
	at := time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC)
	enc, err := EncodeLogInput(LogInput{
		ID:   "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f",
		At:   at,
		TZ:   "UTC",
		Body: "escape \x1b[31mred\x07",
		Kind: "checkpoint",
	})
	if err != nil {
		t.Fatal(err)
	}
	if strings.ContainsRune(string(enc), 0x1b) || strings.ContainsRune(string(enc), '\a') {
		t.Fatalf("control characters were emitted raw: %q", enc)
	}
	v, err := edn.Parse(string(enc))
	if err != nil {
		t.Fatal(err)
	}
	m := v.(edn.Map)
	if got, _ := m.GetKeyword("log/body"); got != "escape \x1b[31mred\x07" {
		t.Fatalf("body changed: %#v", got)
	}
	if got, _ := m.GetKeyword("log/kind"); got != edn.Keyword("checkpoint") {
		t.Fatalf("kind = %#v", got)
	}
}

func TestEncodeLogInputValidation(t *testing.T) {
	t.Parallel()
	at := time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC)
	valid := LogInput{ID: "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f", At: at, TZ: "UTC", Body: "x"}
	cases := []struct {
		name   string
		mutate func(*LogInput)
	}{
		{"missing id", func(in *LogInput) { in.ID = "" }},
		{"invalid id", func(in *LogInput) { in.ID = "not-a-uuid" }},
		{"missing at", func(in *LogInput) { in.At = time.Time{} }},
		{"empty tz", func(in *LogInput) { in.TZ = "" }},
		{"blank body", func(in *LogInput) { in.Body = " \n\t" }},
		{"bad kind", func(in *LogInput) { in.Kind = "note" }},
	}
	for _, tc := range cases {
		in := valid
		tc.mutate(&in)
		if _, err := EncodeLogInput(in); err == nil {
			t.Errorf("%s: EncodeLogInput succeeded, want error", tc.name)
		}
	}
}
