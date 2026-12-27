// Package sanitize neutralizes terminal control sequences in untrusted text
// before it is written to the terminal or stored from the TUI.
package sanitize

import (
	"strings"
	"unicode/utf8"
)

const replacement = "\uFFFD"

// Display returns a terminal-safe rendering of s. Newlines are preserved,
// carriage returns are normalized to newlines, tabs are expanded to four
// spaces, ANSI/VT escape sequences are removed, and remaining C0/C1 controls
// and bidi overrides are replaced with U+FFFD so that stripped content remains
// visible. The result contains no escape or control characters other than '\n'.
func Display(s string) string {
	return sanitize(s, false)
}

// SingleLine is Display with newlines collapsed to spaces and surrounding
// whitespace removed. It is used for list rows and labels.
func SingleLine(s string) string {
	out := Display(s)
	out = strings.ReplaceAll(out, "\n", " ")
	return strings.TrimSpace(out)
}

// ForSubmit returns a body suitable for storing from the TUI. It normalizes
// newlines, removes escape sequences, drops C0/C1 controls other than '\n' and
// '\t', and drops bidi override controls. Tabs are retained in storage and are
// expanded only for display.
func ForSubmit(s string) string {
	return sanitize(s, true)
}

func sanitize(s string, forSubmit bool) string {
	s = strings.ToValidUTF8(s, replacement)
	s = strings.ReplaceAll(s, "\r\n", "\n")
	s = strings.ReplaceAll(s, "\r", "\n")
	runes := []rune(s)
	var b strings.Builder
	b.Grow(len(s))
	for i := 0; i < len(runes); {
		r := runes[i]
		if next, ok := skipEscape(runes, i); ok {
			i = next
			continue
		}
		switch {
		case r == '\n':
			b.WriteByte('\n')
		case r == '\t':
			if forSubmit {
				b.WriteByte('\t')
			} else {
				b.WriteString("    ")
			}
		case r < 0x20 || r == 0x7f || (r >= 0x80 && r <= 0x9f):
			if !forSubmit {
				b.WriteString(replacement)
			}
		case isBidiControl(r):
			if !forSubmit {
				b.WriteString(replacement)
			}
		default:
			b.WriteRune(r)
		}
		i++
	}
	return b.String()
}

// skipEscape recognizes ESC-introduced and C1-introduced terminal sequences at
// runes[i]. It returns the index just past the sequence and true when the
// introducer was consumed. Malformed sequences abort at a newline or at an
// unexpected character so the rest of the text is not swallowed.
func skipEscape(runes []rune, i int) (int, bool) {
	if i >= len(runes) {
		return i, false
	}
	switch runes[i] {
	case 0x1b:
		if i+1 >= len(runes) {
			return i + 1, true
		}
		switch runes[i+1] {
		case '[':
			return skipCSI(runes, i+2), true
		case ']':
			return skipStringSequence(runes, i+2), true
		case 'P', 'X', '^', '_':
			return skipStringSequence(runes, i+2), true
		}
		j := i + 1
		for j < len(runes) && runes[j] >= 0x20 && runes[j] <= 0x2f {
			j++
		}
		if j < len(runes) && runes[j] >= 0x30 && runes[j] <= 0x7e {
			return j + 1, true
		}
		// A bare or malformed ESC is dropped; the following character is
		// processed normally so no content is hidden.
		return i + 1, true
	case 0x9b:
		return skipCSI(runes, i+1), true
	case 0x9d:
		return skipStringSequence(runes, i+1), true
	case 0x90, 0x98, 0x9e, 0x9f:
		return skipStringSequence(runes, i+1), true
	}
	return i, false
}

func skipCSI(runes []rune, start int) int {
	for j := start; j < len(runes); j++ {
		r := runes[j]
		if r >= 0x40 && r <= 0x7e {
			return j + 1
		}
		if r == '\n' || r == 0x1b || r < 0x20 || r > 0x3f {
			// Abort without consuming the offending rune. The caller will
			// process a newline normally; malformed escapes do not eat text.
			if r == '\n' {
				return j
			}
			// For an unknown character, consume through it to avoid leaving
			// a stray parameter byte behind, but never past a newline.
			if r >= 0x80 || r == 0x7f {
				return j
			}
			return j
		}
	}
	return len(runes)
}

func skipStringSequence(runes []rune, start int) int {
	for j := start; j < len(runes); j++ {
		r := runes[j]
		if r == 0x07 || r == 0x9c {
			return j + 1
		}
		if r == 0x1b && j+1 < len(runes) && runes[j+1] == '\\' {
			return j + 2
		}
		if r == '\n' {
			return j
		}
	}
	return len(runes)
}

func isBidiControl(r rune) bool {
	switch {
	case r == 0x061c, r == 0x200e, r == 0x200f:
		return true
	case r >= 0x202a && r <= 0x202e:
		return true
	case r >= 0x2066 && r <= 0x2069:
		return true
	default:
		return false
	}
}

// ValidUTF8 reports whether s is valid UTF-8. Display accepts invalid input and
// substitutes U+FFFD; this helper exists for tests and diagnostics.
func ValidUTF8(s string) bool { return utf8.ValidString(s) }
