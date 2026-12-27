package qsapi

import (
	"fmt"
	"strings"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
)

// LogInput is the frozen input for POST /cmd/log. The TUI freezes one of these
// before the first send and reuses its exact encoded bytes for every retry.
type LogInput struct {
	ID   string
	At   time.Time
	TZ   string
	Body string
	Kind string
}

// EncodeLogInput encodes LogInput as the EDN map required by POST /cmd/log:
// {:log/id #uuid ... :log/at #inst ... :log/tz ... :log/kind ... :log/body ...}
// The result is deterministic for a given input.
func EncodeLogInput(in LogInput) ([]byte, error) {
	id, err := edn.ParseUUID(in.ID)
	if err != nil {
		return nil, fmt.Errorf("log input: %w", err)
	}
	if in.At.IsZero() {
		return nil, fmt.Errorf("log input: :log/at is required")
	}
	if strings.TrimSpace(in.TZ) == "" {
		return nil, fmt.Errorf("log input: :log/tz is required")
	}
	if strings.TrimSpace(in.Body) == "" {
		return nil, fmt.Errorf("log input: :log/body must not be blank")
	}
	kind := in.Kind
	if kind == "" {
		kind = "entry"
	}
	if kind != "entry" && kind != "checkpoint" {
		return nil, fmt.Errorf("log input: :log/kind must be :entry or :checkpoint, got %q", kind)
	}
	m := edn.Map{}
	m.SetKeyword("log/id", id)
	m.SetKeyword("log/at", in.At)
	m.SetKeyword("log/tz", in.TZ)
	m.SetKeyword("log/kind", edn.Keyword(kind))
	m.SetKeyword("log/body", in.Body)
	return edn.EncodeBytes(m)
}
