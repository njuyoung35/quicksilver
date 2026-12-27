// Package resume projects Resume candidates from explicit :planning/resume log
// props. It performs no planning inference: logs without that explicit prop
// are ignored, and missing values are left missing rather than being guessed
// from completion, outcome, expected effort or body text.
package resume

import (
	"sort"
	"strings"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

const (
	// PropResume is the explicit resume memo key.
	PropResume = "planning/resume"
	// PropSpentMin is the recorded actual effort key, when present.
	PropSpentMin = "planning/spent-min"
	// PropOutcome is the recorded outcome key, when present.
	PropOutcome = "planning/outcome"
)

// Prop is one explicit :planning/* property carried by a source log.
type Prop struct {
	Name  string // full keyword name without the leading colon
	Value edn.Value
}

// Note is one Resume candidate: a source log whose props explicitly contain
// :planning/resume. Resume, SpentMin and Outcome hold raw recorded values.
type Note struct {
	Log        qsapi.LogEntry
	Resume     edn.Value
	HasSpent   bool
	SpentMin   edn.Value
	HasOutcome bool
	Outcome    edn.Value

	// Extra contains other explicit :planning/* props, such as a
	// :planning/target or :planning/evidence a writer chose to record. The
	// TUI displays them verbatim and does not interpret them.
	Extra []Prop
}

// Projection is the result of scanning the full log vector.
type Projection struct {
	Notes   []Note
	Scanned int
	HasLogs bool
}

// Project derives Resume candidates from logs. Only logs whose :log/props map
// contains a non-nil :planning/resume value are included. Notes are sorted by
// source log time (newest first), then system time, then ID, all descending.
func Project(logs []qsapi.LogEntry) Projection {
	p := Projection{Scanned: len(logs), HasLogs: len(logs) > 0}
	for _, log := range logs {
		if log.Props == nil {
			continue
		}
		resumeValue, ok := log.Props.GetKeyword(PropResume)
		if !ok || resumeValue == nil {
			continue
		}
		note := Note{Log: log, Resume: resumeValue}
		if v, ok := log.Props.GetKeyword(PropSpentMin); ok && v != nil {
			note.SpentMin = v
			note.HasSpent = true
		}
		if v, ok := log.Props.GetKeyword(PropOutcome); ok && v != nil {
			note.Outcome = v
			note.HasOutcome = true
		}
		for _, entry := range log.Props.Entries() {
			// Props keys are keywords at the domain boundary. Ignore
			// non-keyword keys (they cannot be :planning/* props).
			if !strings.HasPrefix(entry.Key, ":planning/") {
				continue
			}
			name := strings.TrimPrefix(entry.Key, ":")
			switch name {
			case PropResume, PropSpentMin, PropOutcome:
				continue
			}
			note.Extra = append(note.Extra, Prop{Name: name, Value: entry.Value})
		}
		sort.SliceStable(note.Extra, func(i, j int) bool { return note.Extra[i].Name < note.Extra[j].Name })
		p.Notes = append(p.Notes, note)
	}
	sort.SliceStable(p.Notes, func(i, j int) bool {
		a, b := p.Notes[i], p.Notes[j]
		if !a.Log.At.Equal(b.Log.At) {
			return a.Log.At.After(b.Log.At)
		}
		if !a.Log.SysAt.Equal(b.Log.SysAt) {
			return a.Log.SysAt.After(b.Log.SysAt)
		}
		return a.Log.ID > b.Log.ID
	})
	return p
}

// Text renders a recorded value for display: strings verbatim, everything else
// as compact EDN. Callers must still apply the terminal sanitizer.
func Text(v edn.Value) string {
	if s, ok := v.(string); ok {
		return s
	}
	if v == nil {
		return ""
	}
	return qsapi.ValueString(v)
}
