package main

import (
	"bytes"
	"strings"
	"testing"
)

func envLookup(m map[string]string) func(string) (string, bool) {
	return func(key string) (string, bool) {
		v, ok := m[key]
		return v, ok
	}
}

func TestCredentialPairSeparatesRoles(t *testing.T) {
	t.Parallel()
	read, appendCred := credentialPair(envLookup(map[string]string{
		"QS_READ_TOKEN":   "READ_SECRET",
		"QS_APPEND_TOKEN": "APPEND_SECRET",
		"QS_TOKEN":        "SHARED_SECRET",
	}))
	if read.Token() != "READ_SECRET" || read.Source() != "env QS_READ_TOKEN" {
		t.Fatalf("read credential = %q source %q", read.Token(), read.Source())
	}
	if appendCred.Token() != "APPEND_SECRET" || appendCred.Source() != "env QS_APPEND_TOKEN" {
		t.Fatalf("append credential = %q source %q", appendCred.Token(), appendCred.Source())
	}
	// The shared QS_TOKEN is only a fallback for an unset role variable.
	read2, append2 := credentialPair(envLookup(map[string]string{
		"QS_READ_TOKEN": "READ_SECRET",
		"QS_TOKEN":      "SHARED_SECRET",
	}))
	if read2.Token() != "READ_SECRET" || append2.Token() != "SHARED_SECRET" || append2.Source() != "env QS_TOKEN" {
		t.Fatalf("fallback wiring = %q / %q", read2.Token(), append2.Token())
	}
}

func TestRunHelpAndVersionDoNotStartTUI(t *testing.T) {
	t.Parallel()
	var out, err bytes.Buffer
	if code := run([]string{"qs-tui", "--help"}, envLookup(map[string]string{"QS_READ_TOKEN": "READ_SECRET"}), &out, &err); code != 0 {
		t.Fatalf("--help exit code = %d, stderr=%s", code, err.String())
	}
	if !strings.Contains(out.String(), "QS_READ_TOKEN") || !strings.Contains(out.String(), "QS_APPEND_TOKEN") {
		t.Fatalf("help output missing credential documentation:\n%s", out.String())
	}
	if strings.Contains(out.String(), "READ_SECRET") {
		t.Fatalf("help leaked token: %s", out.String())
	}
	out.Reset()
	err.Reset()
	if code := run([]string{"qs-tui", "--version"}, envLookup(nil), &out, &err); code != 0 {
		t.Fatalf("--version exit code = %d", code)
	}
	if !strings.Contains(out.String(), "qs-tui "+version) {
		t.Fatalf("version output = %q", out.String())
	}
}

func TestRunRejectsInvalidConfiguration(t *testing.T) {
	t.Parallel()
	cases := []struct {
		name string
		args []string
		env  map[string]string
	}{
		{"bad tz", []string{"qs-tui", "--tz", "Bad/Zone"}, nil},
		{"bad flag", []string{"qs-tui", "--no-such-flag"}, nil},
		{"unexpected arg", []string{"qs-tui", "extra"}, nil},
		{"credential url", []string{"qs-tui", "--url", "http://user:password@example.test"}, nil},
		{"bad env tz", []string{"qs-tui"}, map[string]string{"QS_TZ": "Bad/Zone"}},
	}
	for _, tc := range cases {
		tc := tc
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			var out, err bytes.Buffer
			code := run(tc.args, envLookup(tc.env), &out, &err)
			if code != 2 {
				t.Fatalf("exit code = %d, stderr=%s", code, err.String())
			}
			if strings.Contains(err.String(), "password") || strings.Contains(err.String(), "READ_SECRET") {
				t.Fatalf("error leaked credential material: %s", err.String())
			}
		})
	}
}
