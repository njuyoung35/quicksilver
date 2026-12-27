// Package tz holds the TUI's IANA time-zone helpers. It embeds Go's tzdata so
// date navigation and validation work on a host without system zoneinfo.
package tz

import (
	"os"
	"strings"
	"time"
	_ "time/tzdata"
)

// Valid reports whether name is an IANA zone id accepted by time.LoadLocation.
// The special "Local" name is not an IANA id and is rejected.
func Valid(name string) bool {
	if name == "" || name == "Local" {
		return false
	}
	_, err := time.LoadLocation(name)
	return err == nil
}

// Location returns the location for name, falling back to UTC.
func Location(name string) *time.Location {
	if name == "" || name == "Local" {
		return time.UTC
	}
	if loc, err := time.LoadLocation(name); err == nil {
		return loc
	}
	return time.UTC
}

// Detect finds an IANA zone from the TZ environment variable, the
// /etc/localtime symlink, or /etc/timezone, in that order, then falls back to
// UTC. The file accessors are injectable for tests.
func Detect(lookupEnv func(string) (string, bool), readlink func(string) (string, error), readFile func(string) ([]byte, error)) string {
	if lookupEnv != nil {
		if v, ok := lookupEnv("TZ"); ok {
			v = strings.TrimPrefix(v, ":")
			if v != "" && v != "Local" && Valid(v) {
				return v
			}
		}
	}
	if readlink != nil {
		if target, err := readlink("/etc/localtime"); err == nil {
			if i := strings.Index(target, "/zoneinfo/"); i >= 0 {
				z := strings.TrimPrefix(target[i+len("/zoneinfo/"):], "/")
				if z != "" && z != "Local" && Valid(z) {
					return z
				}
			}
		}
	}
	if readFile != nil {
		if b, err := readFile("/etc/timezone"); err == nil {
			z := strings.TrimSpace(string(b))
			if z != "" && z != "Local" && Valid(z) {
				return z
			}
		}
	}
	return "UTC"
}

// DetectLocal calls Detect with the real process environment and filesystem.
func DetectLocal() string {
	return Detect(os.LookupEnv, os.Readlink, os.ReadFile)
}

// Today returns now's calendar date in zone.
func Today(now time.Time, zone string) string {
	return now.In(Location(zone)).Format("2006-01-02")
}

// ShiftDay moves day (YYYY-MM-DD) by delta calendar days in zone. It returns an
// error when day is not a valid date.
func ShiftDay(day, zone string, delta int) (string, error) {
	d, err := time.ParseInLocation("2006-01-02", day, Location(zone))
	if err != nil {
		return "", err
	}
	y, m, da := d.Date()
	// Noon avoids nonexistent local midnights around DST changes.
	next := time.Date(y, m, da+delta, 12, 0, 0, 0, d.Location())
	return next.Format("2006-01-02"), nil
}

// FormatClock renders t as HH:MM in zone.
func FormatClock(t time.Time, zone string) string {
	return t.In(Location(zone)).Format("15:04")
}

// FormatStamp renders t as YYYY-MM-DD HH:MM:SS MST in zone.
func FormatStamp(t time.Time, zone string) string {
	return t.In(Location(zone)).Format("2006-01-02 15:04:05 MST")
}
