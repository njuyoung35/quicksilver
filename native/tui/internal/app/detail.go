package app

import (
	"context"
	"fmt"
	"strings"

	"github.com/charmbracelet/bubbles/viewport"
	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/layout"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
	"github.com/njuyoung35/quicksilver/native/tui/internal/textw"
	"github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

func (m *Model) openLogDetail(log qsapi.LogEntry) tea.Cmd {
	title := "Source log | " + log.ID
	m.overlay = overlayDetail
	m.detail = detailState{kind: detailLog, title: title, log: &log, seq: m.nextSeq()}
	m.detail.vp = viewport.New(viewportWidth(m.geom), viewportHeight(m.geom))
	m.detail.vp.YOffset = 0
	m.refreshDetailContent()
	return nil
}

func (m *Model) openRefsDetail(item qsapi.HorizonItem) tea.Cmd {
	title := "Anchor refs | " + item.EntityID
	if item.DisplaySign != "" {
		title = "Anchor refs | " + sanitize.SingleLine(item.DisplaySign) + " | " + item.EntityID
	}
	m.overlay = overlayDetail
	m.detail = detailState{
		kind:     detailRefs,
		title:    title,
		entityID: item.EntityID,
		loading:  true,
		seq:      m.nextSeq(),
	}
	m.detail.vp = viewport.New(viewportWidth(m.geom), viewportHeight(m.geom))
	m.detail.vp.YOffset = 0
	m.refreshDetailContent()
	seq := m.detail.seq
	token := m.readCred.Token()
	entityID := item.EntityID
	client := m.client
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), requestTimeout)
		defer cancel()
		refs, apiErr := client.Refs(ctx, token, entityID)
		if apiErr != nil {
			return refsFailedMsg{seq: seq, err: apiErr}
		}
		return refsLoadedMsg{seq: seq, refs: refs}
	}
}

func (m *Model) handleDetailKey(msg tea.KeyMsg) tea.Cmd {
	if msg.Type == tea.KeyEsc {
		m.overlay = overlayNone
		m.detail = detailState{}
		return nil
	}
	m.detail.vp, _ = m.detail.vp.Update(msg)
	return nil
}

func (m *Model) refreshDetailContent() {
	width := m.geom.Width
	if width < 1 {
		width = 1
	}
	height := m.geom.ContentHeight
	if height < 1 {
		height = 1
	}
	m.detail.vp.Width = width
	m.detail.vp.Height = height
	m.detail.vp.SetContent(m.detailContent(width))
}

func (m *Model) detailContent(width int) string {
	if m.detail.kind == detailRefs {
		switch {
		case m.detail.loading:
			return wrapText("Loading references for anchor "+m.detail.entityID+" ...", width)
		case m.detail.err != nil:
			lines := errorLines(m.detail.err, m.url)
			lines = append(lines, "Press Esc to close, fix credentials with s if needed, then press Enter on the anchor again to retry.")
			return wrapText(strings.Join(lines, "\n"), width)
		case m.detail.refs != nil:
			return strings.Join(refsDetailLines(m.detail.refs, m.detail.entityID, width), "\n")
		default:
			return "No references loaded."
		}
	}
	if m.detail.log == nil {
		return "No source log available."
	}
	return strings.Join(logDetailLines(*m.detail.log, width), "\n")
}

func logDetailLines(log qsapi.LogEntry, width int) []string {
	lines := []string{}
	zone := log.TZ
	if zone == "" {
		zone = "UTC"
	}
	appendWrapped(&lines, "Log ID: "+log.ID, width)
	appendWrapped(&lines, "At: "+tz.FormatStamp(log.At, zone)+" ("+zone+")", width)
	if log.HasSys {
		appendWrapped(&lines, "Recorded: "+tz.FormatStamp(log.SysAt, zone)+" ("+zone+")", width)
	}
	kind := log.Kind
	if kind == "" {
		kind = "entry"
	}
	appendWrapped(&lines, "Kind: :"+kind+" | Day: "+log.Day+" | TZ: "+zone, width)
	if len(log.Tags) > 0 {
		appendWrapped(&lines, "Tags: "+strings.Join(log.Tags, ", "), width)
	}
	lines = append(lines, "")
	lines = append(lines, "Body")
	body := sanitize.Display(log.Body)
	if strings.TrimSpace(body) == "" {
		lines = append(lines, "(empty)")
	} else {
		for _, line := range textw.Wrap(body, width) {
			lines = append(lines, line)
		}
	}
	lines = append(lines, "")
	lines = append(lines, "Props")
	if log.Props == nil || log.Props.Len() == 0 {
		lines = append(lines, "(none)")
	} else {
		for _, entry := range log.Props.Entries() {
			text := sanitize.SingleLine(entry.Key) + " " + sanitize.Display(qsapi.ValueString(entry.Value))
			appendWrapped(&lines, text, width)
		}
	}
	return lines
}

func refsDetailLines(refs *qsapi.RefResult, entityID string, width int) []string {
	lines := []string{}
	appendWrapped(&lines, "Anchor ID: "+entityID, width)
	if refs.Resolution == nil || refs.Resolution.Len() == 0 {
		appendWrapped(&lines, "Resolution: (not included)", width)
	} else {
		appendWrapped(&lines, "Resolution", width)
		for _, entry := range refs.Resolution.Entries() {
			text := "  " + sanitize.SingleLine(entry.Key) + " " + sanitize.Display(qsapi.ValueString(entry.Value))
			appendWrapped(&lines, text, width)
		}
	}
	if len(refs.Keys) > 0 {
		var parts []string
		for _, key := range refs.Keys {
			parts = append(parts, sanitize.SingleLine(qsapi.ValueString(key)))
		}
		appendWrapped(&lines, "Keys: "+strings.Join(parts, ", "), width)
	} else {
		appendWrapped(&lines, "Keys: (none)", width)
	}
	count := refs.Count
	if !refs.HasCount {
		count = int64(len(refs.Logs))
	}
	appendWrapped(&lines, fmt.Sprintf("Referenced logs: %d", count), width)
	lines = append(lines, "")
	if len(refs.Logs) == 0 {
		lines = append(lines, "No logs referenced.")
		return lines
	}
	for i, log := range refs.Logs {
		zone := log.TZ
		if zone == "" {
			zone = "UTC"
		}
		appendWrapped(&lines, fmt.Sprintf("#%d %s (%s) | %s", i+1, tz.FormatStamp(log.At, zone), zone, log.ID), width)
		body := sanitize.Display(log.Body)
		if strings.TrimSpace(body) == "" {
			appendWrapped(&lines, "  (empty)", width)
		} else {
			for _, line := range textw.Wrap(body, width) {
				lines = append(lines, line)
			}
		}
		lines = append(lines, "")
	}
	return lines
}

func appendWrapped(lines *[]string, text string, width int) {
	for _, line := range textw.Wrap(text, width) {
		*lines = append(*lines, line)
	}
}

func viewportWidth(g layout.Geometry) int {
	if g.Width < 1 {
		return 1
	}
	return g.Width
}

func viewportHeight(g layout.Geometry) int {
	if g.ContentHeight < 1 {
		return 1
	}
	return g.ContentHeight
}
