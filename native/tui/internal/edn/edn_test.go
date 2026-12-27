package edn

import (
	"strings"
	"testing"
	"time"
)

func TestParsePrimitives(t *testing.T) {
	t.Parallel()
	cases := []struct {
		src  string
		want string
	}{
		{"nil", "nil"},
		{"true", "true"},
		{"false", "false"},
		{"42", "42"},
		{"-7", "-7"},
		{"+8", "8"},
		{"3.5", "3.5"},
		{"1e3", "1000.0"},
		{"-2.25e-2", "-0.0225"},
		{`"hello"`, `"hello"`},
		{`"line\nbreak\t\"quoted\" \\ slash"`, `"line\nbreak\t\"quoted\" \\ slash"`},
		{`"한글 café 😀"`, `"한글 café 😀"`},
		{`:entry`, ":entry"},
		{`:planning/spent-min`, ":planning/spent-min"},
		{`:qs/unauthorized`, ":qs/unauthorized"},
		{"symbol-name", "symbol-name"},
		{"ns/symbol", "ns/symbol"},
		{"()", "()"},
		{"(1 2 3)", "(1 2 3)"},
		{"[]", "[]"},
		{"[1 2 3]", "[1 2 3]"},
		{"{}", "{}"},
		{"#{}", "#{}"},
		{"#{:b :a}", "#{:a :b}"},
		{",,,;; comment\n [1, 2,,3]", "[1 2 3]"},
	}
	for _, tc := range cases {
		v, err := Parse(tc.src)
		if err != nil {
			t.Fatalf("Parse(%q): %v", tc.src, err)
		}
		got, err := Encode(v)
		if err != nil {
			t.Fatalf("Encode(%q): %v", tc.src, err)
		}
		if got != tc.want {
			t.Errorf("canonical roundtrip of %q = %q, want %q", tc.src, got, tc.want)
		}
	}
}

func TestParseM4LogEntryAndProps(t *testing.T) {
	t.Parallel()
	src := `{:log/id #uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"
 :log/at #inst "2026-12-27T02:34:29.123-00:00"
 :log/sys-at #inst "2026-12-27T02:34:29.456Z"
 :log/tz "Asia/Seoul"
 :log/day "2026-12-27"
 :log/kind :entry
 :log/body "한글 본문\n둘째 줄"
 :log/tags #{:planning :work}
 :log/props {:planning/resume "다음에는 12장 정리"
             :planning/spent-min 35
             :planning/outcome :done
             :nested [1 2.5 nil true "x"]
             :list (1 2)}}`
	v, err := Parse(src)
	if err != nil {
		t.Fatal(err)
	}
	m, ok := v.(Map)
	if !ok {
		t.Fatalf("top level is %T, want edn.Map", v)
	}
	id, ok := m.GetKeyword("log/id")
	if !ok {
		t.Fatal("missing :log/id")
	}
	u, ok := id.(UUID)
	if !ok || u.String() != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" {
		t.Fatalf(":log/id = %#v", id)
	}
	at, _ := m.GetKeyword("log/at")
	wantAt := time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC)
	if got, ok := at.(time.Time); !ok || !got.Equal(wantAt) {
		t.Fatalf(":log/at = %#v, want %v", at, wantAt)
	}
	body, _ := m.GetKeyword("log/body")
	if body != "한글 본문\n둘째 줄" {
		t.Fatalf(":log/body = %q", body)
	}
	props, ok := m.GetKeyword("log/props")
	if !ok {
		t.Fatal("missing :log/props")
	}
	pm, ok := props.(Map)
	if !ok {
		t.Fatalf("props = %T", props)
	}
	if txt, _ := pm.GetKeyword("planning/resume"); txt != "다음에는 12장 정리" {
		t.Fatalf("resume = %#v", txt)
	}
	if n, _ := pm.GetKeyword("planning/spent-min"); n != int64(35) {
		t.Fatalf("spent-min = %#v (%T)", n, n)
	}
	if outcome, _ := pm.GetKeyword("planning/outcome"); outcome != Keyword("done") {
		t.Fatalf("outcome = %#v", outcome)
	}
	if !pm.HasKeyword("nested") || !pm.HasKeyword("list") {
		t.Fatalf("props keys not preserved: %#v", pm)
	}

	// The canonical encoding must round-trip semantically.
	encoded, err := Encode(v)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(encoded, `#uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"`) {
		t.Fatalf("encoded UUID missing: %s", encoded)
	}
	if !strings.Contains(encoded, `#inst "2026-12-27T02:34:29.123Z"`) {
		t.Fatalf("encoded instant not UTC: %s", encoded)
	}
	if !strings.Contains(encoded, ":planning/resume") {
		t.Fatalf("encoded props missing: %s", encoded)
	}
	back, err := Parse(encoded)
	if err != nil {
		t.Fatal(err)
	}
	if !Equal(v, back) {
		t.Fatalf("roundtrip mismatch:\nwant %s\ngot  %s", encoded, MustEncode(back))
	}
}

func TestEnvelopeFixtures(t *testing.T) {
	t.Parallel()
	okSrc := `{:ok true
 :data {:day "2026-12-27" :zone-id "Asia/Seoul" :focus "오늘의 초점"
        :day-entity {:day/key "2026-12-27" :day/tz "Asia/Seoul"}
        :entries [] :checkpoints [] :retroactive-recorded []}
 :meta {:tx-id 42}}`
	v, err := Parse(okSrc)
	if err != nil {
		t.Fatal(err)
	}
	env := v.(Map)
	if okv, _ := env.GetKeyword("ok"); okv != true {
		t.Fatalf(":ok = %#v", okv)
	}
	meta, _ := env.GetKeyword("meta")
	if tx, _ := meta.(Map).GetKeyword("tx-id"); tx != int64(42) {
		t.Fatalf(":meta :tx-id = %#v", tx)
	}

	errSrc := `{:ok false
 :error {:code :qs/unauthorized
         :message "missing token"
         :details {:reason :missing-token}}}`
	v, err = Parse(errSrc)
	if err != nil {
		t.Fatal(err)
	}
	env = v.(Map)
	if okv, _ := env.GetKeyword("ok"); okv != false {
		t.Fatalf(":ok = %#v", okv)
	}
	errMap, _ := env.GetKeyword("error")
	em := errMap.(Map)
	if code, _ := em.GetKeyword("code"); code != Keyword("qs/unauthorized") {
		t.Fatalf(":code = %#v", code)
	}
	details, _ := em.GetKeyword("details")
	if reason, _ := details.(Map).GetKeyword("reason"); reason != Keyword("missing-token") {
		t.Fatalf(":reason = %#v", reason)
	}
	// Round-trip the error envelope.
	enc, err := Encode(v)
	if err != nil {
		t.Fatal(err)
	}
	back, err := Parse(enc)
	if err != nil {
		t.Fatal(err)
	}
	if !Equal(v, back) {
		t.Fatal("error envelope roundtrip mismatch")
	}
}

func TestUUIDRoundTrip(t *testing.T) {
	t.Parallel()
	u, err := ParseUUID("0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f")
	if err != nil {
		t.Fatal(err)
	}
	if u.String() != "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f" {
		t.Fatalf("string = %s", u)
	}
	uppercase, err := ParseUUID("0193F4D1-7A2B-7C3D-8E4F-5A6B7C8D9E0F")
	if err != nil || uppercase != u {
		t.Fatalf("uppercase parse = %v, %v", uppercase, err)
	}
	for _, bad := range []string{"", "not-a-uuid", "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0", "0193f4d1x7a2b-7c3d-8e4f-5a6b7c8d9e0f"} {
		if _, err := ParseUUID(bad); err == nil {
			t.Errorf("ParseUUID(%q) succeeded, want error", bad)
		}
	}
	for _, src := range []string{
		`#uuid "0193f4d1-7a2b-7c3d-8e4f-5a6b7c8d9e0f"`,
	} {
		v, err := Parse(src)
		if err != nil {
			t.Fatal(err)
		}
		if _, ok := v.(UUID); !ok {
			t.Fatalf("%q is %T", src, v)
		}
	}
}

func TestInstantRoundTrip(t *testing.T) {
	t.Parallel()
	cases := []struct {
		src  string
		want time.Time
		enc  string
	}{
		{`#inst "2026-12-27T02:34:29.123Z"`, time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC), `#inst "2026-12-27T02:34:29.123Z"`},
		{`#inst "2026-12-27T02:34:29.123-00:00"`, time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC), `#inst "2026-12-27T02:34:29.123Z"`},
		{`#inst "2026-12-27T11:34:29.123+09:00"`, time.Date(2026, 12, 27, 2, 34, 29, 123000000, time.UTC), `#inst "2026-12-27T02:34:29.123Z"`},
		{`#inst "2026-12-27T02:34:29Z"`, time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC), `#inst "2026-12-27T02:34:29Z"`},
		{`#inst "2026-12-27T02:34:29.123456789Z"`, time.Date(2026, 12, 27, 2, 34, 29, 123456789, time.UTC), `#inst "2026-12-27T02:34:29.123456789Z"`},
	}
	for _, tc := range cases {
		v, err := Parse(tc.src)
		if err != nil {
			t.Fatalf("Parse(%q): %v", tc.src, err)
		}
		tm, ok := v.(time.Time)
		if !ok || !tm.Equal(tc.want) || tm.Location() != time.UTC {
			t.Fatalf("Parse(%q) = %#v, want %v UTC", tc.src, v, tc.want)
		}
		got, err := Encode(tm)
		if err != nil {
			t.Fatal(err)
		}
		if got != tc.enc {
			t.Errorf("Encode(%q) = %q, want %q", tc.src, got, tc.enc)
		}
		back, err := Parse(got)
		if err != nil {
			t.Fatal(err)
		}
		if !back.(time.Time).Equal(tc.want) {
			t.Errorf("roundtrip %q = %v", got, back)
		}
	}
}

func TestNumbersAndCollections(t *testing.T) {
	t.Parallel()
	// A float that is integral must not be emitted as an integer token.
	enc, err := Encode(float64(1))
	if err != nil {
		t.Fatal(err)
	}
	if enc != "1.0" {
		t.Fatalf("float 1 encoded as %q", enc)
	}
	v, err := Parse(enc)
	if err != nil {
		t.Fatal(err)
	}
	if f, ok := v.(float64); !ok || f != 1 {
		t.Fatalf("1.0 parsed as %#v (%T)", v, v)
	}
	if _, err := Encode(mathNaN()); err == nil {
		t.Fatal("NaN encoded without error")
	}
	if _, err := Encode(mathInf()); err == nil {
		t.Fatal("Inf encoded without error")
	}

	m := Map{}
	m.SetKeyword("b", int64(2))
	m.SetKeyword("a", int64(1))
	enc, err = Encode(m)
	if err != nil {
		t.Fatal(err)
	}
	if enc != "{:a 1 :b 2}" {
		t.Fatalf("map encoding = %q", enc)
	}
	entries := m.Entries()
	if len(entries) != 2 || entries[0].Key != ":a" || entries[1].Key != ":b" {
		t.Fatalf("entries = %#v", entries)
	}
	set := Set{}
	set[":b"] = Keyword("b")
	set[":a"] = Keyword("a")
	enc, err = Encode(set)
	if err != nil {
		t.Fatal(err)
	}
	if enc != "#{:a :b}" {
		t.Fatalf("set encoding = %q", enc)
	}
	elems := set.Elements()
	if len(elems) != 2 || elems[0] != Keyword("a") || elems[1] != Keyword("b") {
		t.Fatalf("elements = %#v", elems)
	}
}

func TestParseErrors(t *testing.T) {
	t.Parallel()
	bad := []string{
		"",
		"   ;; just a comment",
		"{",
		"{:a}",
		"{:a 1",
		"[1 2",
		"#{:a",
		`"unterminated`,
		`"\q"`,
		`"\u12"`,
		"#uuid",
		`#uuid "nope"`,
		"#inst",
		`#inst "not-a-time"`,
		"#unknown 1",
		"#_ :a :b",
		`\a`,
		"1 trailing",
		"[1 2) ",
		"1x",
	}
	for _, src := range bad {
		if _, err := Parse(src); err == nil {
			t.Errorf("Parse(%q) succeeded, want error", src)
		}
	}
}

func TestParseReportsOffset(t *testing.T) {
	t.Parallel()
	_, err := Parse(`{:a "unterminated}`)
	if err == nil {
		t.Fatal("expected error")
	}
	se, ok := err.(*SyntaxError)
	if !ok {
		t.Fatalf("error type %T", err)
	}
	if se.Offset <= 0 {
		t.Fatalf("offset = %d", se.Offset)
	}
}

func TestStringEscapesRoundTrip(t *testing.T) {
	t.Parallel()
	original := "quote\" backslash\\ newline\n carriage\r tab\t bell\u0007 emoji😀 한글"
	enc, err := Encode(original)
	if err != nil {
		t.Fatal(err)
	}
	if strings.ContainsAny(enc, "\x07") {
		t.Fatalf("control character emitted raw: %q", enc)
	}
	v, err := Parse(enc)
	if err != nil {
		t.Fatal(err)
	}
	if v != original {
		t.Fatalf("roundtrip = %q, want %q (encoded %q)", v, original, enc)
	}
}

func mathNaN() float64 { var z float64; return z / z }
func mathInf() float64 {
	var z float64
	return 1 / z
}
