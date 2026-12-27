package app

import "strings"

// Credential resolves one role's token. Precedence is in-memory value, then
// the role-specific environment variable, then the shared QS_TOKEN fallback.
// Token values are unexported and are never rendered or included in errors.
type Credential struct {
	memory      string
	roleToken   string
	roleName    string
	sharedToken string
	sharedName  string
}

// NewCredential builds a credential source for one role. Empty and
// whitespace-only tokens are treated as absent.
func NewCredential(roleToken, roleName, sharedToken, sharedName string) Credential {
	return Credential{
		roleToken:   strings.TrimSpace(roleToken),
		roleName:    roleName,
		sharedToken: strings.TrimSpace(sharedToken),
		sharedName:  sharedName,
	}
}

// Token returns the effective token, which may be empty when no credential is
// configured. The HTTP client still sends the request so an auth-disabled
// server works and an auth-enabled server can answer 401 with its reason.
func (c Credential) Token() string {
	if c.memory != "" {
		return c.memory
	}
	if c.roleToken != "" {
		return c.roleToken
	}
	return c.sharedToken
}

// Source describes where the effective token comes from without exposing it.
func (c Credential) Source() string {
	switch {
	case c.memory != "":
		return "memory (not persisted)"
	case c.roleToken != "":
		return "env " + sourceName(c.roleName)
	case c.sharedToken != "":
		return "env " + sourceName(c.sharedName)
	default:
		return "missing"
	}
}

// SourceShort is the compact header form.
func (c Credential) SourceShort() string {
	switch {
	case c.memory != "":
		return "mem"
	case c.roleToken != "" || c.sharedToken != "":
		return "env"
	default:
		return "none"
	}
}

// SetMemory stores a replacement token for the current process only.
func (c *Credential) SetMemory(token string) {
	c.memory = strings.TrimSpace(token)
}

// ClearMemory removes the in-memory override so environment fallback applies.
func (c *Credential) ClearMemory() {
	c.memory = ""
}

func sourceName(name string) string {
	if name == "" {
		return "token"
	}
	return name
}
