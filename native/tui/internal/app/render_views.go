package app

import (
	"fmt"
	"strings"

	"github.com/charmbracelet/lipgloss"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/resume"
	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

func summaryInt(h *qsapi.Horizon, key string) (int64, bool) {
	if h == nil || h.Summary == nil {
		return 0, false
	}
	v, ok := h.Summary.GetKeyword(key)
	if !ok {
		return 0, false
	}
	switch n := v.(type) {
	case int64:
		return n, true
	case int:
		return int64(n), true
	default:
		return 0, false
	}
}

func summaryBool(h *qsapi.Horizon, key string) (bool, bool) {
	if h == nil || h.Summary == nil {
		return false, false
	}
	v, ok := h.Summary.GetKeyword(key)
	if !ok {
		return false, false
	}
	b, ok := v.(bool)
	return b, ok
}

func (m *Model) renderErrorBlock(err *qsapi.APIError, addRetryHint bool) []string {
	lines := errorLines(err, m.url)
	parts := make([]styledText, 0, len(lines)+2)
	for i, line := range lines {
		style := m.theme.Body
		if i == 0 {
			style = m.theme.Error
		}
		parts = append(parts, styledText{text: line, style: style})
	}
	if addRetryHint {
		parts = append(parts, styledText{text: "", style: m.theme.Body})
		parts = append(parts, styledText{text: "Press s for settings or Ctrl+R to retry.", style: m.theme.Muted})
	}
	return m.renderMessage(parts)
}

func (m *Model) loadingMessage(text string) []string {
	return m.renderMessage([]styledText{{text: text, style: m.theme.Info}})
}

func (m *Model) renderTodayContent() []string {
	if m.today.loading {
		text := "Loading Today..."
		if !m.today.isToday && m.today.day != "" {
			text = "Loading " + m.today.day + "..."
		}
		return m.loadingMessage(text)
	}
	if m.today.err != nil {
		return m.renderErrorBlock(m.today.err, true)
	}
	view := m.today.view
	if view == nil {
		return m.loadingMessage("No Today data loaded. Press Ctrl+R to reload.")
	}
	sources := todaySources(view)
	if len(sources) == 0 {
		return m.renderTodayEmpty(view)
	}
	rows := m.todayRows(view)
	sel := m.today.sel
	if sel < 0 || sel >= len(sources) {
		sel = 0
	}
	selRow := rowIndexForItem(rows, sel)
	src := sources[sel]
	if m.geom.ListWidth > 0 {
		height := m.geom.ContentHeight
		left := m.renderListRows(rows, sel, selRow, m.geom.ListWidth, height)
		right := m.renderTodayBody(src, m.geom.BodyWidth, height)
		return joinSplit(left, right, m.geom.ContentHeight, m.theme.Muted)
	}
	left := m.renderListRows(rows, sel, selRow, m.geom.Width, m.geom.ListHeight)
	right := m.renderTodayBody(src, m.geom.Width, m.geom.BodyHeight)
	out := make([]string, 0, m.geom.ContentHeight)
	out = append(out, left...)
	if m.geom.DividerRows > 0 {
		out = append(out, m.theme.Muted.Render(strings.Repeat("-", m.geom.Width)))
	}
	out = append(out, right...)
	return out
}

func (m *Model) renderTodayEmpty(view *qsapi.DayView) []string {
	parts := []styledText{
		{text: fmt.Sprintf("No logs recorded for %s in %s.", view.Day, view.ZoneID), style: m.theme.Body},
	}
	if view.HasFocus {
		parts = append(parts, styledText{text: "Day focus: " + sanitize.SingleLine(view.Focus), style: m.theme.Body})
	}
	if !m.includeRetro {
		parts = append(parts, styledText{text: "Retroactive-recorded logs were not requested. Press i to include them.", style: m.theme.Muted})
	}
	parts = append(parts, styledText{
		text:  "An empty day means no logs were returned; it does not establish that time was available.",
		style: m.theme.Muted,
	})
	return m.renderMessage(parts)
}

func (m *Model) todayRows(view *qsapi.DayView) []listRow {
	sources := todaySources(view)
	var rows []listRow
	item := 0
	for _, group := range dayGroups {
		count := group.count(view)
		if count == 0 {
			continue
		}
		rows = append(rows, listRow{text: fmt.Sprintf("%s (%d)", group.String(), count), header: true, item: -1})
		for _, src := range sources {
			if src.group != group {
				continue
			}
			zone := logZone(src.log)
			clock := tz.FormatClock(src.log.At, zone)
			title := sanitize.SingleLine(src.log.Body)
			if title == "" {
				title = "(empty)"
			}
			text := group.marker() + clock + " " + title
			rows = append(rows, listRow{text: text, item: item})
			item++
		}
	}
	return rows
}

func logZone(log qsapi.LogEntry) string {
	if log.TZ != "" {
		return log.TZ
	}
	return "UTC"
}

func (m *Model) renderTodayBody(src daySource, width, height int) []string {
	var parts []styledText
	zone := logZone(src.log)
	parts = append(parts, styledText{
		text:  fmt.Sprintf("%s | %s %s", src.group.title(), tz.FormatClock(src.log.At, zone), zone),
		style: m.theme.BodyTitle,
	})
	if m.geom.Mode != layout.ModeCompact {
		parts = append(parts, styledText{text: "ID: " + src.log.ID, style: m.theme.Body})
		parts = append(parts, styledText{text: "At: " + tz.FormatStamp(src.log.At, zone) + " (" + zone + ")", style: m.theme.Body})
		if src.log.HasSys {
			parts = append(parts, styledText{text: "Recorded: " + tz.FormatStamp(src.log.SysAt, zone), style: m.theme.Muted})
		}
		if len(src.log.Tags) > 0 {
			parts = append(parts, styledText{text: "Tags: " + strings.Join(src.log.Tags, ", "), style: m.theme.Muted})
		}
	}
	parts = append(parts, styledText{text: "", style: m.theme.Body})
	body := sanitize.Display(src.log.Body)
	if strings.TrimSpace(body) == "" {
		body = "(empty)"
	}
	parts = append(parts, styledText{text: body, style: m.theme.Body})
	if m.geom.ShowExtendedMeta && src.log.Props != nil && src.log.Props.Len() > 0 {
		parts = append(parts, styledText{text: "", style: m.theme.Body})
		parts = append(parts, styledText{text: "Props", style: m.theme.Label})
		for _, entry := range src.log.Props.Entries() {
			text := sanitize.SingleLine(entry.Key) + " " + sanitize.Display(qsapi.ValueString(entry.Value))
			parts = append(parts, styledText{text: text, style: m.theme.Body})
		}
	}
	wrapped := wrapStyledLines(parts, width)
	wrapped = clipPaneWithHint(wrapped, height, paneLine{text: "... Enter: full source log", style: m.theme.Muted})
	return fitPane(wrapped, width, height)
}

func (m *Model) renderListRows(rows []listRow, selectedItem, selectedRow, width, height int) []string {
	if height <= 0 {
		return nil
	}
	start, end := layout.ListWindow(len(rows), selectedRow, height)
	lines := make([]paneLine, 0, end-start)
	for i := start; i < end; i++ {
		row := rows[i]
		prefix := "  "
		style := m.theme.ListItem
		switch {
		case row.header:
			style = m.theme.ListHeader
		case row.item == selectedItem:
			prefix = "> "
			style = m.theme.Selected
		}
		lines = append(lines, paneLine{text: prefix + row.text, style: style})
	}
	return fitPane(lines, width, height)
}

func joinSplit(left, right []string, height int, style lipgloss.Style) []string {
	out := make([]string, 0, height)
	sep := style.Render("|")
	for i := 0; i < height; i++ {
		l, r := "", ""
		if i < len(left) {
			l = left[i]
		}
		if i < len(right) {
			r = right[i]
		}
		out = append(out, l+sep+r)
	}
	return out
}

func (m *Model) renderHorizonContent() []string {
	if m.horizon.loading {
		return m.loadingMessage("Loading Horizon (lens " + m.horizon.lens + ")...")
	}
	if m.horizon.err != nil {
		return m.renderErrorBlock(m.horizon.err, true)
	}
	data := m.horizon.data
	if data == nil {
		return m.loadingMessage("No Horizon data loaded. Press Ctrl+R to reload.")
	}
	if len(data.Items) == 0 {
		parts := []styledText{
			{text: fmt.Sprintf("No items for lens %s.", m.horizon.lens), style: m.theme.Body},
		}
		if data.Lens.Desc != "" {
			parts = append(parts, styledText{text: data.Lens.Desc, style: m.theme.Muted})
		}
		return m.renderMessage(parts)
	}
	rows := make([]listRow, 0, len(data.Items))
	for i, item := range data.Items {
		sign := sanitize.SingleLine(item.DisplaySign)
		if sign == "" {
			sign = shortID(item.EntityID)
		}
		tier := item.Tier
		if tier == "" {
			tier = "?"
		}
		rows = append(rows, listRow{text: tier + " " + sign, item: i})
	}
	sel := m.horizon.sel
	if sel < 0 || sel >= len(data.Items) {
		sel = 0
	}
	selRow := rowIndexForItem(rows, sel)
	item := data.Items[sel]
	if m.geom.ListWidth > 0 {
		height := m.geom.ContentHeight
		left := m.renderListRows(rows, sel, selRow, m.geom.ListWidth, height)
		right := m.renderHorizonBody(item, m.geom.BodyWidth, height)
		return joinSplit(left, right, m.geom.ContentHeight, m.theme.Muted)
	}
	left := m.renderListRows(rows, sel, selRow, m.geom.Width, m.geom.ListHeight)
	right := m.renderHorizonBody(item, m.geom.Width, m.geom.BodyHeight)
	out := make([]string, 0, m.geom.ContentHeight)
	out = append(out, left...)
	if m.geom.DividerRows > 0 {
		out = append(out, m.theme.Muted.Render(strings.Repeat("-", m.geom.Width)))
	}
	out = append(out, right...)
	return out
}

func (m *Model) renderHorizonBody(item qsapi.HorizonItem, width, height int) []string {
	var parts []styledText
	tier := item.Tier
	if tier == "" {
		tier = "?"
	}
	parts = append(parts, styledText{text: "Tier: " + tier + " | Rank: " + rawRank(item.Raw), style: m.theme.BodyTitle})
	sign := sanitize.SingleLine(item.DisplaySign)
	if sign == "" {
		sign = "(no display sign)"
	}
	parts = append(parts, styledText{text: "Sign: " + sign, style: m.theme.Body})
	parts = append(parts, styledText{text: "ID: " + item.EntityID, style: m.theme.Body})
	stateRule := "State: :" + valueOrQuestion(item.State) + " | Rule: :" + valueOrQuestion(item.Rule)
	parts = append(parts, styledText{text: stateRule, style: m.theme.Body})
	flags := "(none)"
	if len(item.Flags) > 0 {
		flags = strings.Join(item.Flags, ", ")
	}
	parts = append(parts, styledText{text: "Flags: " + flags, style: m.theme.Body})
	metrics := []string{}
	if item.HasIdle {
		metrics = append(metrics, fmt.Sprintf("idle %dd", item.IdleDays))
	} else {
		metrics = append(metrics, "idle -")
	}
	if item.HasAge {
		metrics = append(metrics, fmt.Sprintf("age %dd", item.AgeDays))
	} else {
		metrics = append(metrics, "age -")
	}
	if item.HasDue {
		metrics = append(metrics, fmt.Sprintf("due in %.2fd", item.DueInDays))
	} else {
		metrics = append(metrics, "due in -")
	}
	parts = append(parts, styledText{text: strings.Join(metrics, " | "), style: m.theme.Body})
	if count, ok := rawInt(item.Raw, "facts/mention-count-30d"); ok {
		parts = append(parts, styledText{text: fmt.Sprintf("Mentions (30d): %d", count), style: m.theme.Body})
	}
	if tagText, ok := rawTagList(item.Raw, "facts/tags"); ok {
		parts = append(parts, styledText{text: "Tags: " + tagText, style: m.theme.Body})
	}
	if m.geom.ShowExtendedMeta {
		known := map[string]bool{
			":entity/id": true, ":facts/display-sign": true, ":tier": true,
			":ttt/state": true, ":ttt/rule": true, ":flags": true,
			":idle-days": true, ":age-days": true, ":due-in-days": true,
			":facts/mention-count-30d": true, ":facts/tags": true,
		}
		other := []styledText{}
		for _, entry := range item.Raw.Entries() {
			if known[entry.Key] {
				continue
			}
			other = append(other, styledText{
				text:  sanitize.SingleLine(entry.Key) + " " + sanitize.Display(qsapi.ValueString(entry.Value)),
				style: m.theme.Body,
			})
		}
		if len(other) > 0 {
			parts = append(parts, styledText{text: "", style: m.theme.Body})
			parts = append(parts, styledText{text: "Other facts", style: m.theme.Label})
			parts = append(parts, other...)
		}
	}
	parts = append(parts, styledText{text: "", style: m.theme.Body})
	parts = append(parts, styledText{text: "Enter: load anchor references (GET /q/refs?id=" + item.EntityID + ")", style: m.theme.Muted})
	wrapped := wrapStyledLines(parts, width)
	wrapped = clipPaneWithHint(wrapped, height, paneLine{text: "... Enter: load anchor references", style: m.theme.Muted})
	return fitPane(wrapped, width, height)
}

func valueOrQuestion(s string) string {
	if s == "" {
		return "?"
	}
	return s
}

func rawRank(raw edn.Map) string {
	if n, ok := rawInt(raw, "rank"); ok {
		return fmt.Sprintf("%d", n)
	}
	return "?"
}

func rawInt(raw edn.Map, key string) (int64, bool) {
	if raw == nil {
		return 0, false
	}
	v, ok := raw.GetKeyword(key)
	if !ok || v == nil {
		return 0, false
	}
	switch n := v.(type) {
	case int64:
		return n, true
	case int:
		return int64(n), true
	default:
		return 0, false
	}
}

func rawTagList(raw edn.Map, key string) (string, bool) {
	if raw == nil {
		return "", false
	}
	v, ok := raw.GetKeyword(key)
	if !ok || v == nil {
		return "", false
	}
	var values []edn.Value
	switch s := v.(type) {
	case edn.Set:
		values = s.Elements()
	case edn.Vector:
		values = s
	default:
		return "", false
	}
	names := make([]string, 0, len(values))
	for _, value := range values {
		if keyword, ok := value.(edn.Keyword); ok {
			names = append(names, string(keyword))
		} else {
			names = append(names, qsapi.ValueString(value))
		}
	}
	return strings.Join(names, ", "), true
}

func (m *Model) renderResumeContent() []string {
	if m.resume.loading {
		return m.loadingMessage("Loading logs for Resume...")
	}
	if m.resume.err != nil {
		return m.renderErrorBlock(m.resume.err, true)
	}
	if !m.resume.loaded {
		return m.loadingMessage("Resume has not been loaded. Press r.")
	}
	if !m.resume.proj.HasLogs {
		return m.renderMessage([]styledText{{text: "No logs have been recorded yet.", style: m.theme.Body}})
	}
	if len(m.resume.proj.Notes) == 0 {
		return m.renderMessage([]styledText{
			{text: fmt.Sprintf("No explicit :planning/resume prop was found in %d logs.", m.resume.proj.Scanned), style: m.theme.Body},
			{text: "", style: m.theme.Body},
			{text: "The TUI does not infer completion or compare expected and actual effort from other logs.", style: m.theme.Muted},
		})
	}
	rows := make([]listRow, 0, len(m.resume.proj.Notes))
	for i, note := range m.resume.proj.Notes {
		text := resumeRowText(note)
		rows = append(rows, listRow{text: text, item: i})
	}
	sel := m.resume.sel
	if sel < 0 || sel >= len(m.resume.proj.Notes) {
		sel = 0
	}
	selRow := rowIndexForItem(rows, sel)
	note := m.resume.proj.Notes[sel]
	if m.geom.ListWidth > 0 {
		height := m.geom.ContentHeight
		left := m.renderListRows(rows, sel, selRow, m.geom.ListWidth, height)
		right := m.renderResumeBody(note, m.geom.BodyWidth, height)
		return joinSplit(left, right, m.geom.ContentHeight, m.theme.Muted)
	}
	left := m.renderListRows(rows, sel, selRow, m.geom.Width, m.geom.ListHeight)
	right := m.renderResumeBody(note, m.geom.Width, m.geom.BodyHeight)
	out := make([]string, 0, m.geom.ContentHeight)
	out = append(out, left...)
	if m.geom.DividerRows > 0 {
		out = append(out, m.theme.Muted.Render(strings.Repeat("-", m.geom.Width)))
	}
	out = append(out, right...)
	return out
}

func resumeRowText(note resume.Note) string {
	zone := logZone(note.Log)
	stamp := note.Log.At.In(tz.Location(zone)).Format("01-02 15:04")
	text := sanitize.SingleLine(resume.Text(note.Resume))
	if text == "" {
		text = "(empty resume memo)"
	}
	return stamp + " " + text
}

func (m *Model) renderResumeBody(note resume.Note, width, height int) []string {
	var parts []styledText
	parts = append(parts, styledText{text: "Resume note", style: m.theme.BodyTitle})
	text := resume.Text(note.Resume)
	if strings.TrimSpace(text) == "" {
		text = "(empty resume memo)"
	}
	parts = append(parts, styledText{text: "Resume: " + text, style: m.theme.Body})
	zone := logZone(note.Log)
	parts = append(parts, styledText{text: "Source: " + tz.FormatStamp(note.Log.At, zone) + " (" + zone + ") | " + note.Log.ID, style: m.theme.Body})
	if note.HasSpent {
		parts = append(parts, styledText{text: "Spent: " + resume.Text(note.SpentMin), style: m.theme.Body})
	}
	if note.HasOutcome {
		parts = append(parts, styledText{text: "Outcome: " + resume.Text(note.Outcome), style: m.theme.Body})
	}
	if len(note.Extra) > 0 {
		parts = append(parts, styledText{text: "Target / evidence (explicit props):", style: m.theme.Label})
		for _, prop := range note.Extra {
			parts = append(parts, styledText{
				text:  ":" + prop.Name + " = " + sanitize.Display(qsapi.ValueString(prop.Value)),
				style: m.theme.Body,
			})
		}
	} else {
		parts = append(parts, styledText{text: "Target / evidence: (no explicit planning props recorded)", style: m.theme.Muted})
	}
	if m.geom.ShowExtendedMeta {
		if note.Log.HasSys {
			parts = append(parts, styledText{text: "Recorded: " + tz.FormatStamp(note.Log.SysAt, zone), style: m.theme.Muted})
		}
		if len(note.Log.Tags) > 0 {
			parts = append(parts, styledText{text: "Tags: " + strings.Join(note.Log.Tags, ", "), style: m.theme.Muted})
		}
	}
	parts = append(parts, styledText{text: "", style: m.theme.Body})
	parts = append(parts, styledText{text: "Source log body", style: m.theme.Label})
	body := sanitize.Display(note.Log.Body)
	if strings.TrimSpace(body) == "" {
		body = "(empty)"
	}
	parts = append(parts, styledText{text: body, style: m.theme.Body})
	wrapped := wrapStyledLines(parts, width)
	wrapped = clipPaneWithHint(wrapped, height, paneLine{text: "... Enter: full source log", style: m.theme.Muted})
	return fitPane(wrapped, width, height)
}
