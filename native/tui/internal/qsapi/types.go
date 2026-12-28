// Package qsapi is the HTTP/EDN client for the Quicksilver M4 HTTP gateway.
// It only performs read queries and the single append command used by the
// TUI. Planning interpretation belongs to the server or to the web/planning
// components and is deliberately absent here.
package qsapi

import (
	"fmt"
	"sort"
	"strings"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
)

// Role identifies which credential a request used.
type Role string

const (
	RoleRead   Role = "read"
	RoleAppend Role = "append"
)

// LogEntry is a normalized :log/* record from a query response.
type LogEntry struct {
	ID     string
	At     time.Time
	SysAt  time.Time
	HasSys bool
	TZ     string
	Day    string
	Kind   string
	Body   string
	Tags   []string
	Props  edn.Map
	Raw    edn.Map
}

// DayView is the :data of GET /q/today and GET /q/day/:day.
type DayView struct {
	Day          string
	ZoneID       string
	Focus        string
	HasFocus     bool
	DayEntity    edn.Map
	HasDayEntity bool
	Entries      []LogEntry
	Checkpoints  []LogEntry
	Retroactive  []LogEntry
	TXID         int64
	HasTXID      bool
}

// LensInfo is the :lens map returned by GET /q/horizon.
type LensInfo struct {
	ID   string
	Desc string
}

// Horizon is the :data of GET /q/horizon.
type Horizon struct {
	Lens     LensInfo
	AsOf     time.Time
	HasAsOf  bool
	Summary  edn.Map
	Items    []HorizonItem
	TXID     int64
	HasTXID  bool
	Raw      edn.Map
	RawItems []edn.Value
}

// HorizonItem is one server-projected horizon row. All judgment (tier, rank,
// flags, visibility) comes from the server response; these fields only carry
// it for display.
type HorizonItem struct {
	EntityID    string
	DisplaySign string
	Tier        string
	State       string
	Rule        string
	Flags       []string
	IdleDays    int64
	HasIdle     bool
	AgeDays     int64
	HasAge      bool
	DueInDays   float64
	HasDue      bool
	Raw         edn.Map
}

// RefResult is the :data of GET /q/refs?id=UUID.
type RefResult struct {
	Resolution edn.Map
	Keys       []edn.Value
	Logs       []LogEntry
	Count      int64
	HasCount   bool
	TXID       int64
	HasTXID    bool
}

// AppendOutcome is classified by the HTTP status the contract defines for
// POST /cmd/log.
type AppendOutcome string

const (
	OutcomeInserted AppendOutcome = "inserted"
	OutcomeSkipped  AppendOutcome = "skipped"
)

// AppendResult is the decoded result of POST /cmd/log.
type AppendResult struct {
	Status   int
	Outcome  AppendOutcome
	Inserted int64
	Skipped  int64
	Entries  []LogEntry
	TXID     int64
	HasTXID  bool
}

// ---------------------------------------------------------------------------
// Decoding helpers

func mapKeyword(m edn.Map, name string) (edn.Value, bool) {
	if m == nil {
		return nil, false
	}
	return m.GetKeyword(name)
}

func stringField(m edn.Map, name string) (string, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok {
		return "", false, nil
	}
	if v == nil {
		return "", false, nil
	}
	s, ok := v.(string)
	if !ok {
		return "", false, fmt.Errorf("field :%s is %T, want string", name, v)
	}
	return s, true, nil
}

func requiredString(m edn.Map, name string) (string, error) {
	s, ok, err := stringField(m, name)
	if err != nil {
		return "", err
	}
	if !ok {
		return "", fmt.Errorf("missing field :%s", name)
	}
	return s, nil
}

func keywordField(m edn.Map, name string) (string, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return "", false, nil
	}
	k, ok := v.(edn.Keyword)
	if !ok {
		return "", false, fmt.Errorf("field :%s is %T, want keyword", name, v)
	}
	return string(k), true, nil
}

func instantField(m edn.Map, name string) (time.Time, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return time.Time{}, false, nil
	}
	t, ok := v.(time.Time)
	if !ok {
		return time.Time{}, false, fmt.Errorf("field :%s is %T, want instant", name, v)
	}
	return t, true, nil
}

func intField(m edn.Map, name string) (int64, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return 0, false, nil
	}
	switch n := v.(type) {
	case int64:
		return n, true, nil
	case int:
		return int64(n), true, nil
	default:
		return 0, false, fmt.Errorf("field :%s is %T, want integer", name, v)
	}
}

func floatField(m edn.Map, name string) (float64, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return 0, false, nil
	}
	switch n := v.(type) {
	case float64:
		return n, true, nil
	case int64:
		return float64(n), true, nil
	default:
		return 0, false, fmt.Errorf("field :%s is %T, want number", name, v)
	}
}

func boolField(m edn.Map, name string) (bool, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return false, false, nil
	}
	b, ok := v.(bool)
	if !ok {
		return false, false, fmt.Errorf("field :%s is %T, want boolean", name, v)
	}
	return b, true, nil
}

func mapField(m edn.Map, name string) (edn.Map, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return nil, false, nil
	}
	mm, ok := v.(edn.Map)
	if !ok {
		return nil, false, fmt.Errorf("field :%s is %T, want map", name, v)
	}
	return mm, true, nil
}

func keywordSet(m edn.Map, name string) ([]string, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return nil, false, nil
	}
	var values []edn.Value
	switch s := v.(type) {
	case edn.Set:
		values = s.Elements()
	case edn.Vector:
		values = s
	case edn.List:
		values = s
	default:
		return nil, false, fmt.Errorf("field :%s is %T, want set of keywords", name, v)
	}
	out := make([]string, 0, len(values))
	for _, item := range values {
		k, ok := item.(edn.Keyword)
		if !ok {
			return nil, false, fmt.Errorf("field :%s contains %T, want keyword", name, item)
		}
		out = append(out, string(k))
	}
	sort.Strings(out)
	return out, true, nil
}

func sequenceField(m edn.Map, name string) ([]edn.Value, bool, error) {
	v, ok := mapKeyword(m, name)
	if !ok || v == nil {
		return nil, false, nil
	}
	switch s := v.(type) {
	case edn.Vector:
		return s, true, nil
	case edn.List:
		return s, true, nil
	default:
		return nil, false, fmt.Errorf("field :%s is %T, want vector", name, v)
	}
}

func metaTXID(m edn.Map) (int64, bool) {
	if m == nil {
		return 0, false
	}
	meta, ok := m.GetKeyword("meta")
	if !ok {
		return 0, false
	}
	mm, ok := meta.(edn.Map)
	if !ok {
		return 0, false
	}
	n, ok, err := intField(mm, "tx-id")
	if err != nil || !ok {
		return 0, false
	}
	return n, true
}

// decodeLogEntry decodes one normalized log entry. Fields required by the M4
// contract (:log/id, :log/at, :log/body) are mandatory; the remaining fields
// are accepted when present so that partial diagnostic fixtures still render.
func decodeLogEntry(v edn.Value) (LogEntry, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return LogEntry{}, fmt.Errorf("log entry is %T, want map", v)
	}
	idv, ok := m.GetKeyword("log/id")
	if !ok {
		return LogEntry{}, fmt.Errorf("log entry missing :log/id")
	}
	id, ok := idv.(edn.UUID)
	if !ok {
		return LogEntry{}, fmt.Errorf(":log/id is %T, want uuid", idv)
	}
	at, ok, err := instantField(m, "log/at")
	if err != nil {
		return LogEntry{}, err
	}
	if !ok {
		return LogEntry{}, fmt.Errorf("log entry %s missing :log/at", id)
	}
	body, ok, err := stringField(m, "log/body")
	if err != nil {
		return LogEntry{}, err
	}
	if !ok {
		return LogEntry{}, fmt.Errorf("log entry %s missing :log/body", id)
	}
	entry := LogEntry{
		ID:   id.String(),
		At:   at,
		Body: body,
		Raw:  m,
	}
	if v, ok, err := instantField(m, "log/sys-at"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.SysAt = v
		entry.HasSys = true
	}
	if v, ok, err := stringField(m, "log/tz"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.TZ = v
	}
	if v, ok, err := stringField(m, "log/day"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.Day = v
	}
	if v, ok, err := keywordField(m, "log/kind"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.Kind = v
	}
	if v, ok, err := keywordSet(m, "log/tags"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.Tags = v
	}
	if v, ok, err := mapField(m, "log/props"); err != nil {
		return LogEntry{}, err
	} else if ok {
		entry.Props = v
	}
	if entry.Props == nil {
		entry.Props = edn.Map{}
	}
	return entry, nil
}

func decodeLogList(v edn.Value) ([]LogEntry, error) {
	if v == nil {
		return nil, nil
	}
	var items []edn.Value
	switch seq := v.(type) {
	case edn.Vector:
		items = seq
	case edn.List:
		items = seq
	default:
		return nil, fmt.Errorf("log list is %T, want vector", v)
	}
	out := make([]LogEntry, 0, len(items))
	for i, item := range items {
		entry, err := decodeLogEntry(item)
		if err != nil {
			return nil, fmt.Errorf("log[%d]: %w", i, err)
		}
		out = append(out, entry)
	}
	return out, nil
}

// decodeDayView decodes the :data map of a day view.
func decodeDayView(v edn.Value, meta edn.Map) (*DayView, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return nil, fmt.Errorf("day view data is %T, want map", v)
	}
	day, err := requiredString(m, "day")
	if err != nil {
		return nil, err
	}
	zone, err := requiredString(m, "zone-id")
	if err != nil {
		return nil, err
	}
	view := &DayView{Day: day, ZoneID: zone}
	if v, ok, err := stringField(m, "focus"); err != nil {
		return nil, err
	} else if ok && v != "" {
		view.Focus = v
		view.HasFocus = true
	}
	if v, ok, err := mapField(m, "day-entity"); err != nil {
		return nil, err
	} else if ok {
		view.DayEntity = v
		view.HasDayEntity = true
	}
	if v, ok, err := sequenceField(m, "entries"); err != nil {
		return nil, err
	} else if ok {
		view.Entries, err = decodeLogList(edn.Vector(v))
		if err != nil {
			return nil, fmt.Errorf(":entries: %w", err)
		}
	}
	if v, ok, err := sequenceField(m, "checkpoints"); err != nil {
		return nil, err
	} else if ok {
		view.Checkpoints, err = decodeLogList(edn.Vector(v))
		if err != nil {
			return nil, fmt.Errorf(":checkpoints: %w", err)
		}
	}
	if v, ok, err := sequenceField(m, "retroactive-recorded"); err != nil {
		return nil, err
	} else if ok {
		view.Retroactive, err = decodeLogList(edn.Vector(v))
		if err != nil {
			return nil, fmt.Errorf(":retroactive-recorded: %w", err)
		}
	}
	view.TXID, view.HasTXID = metaTXID(meta)
	return view, nil
}

func decodeHorizonItem(v edn.Value) (HorizonItem, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return HorizonItem{}, fmt.Errorf("horizon item is %T, want map", v)
	}
	idv, ok := m.GetKeyword("entity/id")
	if !ok {
		return HorizonItem{}, fmt.Errorf("horizon item missing :entity/id")
	}
	id, ok := idv.(edn.UUID)
	if !ok {
		return HorizonItem{}, fmt.Errorf(":entity/id is %T, want uuid", idv)
	}
	item := HorizonItem{EntityID: id.String(), Raw: m}
	if v, ok, err := stringField(m, "facts/display-sign"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.DisplaySign = v
	}
	if v, ok, err := keywordField(m, "tier"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.Tier = v
	}
	if v, ok, err := keywordField(m, "ttt/state"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.State = v
	}
	if v, ok, err := keywordField(m, "ttt/rule"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.Rule = v
	}
	if v, ok, err := keywordSet(m, "flags"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.Flags = v
	}
	if v, ok, err := intField(m, "idle-days"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.IdleDays = v
		item.HasIdle = true
	}
	if v, ok, err := intField(m, "age-days"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.AgeDays = v
		item.HasAge = true
	}
	if v, ok, err := floatField(m, "due-in-days"); err != nil {
		return HorizonItem{}, err
	} else if ok {
		item.DueInDays = v
		item.HasDue = true
	}
	return item, nil
}

// decodeHorizon decodes the :data map of GET /q/horizon.
func decodeHorizon(v edn.Value, meta edn.Map) (*Horizon, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return nil, fmt.Errorf("horizon data is %T, want map", v)
	}
	h := &Horizon{Raw: m}
	if lens, ok, err := mapField(m, "lens"); err != nil {
		return nil, err
	} else if ok {
		h.Lens.ID, _, err = keywordField(lens, "lens/id")
		if err != nil {
			return nil, err
		}
		h.Lens.Desc, _, err = stringField(lens, "lens/desc")
		if err != nil {
			return nil, err
		}
	}
	if asOf, ok, err := instantField(m, "as-of"); err != nil {
		return nil, err
	} else if ok {
		h.AsOf = asOf
		h.HasAsOf = true
	}
	if summary, ok, err := mapField(m, "summary"); err != nil {
		return nil, err
	} else if ok {
		h.Summary = summary
	}
	items, ok, err := sequenceField(m, "items")
	if err != nil {
		return nil, err
	}
	if ok {
		h.RawItems = items
		h.Items = make([]HorizonItem, 0, len(items))
		for i, item := range items {
			decoded, err := decodeHorizonItem(item)
			if err != nil {
				return nil, fmt.Errorf("item[%d]: %w", i, err)
			}
			h.Items = append(h.Items, decoded)
		}
	}
	h.TXID, h.HasTXID = metaTXID(meta)
	return h, nil
}

// decodeRefResult decodes the :data map of GET /q/refs.
func decodeRefResult(v edn.Value, meta edn.Map) (*RefResult, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return nil, fmt.Errorf("refs data is %T, want map", v)
	}
	r := &RefResult{}
	if resolution, ok, err := mapField(m, "resolution"); err != nil {
		return nil, err
	} else if ok {
		r.Resolution = resolution
	}
	if keys, ok, err := sequenceField(m, "keys"); err != nil {
		return nil, err
	} else if ok {
		r.Keys = keys
	}
	if logs, ok, err := sequenceField(m, "logs"); err != nil {
		return nil, err
	} else if ok {
		r.Logs, err = decodeLogList(edn.Vector(logs))
		if err != nil {
			return nil, fmt.Errorf(":logs: %w", err)
		}
	}
	if count, ok, err := intField(m, "count"); err != nil {
		return nil, err
	} else if ok {
		r.Count = count
		r.HasCount = true
	}
	r.TXID, r.HasTXID = metaTXID(meta)
	return r, nil
}

func decodeAppendResult(v edn.Value, status int, meta edn.Map) (*AppendResult, error) {
	m, ok := v.(edn.Map)
	if !ok {
		return nil, fmt.Errorf("append data is %T, want map", v)
	}
	inserted, ok, err := intField(m, "inserted")
	if err != nil {
		return nil, err
	}
	if !ok {
		return nil, fmt.Errorf("append data missing :inserted")
	}
	skipped, ok, err := intField(m, "skipped")
	if err != nil {
		return nil, err
	}
	if !ok {
		return nil, fmt.Errorf("append data missing :skipped")
	}
	if status == 201 {
		if inserted != 1 || skipped != 0 {
			return nil, fmt.Errorf("201 append response requires :inserted 1 and :skipped 0")
		}
	} else if status == 200 {
		if inserted != 0 || skipped != 1 {
			return nil, fmt.Errorf("200 append response requires :inserted 0 and :skipped 1")
		}
	}
	result := &AppendResult{
		Status:   status,
		Inserted: inserted,
		Skipped:  skipped,
	}
	if status == 201 {
		result.Outcome = OutcomeInserted
	} else {
		result.Outcome = OutcomeSkipped
	}
	if entries, ok, err := sequenceField(m, "entries"); err != nil {
		return nil, err
	} else if ok {
		result.Entries, err = decodeLogList(edn.Vector(entries))
		if err != nil {
			return nil, fmt.Errorf(":entries: %w", err)
		}
	}
	if status == 200 && len(result.Entries) != 0 {
		return nil, fmt.Errorf("200 append response must have empty :entries")
	}
	if status == 201 && len(result.Entries) > 1 {
		return nil, fmt.Errorf("201 append response has more than one entry")
	}
	result.TXID, result.HasTXID = metaTXID(meta)
	return result, nil
}

// KeywordName returns the name of a keyword-valued field for tolerant display
// of arbitrary server maps.
func KeywordName(v edn.Value) (string, bool) {
	k, ok := v.(edn.Keyword)
	return string(k), ok
}

// ValueString renders an arbitrary EDN value compactly for diagnostics. It is
// not a substitute for the display sanitizer: callers must sanitize before
// sending text to a terminal.
func ValueString(v edn.Value) string {
	s, err := edn.Encode(v)
	if err != nil {
		return fmt.Sprintf("<%T>", v)
	}
	return s
}

// StringValue returns a string field's raw value or false.
func StringValue(v edn.Value) (string, bool) {
	s, ok := v.(string)
	return s, ok
}

// PrettyKeywordSet renders a keyword list as comma separated names without
// leading colons for compact labels.
func PrettyKeywordSet(names []string) string {
	if len(names) == 0 {
		return ""
	}
	return strings.Join(names, ",")
}
