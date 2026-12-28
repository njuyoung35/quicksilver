package sanitize

import (
	"strings"
	"testing"
	"unicode"
)

func hasUnsafeControl(s string) bool {
	for _, r := range s {
		if r == '\n' {
			continue
		}
		if unicode.IsControl(r) {
			return true
		}
	}
	return false
}

func TestDisplayRemovesTerminalSequences(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name string
		in   string
		want string
	}{
		{"csi color", "a\x1b[31mred\x1b[0mb", "aredb"},
		{"csi cursor", "x\x1b[2J\x1b[Hiy", "xiy"},
		{"osc bel", "a\x1b]0;pwned title\x07b", "ab"},
		{"osc st", "a\x1b]0;title\x1b\\b", "ab"},
		{"dcs", "a\x1bP1;2qstuff\x1b\\b", "ab"},
		{"c1 csi", "a\u009b31mredb", "aredb"},
		{"c1 osc", "a\u009d0;title\u009cb", "ab"},
		{"bare esc", "a\x1bb", "a"},
		{"mixed", "\x1b[1;31m\x1b[2J\x1b[Kred\x1b[0m", "red"},
		{"korean", "한글 \x1b[31m빨강\x1b[0m", "한글 빨강"},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			got := Display(tc.in)
			if got != tc.want {
				t.Fatalf("Display(%q) = %q, want %q", tc.in, got, tc.want)
			}
			if hasUnsafeControl(got) {
				t.Fatalf("Display left a control character: %q", got)
			}
			if again := Display(got); again != got {
				t.Fatalf("Display is not idempotent: %q -> %q", got, again)
			}
		})
	}
}

func TestDisplayReplacesControlsAndExpandsTabs(t *testing.T) {
	t.Parallel()
	got := Display("a\x07b\x00c\x7fd\tz")
	want := "a\uFFFDb\uFFFDc\uFFFDd    z"
	if got != want {
		t.Fatalf("Display = %q, want %q", got, want)
	}
	if hasUnsafeControl(got) {
		t.Fatalf("control left in %q", got)
	}
	// Invalid UTF-8 is replaced rather than emitted raw.
	bad := Display("ok\xffbad")
	if !ValidUTF8(bad) || strings.ContainsRune(bad, '\xff') {
		t.Fatalf("invalid UTF-8 survived: %q", bad)
	}
}

func TestDisplayNewlinesAndBidi(t *testing.T) {
	t.Parallel()
	if got := Display("a\r\nb\rc"); got != "a\nb\nc" {
		t.Fatalf("newline normalization = %q", got)
	}
	if got := Display("a\u202eabc\u2066x"); got != "a\uFFFDabc\uFFFDx" {
		t.Fatalf("bidi handling = %q", got)
	}
	if got := SingleLine("  a\n\nb\t c  "); got != "a  b     c" {
		// Control chars and newlines are neutralized, whitespace is not collapsed.
		t.Fatalf("SingleLine = %q", got)
	}
	if got := Display("a\x1b]0;unterminated\nb"); got != "a\nb" {
		t.Fatalf("malformed OSC swallowed text: %q", got)
	}
}

func TestForSubmit(t *testing.T) {
	t.Parallel()
	in := " line1\r\nline2\tindent\x1b[31mred\x1b[0m\x07\x00\u202e"
	got := ForSubmit(in)
	if got != " line1\nline2\tindentred" {
		t.Fatalf("ForSubmit = %q", got)
	}
	if strings.ContainsAny(got, "\x1b\x07\x00") {
		t.Fatalf("unsafe control survived: %q", got)
	}
	if again := ForSubmit(got); again != got {
		t.Fatalf("ForSubmit is not idempotent: %q -> %q", got, again)
	}
	// Display of the stored form is stable and contains no control chars
	// except the submitted newline.
	displayed := Display(got)
	if hasUnsafeControl(displayed) {
		t.Fatalf("Display(ForSubmit) has controls: %q", displayed)
	}
	if strings.ContainsRune(displayed, '\t') {
		t.Fatalf("Display left a tab: %q", displayed)
	}
}

func TestUnicodePreserved(t *testing.T) {
	t.Parallel()
	s := "한글 café 😀 👩‍💻 \u00a0"
	if got := Display(s); got != s {
		t.Fatalf("Display altered normal unicode: %q", got)
	}
	if got := ForSubmit(s); got != s {
		t.Fatalf("ForSubmit altered normal unicode: %q", got)
	}
}
