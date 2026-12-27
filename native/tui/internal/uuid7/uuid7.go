// Package uuid7 generates RFC 9562 version 7 UUIDs for log entries.
package uuid7

import (
	"crypto/rand"
	"fmt"
	"time"
)

// New generates a UUIDv7 using the current UTC time.
func New() (string, error) {
	return NewAt(time.Now().UTC())
}

// NewAt generates a UUIDv7 whose 48-bit timestamp is the millisecond Unix time
// of t. The remaining bits are cryptographically random.
func NewAt(t time.Time) (string, error) {
	var b [16]byte
	ms := t.UTC().UnixMilli()
	b[0] = byte(ms >> 40)
	b[1] = byte(ms >> 32)
	b[2] = byte(ms >> 24)
	b[3] = byte(ms >> 16)
	b[4] = byte(ms >> 8)
	b[5] = byte(ms)
	if _, err := rand.Read(b[6:]); err != nil {
		return "", fmt.Errorf("uuidv7: random source failed: %w", err)
	}
	b[6] = (b[6] & 0x0f) | 0x70 // version 7
	b[8] = (b[8] & 0x3f) | 0x80 // RFC 9562 variant 10
	return format(b), nil
}

func format(b [16]byte) string {
	const hex = "0123456789abcdef"
	out := make([]byte, 36)
	j := 0
	for i, x := range b {
		if i == 4 || i == 6 || i == 8 || i == 10 {
			out[j] = '-'
			j++
		}
		out[j] = hex[x>>4]
		out[j+1] = hex[x&0x0f]
		j += 2
	}
	return string(out)
}
