package tz

import (
	"errors"
	"testing"
	"time"
)

func TestValidAndLocation(t *testing.T) {
	t.Parallel()
	for _, z := range []string{"Asia/Seoul", "America/New_York", "UTC", "Europe/Berlin"} {
		if !Valid(z) {
			t.Errorf("Valid(%q) = false", z)
		}
	}
	for _, z := range []string{"", "Local", "Not/AZone", "Asia/Seoul "} {
		if Valid(z) {
			t.Errorf("Valid(%q) = true", z)
		}
	}
	if got := Location("Asia/Seoul").String(); got != "Asia/Seoul" {
		t.Fatalf("Location(Asia/Seoul) = %q", got)
	}
	if got := Location("bad"); got != time.UTC {
		t.Fatalf("Location(bad) = %v", got)
	}
}

func TestDetectOrder(t *testing.T) {
	t.Parallel()
	noLink := func(string) (string, error) { return "", errors.New("no link") }
	noFile := func(string) ([]byte, error) { return nil, errors.New("no file") }
	env := func(v string) func(string) (string, bool) {
		return func(string) (string, bool) { return v, v != "" }
	}
	link := func(target string) func(string) (string, error) {
		return func(string) (string, error) { return target, nil }
	}
	file := func(content string) func(string) ([]byte, error) {
		return func(string) ([]byte, error) { return []byte(content), nil }
	}
	cases := []struct {
		name string
		env  func(string) (string, bool)
		link func(string) (string, error)
		file func(string) ([]byte, error)
		want string
	}{
		{"env wins", env("Asia/Seoul"), link("/usr/share/zoneinfo/Europe/Berlin"), file("America/New_York\n"), "Asia/Seoul"},
		{"env colon", env(":America/New_York"), link("/usr/share/zoneinfo/Europe/Berlin"), file("Asia/Tokyo\n"), "America/New_York"},
		{"bad env falls to link", env("Invalid/Zone"), link("/usr/share/zoneinfo/Europe/Berlin"), file("Asia/Tokyo\n"), "Europe/Berlin"},
		{"link then file", env(""), link("/usr/share/zoneinfo/Europe/Berlin"), file("Asia/Tokyo\n"), "Europe/Berlin"},
		{"bad link falls to file", env(""), link("/var/db/timezone/zoneinfo/Asia/Tokyo"), file("Asia/Tokyo\n"), "Asia/Tokyo"},
		{"file", env(""), link(""), file("Asia/Tokyo\n"), "Asia/Tokyo"},
		{"fallback utc", env(""), noLink, noFile, "UTC"},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			if got := Detect(tc.env, tc.link, tc.file); got != tc.want {
				t.Fatalf("Detect = %q, want %q", got, tc.want)
			}
		})
	}
}

func TestDetectIgnoresNonZoneFiles(t *testing.T) {
	t.Parallel()
	got := Detect(
		func(string) (string, bool) { return "Local", true },
		func(string) (string, error) { return "/etc/localtime", nil },
		func(string) ([]byte, error) { return []byte("not a zone\n"), nil },
	)
	if got != "UTC" {
		t.Fatalf("Detect = %q, want UTC", got)
	}
}

func TestTodayAndShiftDay(t *testing.T) {
	t.Parallel()
	now := time.Date(2026, 12, 27, 23, 30, 0, 0, time.UTC)
	if got := Today(now, "Asia/Seoul"); got != "2026-12-28" {
		t.Fatalf("Today = %q", got)
	}
	next, err := ShiftDay("2026-12-31", "UTC", 1)
	if err != nil || next != "2027-01-01" {
		t.Fatalf("ShiftDay = %q, %v", next, err)
	}
	prev, err := ShiftDay("2026-01-01", "UTC", -1)
	if err != nil || prev != "2025-12-31" {
		t.Fatalf("ShiftDay = %q, %v", prev, err)
	}
	// DST transition dates must remain valid local dates.
	for _, day := range []string{"2026-03-07", "2026-03-08", "2026-03-09", "2026-11-01"} {
		next, err := ShiftDay(day, "America/New_York", 1)
		if err != nil {
			t.Fatalf("ShiftDay(%s): %v", day, err)
		}
		back, err := ShiftDay(next, "America/New_York", -1)
		if err != nil || back != day {
			t.Fatalf("ShiftDay roundtrip %s -> %s -> %s (%v)", day, next, back, err)
		}
	}
	if _, err := ShiftDay("2026-02-30", "UTC", 1); err == nil {
		t.Fatal("invalid date accepted")
	}
}

func TestFormat(t *testing.T) {
	t.Parallel()
	at := time.Date(2026, 12, 27, 2, 34, 29, 0, time.UTC)
	if got := FormatClock(at, "Asia/Seoul"); got != "11:34" {
		t.Fatalf("FormatClock = %q", got)
	}
	if got := FormatStamp(at, "UTC"); got != "2026-12-27 02:34:29 UTC" {
		t.Fatalf("FormatStamp = %q", got)
	}
}
