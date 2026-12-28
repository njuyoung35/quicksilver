package textw

import (
	"strings"
	"testing"
)

func TestWidths(t *testing.T) {
	t.Parallel()
	cases := []struct {
		s    string
		want int
	}{
		{"", 0},
		{"abc", 3},
		{"한글", 4},
		{"한글 abc", 8},
		{"e\u0301", 1},
		{"😀", 2},
		{"가a", 3},
		{"a\tb", 2}, // tab is not expanded by textw; renderers expand it first
	}
	for _, tc := range cases {
		if got := LineWidth(tc.s); got != tc.want {
			t.Errorf("LineWidth(%q) = %d, want %d", tc.s, got, tc.want)
		}
	}
	if got := Width("abc\n한글\nx"); got != 4 {
		t.Fatalf("Width = %d, want 4", got)
	}
}

func TestTruncatePreservesWideRunes(t *testing.T) {
	t.Parallel()
	cases := []struct {
		s    string
		w    int
		want string
	}{
		{"abcdef", 10, "abcdef"},
		{"abcdef", 6, "abcdef"},
		{"abcdef", 5, "abcd…"},
		{"abcdef", 1, "…"},
		{"abcdef", 0, ""},
		{"abcdef", -1, ""},
		{"가나다라", 5, "가나…"},
		{"가나다라", 4, "가…"},
		{"a가b", 2, "a…"},
		{"한글", 4, "한글"},
		{"e\u0301xyz", 3, "e\u0301x…"},
	}
	for _, tc := range cases {
		got := Truncate(tc.s, tc.w)
		if got != tc.want {
			t.Errorf("Truncate(%q, %d) = %q, want %q", tc.s, tc.w, got, tc.want)
		}
		if tc.w >= 0 && LineWidth(got) > tc.w {
			t.Errorf("Truncate(%q, %d) = %q has width %d", tc.s, tc.w, got, LineWidth(got))
		}
	}
}

func TestPadRight(t *testing.T) {
	t.Parallel()
	if got := PadRight("가나", 6); got != "가나  " {
		t.Fatalf("PadRight = %q", got)
	}
	if got := PadRight("abcdef", 4); got != "abc…" {
		t.Fatalf("PadRight truncate = %q", got)
	}
	if got := PadRight("abc", 0); got != "" {
		t.Fatalf("PadRight zero = %q", got)
	}
}

func TestWrap(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name string
		s    string
		w    int
		want []string
	}{
		{"short", "abc", 5, []string{"abc"}},
		{"exact", "abcde", 5, []string{"abcde"}},
		{"ascii", "abcdefg", 4, []string{"abcd", "efg"}},
		{"korean wide", "가나다라마", 4, []string{"가나", "다라", "마"}},
		{"wide at boundary", "a가나", 3, []string{"a가", "나"}},
		{"explicit newline", "ab\n\ncd", 5, []string{"ab", "", "cd"}},
		{"empty", "", 5, []string{""}},
		{"combining", "e\u0301e\u0301e\u0301", 2, []string{"e\u0301e\u0301", "e\u0301"}},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			got := Wrap(tc.s, tc.w)
			if len(got) != len(tc.want) {
				t.Fatalf("Wrap(%q, %d) = %#v, want %#v", tc.s, tc.w, got, tc.want)
			}
			for i := range got {
				if got[i] != tc.want[i] {
					t.Fatalf("line %d = %q, want %q (all %#v)", i, got[i], tc.want[i], got)
				}
				if LineWidth(got[i]) > tc.w {
					t.Fatalf("line %q exceeds width %d", got[i], tc.w)
				}
			}
		})
	}
	// A width too small for a wide rune must not overflow.
	for _, line := range Wrap("가나", 1) {
		if LineWidth(line) > 1 {
			t.Fatalf("Wrap width 1 overflowed: %q", line)
		}
	}
	// Every line must respect a normal width even for long mixed text.
	for _, line := range Wrap(strings.Repeat("한글abc ", 20), 7) {
		if LineWidth(line) > 7 {
			t.Fatalf("wrapped line %q is too wide", line)
		}
	}
}
