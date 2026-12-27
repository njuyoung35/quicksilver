package config

import (
	"errors"
	"io/fs"
	"os"
	"strings"
	"testing"
)

func lookup(pairs map[string]string) func(string) (string, bool) {
	return func(key string) (string, bool) {
		v, ok := pairs[key]
		return v, ok
	}
}

func files(pairs map[string]string) func(string) ([]byte, error) {
	return func(path string) ([]byte, error) {
		if v, ok := pairs[path]; ok {
			return []byte(v), nil
		}
		return nil, &fs.PathError{Op: "open", Path: path, Err: os.ErrNotExist}
	}
}

func TestDefaultsAndZoneDetection(t *testing.T) {
	t.Parallel()
	flags := FlagValues{}
	env := lookup(nil)
	r, err := Resolve(flags, env, files(nil), func() string { return "Asia/Seoul" })
	if err != nil {
		t.Fatal(err)
	}
	if r.URL != DefaultURL || r.Zone != "Asia/Seoul" || r.Exists {
		t.Fatalf("resolved = %+v", r)
	}
}

func TestPrecedence(t *testing.T) {
	t.Parallel()
	path := "/tmp/qs-config.edn"
	cfg := files(map[string]string{
		path: `{:url "http://file.example:1" :tz "Europe/Berlin"}`,
	})
	env := lookup(map[string]string{
		"QS_CONFIG": path,
		"QS_URL":    "http://env.example:2",
		"QS_TZ":     "America/New_York",
	})
	r, err := Resolve(FlagValues{}, env, cfg, func() string { return "UTC" })
	if err != nil {
		t.Fatal(err)
	}
	if r.URL != "http://env.example:2" || r.Zone != "America/New_York" || !r.Exists || r.ConfigPath != path {
		t.Fatalf("env over file failed: %+v", r)
	}
	r, err = Resolve(FlagValues{
		URL: "http://flag.example:3", URLSet: true,
		TZ: "Asia/Tokyo", TZSet: true,
	}, env, cfg, func() string { return "UTC" })
	if err != nil {
		t.Fatal(err)
	}
	if r.URL != "http://flag.example:3" || r.Zone != "Asia/Tokyo" {
		t.Fatalf("flag over env failed: %+v", r)
	}
}

func TestConfigFileOnlyURLAndTZ(t *testing.T) {
	t.Parallel()
	path := "/tmp/qs-config.edn"
	content := `{:url "https://qs.example"
 :tz "UTC"
 :token "CONFIG_SECRET_MUST_NOT_LEAK"
 :format :pretty
 :limit 10}`
	env := lookup(map[string]string{"QS_CONFIG": path})
	r, err := Resolve(FlagValues{}, env, files(map[string]string{path: content}), func() string { return "Asia/Seoul" })
	if err != nil {
		t.Fatal(err)
	}
	if r.URL != "https://qs.example" || r.Zone != "UTC" || !r.Exists {
		t.Fatalf("resolved = %+v", r)
	}
	if strings.Contains(r.ConfigPath, "CONFIG_SECRET") {
		t.Fatalf("unexpected secret in path: %s", r.ConfigPath)
	}
	// The token key must not be surfaced even when a later validation fails.
	bad := `{:url "https://qs.example" :tz "Not/AZone" :token "CONFIG_SECRET_MUST_NOT_LEAK"}`
	_, err = Resolve(FlagValues{}, env, files(map[string]string{path: bad}), func() string { return "UTC" })
	if err == nil {
		t.Fatal("invalid tz accepted")
	}
	if strings.Contains(err.Error(), "CONFIG_SECRET") {
		t.Fatalf("error leaked config token: %v", err)
	}
}

func TestFlagConfigPathWins(t *testing.T) {
	t.Parallel()
	env := lookup(map[string]string{"QS_CONFIG": "/tmp/env.edn"})
	cfg := files(map[string]string{
		"/tmp/env.edn":  `{:url "http://env-file:1"}`,
		"/tmp/flag.edn": `{:url "http://flag-file:1" :tz "Asia/Seoul"}`,
	})
	r, err := Resolve(FlagValues{Config: "/tmp/flag.edn", ConfigSet: true}, env, cfg, func() string { return "UTC" })
	if err != nil {
		t.Fatal(err)
	}
	if r.ConfigPath != "/tmp/flag.edn" || r.URL != "http://flag-file:1" || r.Zone != "Asia/Seoul" {
		t.Fatalf("resolved = %+v", r)
	}
}

func TestLoadFileMissingIsNotError(t *testing.T) {
	t.Parallel()
	v, err := LoadFile("/missing/config.edn", files(nil))
	if err != nil {
		t.Fatal(err)
	}
	if v.Exists || v.HasURL || v.HasTZ {
		t.Fatalf("values = %+v", v)
	}
}

func TestLoadFileErrors(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name string
		body string
	}{
		{"not a map", `[1 2 3]`},
		{"invalid edn", `{:url`},
		{"bad url type", `{:url 42}`},
		{"empty url", `{:url "   "}`},
		{"bad tz type", `{:tz :UTC}`},
		{"bad tz", `{:tz "Mars/Olympus"}`},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			path := "/tmp/bad.edn"
			_, err := LoadFile(path, files(map[string]string{path: tc.body}))
			if err == nil {
				t.Fatal("expected error")
			}
			if strings.Contains(err.Error(), tc.body) {
				t.Fatalf("error echoed file content: %v", err)
			}
		})
	}
	_, err := LoadFile("/tmp/unreadable.edn", func(string) ([]byte, error) {
		return nil, errors.New("permission denied")
	})
	if err == nil {
		t.Fatal("unreadable file accepted")
	}
}

func TestResolveValidation(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name  string
		flags FlagValues
		env   map[string]string
	}{
		{"empty flag url", FlagValues{URL: " ", URLSet: true}, nil},
		{"empty flag tz", FlagValues{TZ: " ", TZSet: true}, nil},
		{"empty flag config", FlagValues{Config: " ", ConfigSet: true}, nil},
		{"whitespace env url", FlagValues{}, map[string]string{"QS_URL": "   "}},
		{"bad env tz", FlagValues{}, map[string]string{"QS_TZ": "Bad/Zone"}},
		{"bad detected tz", FlagValues{}, nil},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			detect := func() string { return "UTC" }
			if tc.name == "bad detected tz" {
				detect = func() string { return "Also/Bad" }
			}
			_, err := Resolve(tc.flags, lookup(tc.env), files(nil), detect)
			if err == nil {
				t.Fatal("expected error")
			}
		})
	}
}

func TestDefaultPath(t *testing.T) {
	t.Parallel()
	if got := DefaultPath(lookup(map[string]string{"QS_CONFIG": "/tmp/a.edn"})); got != "/tmp/a.edn" {
		t.Fatalf("QS_CONFIG path = %q", got)
	}
	if got := DefaultPath(lookup(map[string]string{"XDG_CONFIG_HOME": "/xdg"})); got != "/xdg/quicksilver/config.edn" {
		t.Fatalf("XDG path = %q", got)
	}
	if got := DefaultPath(lookup(map[string]string{"HOME": "/home/u"})); got != "/home/u/.config/quicksilver/config.edn" {
		t.Fatalf("HOME path = %q", got)
	}
}
