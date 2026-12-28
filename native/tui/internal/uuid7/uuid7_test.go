package uuid7

import (
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
)

func TestNewAtVersionVariantAndTimestamp(t *testing.T) {
	t.Parallel()
	now := time.Date(2026, 12, 27, 2, 34, 29, 123456789, time.UTC)
	id, err := NewAt(now)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := edn.ParseUUID(id); err != nil {
		t.Fatalf("generated id is not a UUID: %v (%s)", err, id)
	}
	if id[14] != '7' {
		t.Fatalf("version nibble = %c, want 7 (%s)", id[14], id)
	}
	switch id[19] {
	case '8', '9', 'a', 'b':
	default:
		t.Fatalf("variant nibble = %c, want 8/9/a/b (%s)", id[19], id)
	}
	tsHex := strings.ReplaceAll(id[:13], "-", "")[:12]
	ms, err := strconv.ParseInt(tsHex, 16, 64)
	if err != nil {
		t.Fatalf("timestamp hex %q: %v", tsHex, err)
	}
	if want := now.UnixMilli(); ms != want {
		t.Fatalf("timestamp = %d, want %d", ms, want)
	}
}

func TestNewUnique(t *testing.T) {
	t.Parallel()
	seen := make(map[string]bool, 2000)
	for i := 0; i < 2000; i++ {
		id, err := New()
		if err != nil {
			t.Fatal(err)
		}
		if seen[id] {
			t.Fatalf("duplicate UUIDv7 %s", id)
		}
		seen[id] = true
		if id[14] != '7' {
			t.Fatalf("version nibble = %c (%s)", id[14], id)
		}
	}
}
