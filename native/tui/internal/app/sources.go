package app

import (
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

type dayGroup int

const (
	groupEntries dayGroup = iota
	groupCheckpoints
	groupRetroactive
)

type daySource struct {
	group dayGroup
	log   qsapi.LogEntry
}

var dayGroups = []dayGroup{groupEntries, groupCheckpoints, groupRetroactive}

func todaySources(view *qsapi.DayView) []daySource {
	if view == nil {
		return nil
	}
	out := make([]daySource, 0, len(view.Entries)+len(view.Checkpoints)+len(view.Retroactive))
	for _, log := range view.Entries {
		out = append(out, daySource{group: groupEntries, log: log})
	}
	for _, log := range view.Checkpoints {
		out = append(out, daySource{group: groupCheckpoints, log: log})
	}
	for _, log := range view.Retroactive {
		out = append(out, daySource{group: groupRetroactive, log: log})
	}
	return out
}

func (g dayGroup) String() string {
	switch g {
	case groupEntries:
		return "Entries"
	case groupCheckpoints:
		return "Checkpoints"
	case groupRetroactive:
		return "Retroactive"
	default:
		return "Logs"
	}
}

func (g dayGroup) title() string {
	switch g {
	case groupEntries:
		return "Entry"
	case groupCheckpoints:
		return "Checkpoint"
	case groupRetroactive:
		return "Retroactive"
	default:
		return "Log"
	}
}

func (g dayGroup) marker() string {
	switch g {
	case groupCheckpoints:
		return "CP "
	case groupRetroactive:
		return "RT "
	default:
		return ""
	}
}

func (g dayGroup) count(view *qsapi.DayView) int {
	switch g {
	case groupEntries:
		return len(view.Entries)
	case groupCheckpoints:
		return len(view.Checkpoints)
	case groupRetroactive:
		return len(view.Retroactive)
	default:
		return 0
	}
}

type listRow struct {
	text   string
	header bool
	item   int
}

func rowIndexForItem(rows []listRow, item int) int {
	for i, row := range rows {
		if !row.header && row.item == item {
			return i
		}
	}
	return 0
}
