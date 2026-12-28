package app

import (
	"strings"
	"testing"
)

func TestCredentialPrecedenceAndSources(t *testing.T) {
	t.Parallel()
	c := NewCredential("", "QS_READ_TOKEN", "SHARED_SECRET", "QS_TOKEN")
	if c.Token() != "SHARED_SECRET" || c.Source() != "env QS_TOKEN" || c.SourceShort() != "env" {
		t.Fatalf("shared fallback = %q source %q short %q", c.Token(), c.Source(), c.SourceShort())
	}
	role := NewCredential("ROLE_SECRET", "QS_READ_TOKEN", "SHARED_SECRET", "QS_TOKEN")
	if role.Token() != "ROLE_SECRET" || role.Source() != "env QS_READ_TOKEN" {
		t.Fatalf("role env = %q source %q", role.Token(), role.Source())
	}
	role.SetMemory("MEMORY_SECRET")
	if role.Token() != "MEMORY_SECRET" || role.Source() != "memory (not persisted)" || role.SourceShort() != "mem" {
		t.Fatalf("memory = %q source %q", role.Token(), role.Source())
	}
	for _, source := range []string{role.Source(), role.SourceShort()} {
		for _, secret := range []string{"MEMORY_SECRET", "ROLE_SECRET", "SHARED_SECRET"} {
			if strings.Contains(source, secret) {
				t.Fatalf("source leaked secret: %q", source)
			}
		}
	}
	role.ClearMemory()
	if role.Token() != "ROLE_SECRET" || role.Source() != "env QS_READ_TOKEN" {
		t.Fatalf("fallback after clear = %q source %q", role.Token(), role.Source())
	}
	empty := NewCredential("   ", "QS_READ_TOKEN", "\t", "QS_TOKEN")
	if empty.Token() != "" || empty.Source() != "missing" || empty.SourceShort() != "none" {
		t.Fatalf("missing credential = %q source %q short %q", empty.Token(), empty.Source(), empty.SourceShort())
	}
	// Read and append credentials are separate objects with separate shared
	// fallbacks and role variables.
	read := NewCredential("READ_ROLE", "QS_READ_TOKEN", "SHARED", "QS_TOKEN")
	appendCred := NewCredential("", "QS_APPEND_TOKEN", "SHARED", "QS_TOKEN")
	if read.Token() != "READ_ROLE" || appendCred.Token() != "SHARED" {
		t.Fatalf("role separation = %q / %q", read.Token(), appendCred.Token())
	}
	appendCred.SetMemory("APPEND_MEMORY")
	if read.Token() != "READ_ROLE" || appendCred.Token() != "APPEND_MEMORY" {
		t.Fatalf("memory leaked between roles: %q / %q", read.Token(), appendCred.Token())
	}
}
