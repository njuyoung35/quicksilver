package app

import (
	"fmt"
	"strings"

	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
	"github.com/njuyoung35/quicksilver/native/tui/internal/sanitize"
)

func errorRole(role qsapi.Role) string {
	if role == "" {
		return "request"
	}
	return string(role)
}

func credentialEnvHint(role qsapi.Role) string {
	switch role {
	case qsapi.RoleRead:
		return "QS_READ_TOKEN (or QS_TOKEN)"
	case qsapi.RoleAppend:
		return "QS_APPEND_TOKEN (or QS_TOKEN)"
	default:
		return "the matching QS_*_TOKEN variable"
	}
}

func roleOrQuestion(role string) string {
	if role == "" {
		return "?"
	}
	return role
}

// errorLines describes an API failure without ever including headers,
// credentials or request bodies. The caller adds a retry instruction.
func errorLines(e *qsapi.APIError, url string) []string {
	if e == nil {
		return []string{"Unknown error."}
	}
	role := errorRole(e.Role)
	var lines []string
	switch e.Kind {
	case qsapi.KindUnauthorized:
		lines = append(lines, fmt.Sprintf("401 Unauthorized (%s credential)", role))
		switch e.Reason {
		case "missing-token":
			lines = append(lines, fmt.Sprintf("The server received no %s token.", role))
		case "invalid-token":
			lines = append(lines, fmt.Sprintf("The server rejected the %s token.", role))
		default:
			if e.Message != "" {
				lines = append(lines, e.Message)
			} else {
				lines = append(lines, "The request was not authorized.")
			}
			if e.Reason != "" {
				lines = append(lines, "reason: "+e.Reason)
			}
		}
		lines = append(lines, "Set "+credentialEnvHint(e.Role)+" or press s to enter it in memory.")
	case qsapi.KindForbidden:
		lines = append(lines, fmt.Sprintf("403 Forbidden (%s credential)", role))
		lines = append(lines, fmt.Sprintf("The token is valid but lacks the required %s role.", role))
		if e.RequiredRole != "" || e.CurrentRole != "" {
			lines = append(lines, fmt.Sprintf("required role: %s | current role: %s", roleOrQuestion(e.RequiredRole), roleOrQuestion(e.CurrentRole)))
		}
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
		lines = append(lines, "Use a token with the required role, or press s.")
	case qsapi.KindConnection:
		lines = append(lines, "Connection failed")
		if e.Message != "" {
			lines = append(lines, strings.TrimPrefix(e.Message, "connection failed: "))
		}
		lines = append(lines, "Check QS_URL ("+url+") and network reachability.")
	case qsapi.KindInvalidInput:
		lines = append(lines, "400 Invalid input")
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	case qsapi.KindNotFound:
		lines = append(lines, "404 Not found")
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	case qsapi.KindConflict:
		lines = append(lines, "409 Conflict")
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	case qsapi.KindServer:
		if e.Status != 0 {
			lines = append(lines, fmt.Sprintf("%d Server error", e.Status))
		} else {
			lines = append(lines, "Server error")
		}
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	case qsapi.KindProtocol:
		if e.Status != 0 {
			lines = append(lines, fmt.Sprintf("Unexpected server response (HTTP %d)", e.Status))
		} else {
			lines = append(lines, "Unexpected server response")
		}
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
		lines = append(lines, "The response did not match the expected M4 EDN envelope.")
	case qsapi.KindRequest:
		lines = append(lines, "Request error")
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	default:
		if e.Status != 0 {
			lines = append(lines, fmt.Sprintf("Request failed (HTTP %d)", e.Status))
		} else {
			lines = append(lines, "Request failed")
		}
		if e.Message != "" {
			lines = append(lines, e.Message)
		}
	}
	for i := range lines {
		lines[i] = sanitize.Display(lines[i])
	}
	return lines
}

// errorSummary is the compact, single-line form used inside the capture
// overlay. It never contains token values.
func errorSummary(e *qsapi.APIError) string {
	if e == nil {
		return "Unknown error."
	}
	role := errorRole(e.Role)
	var text string
	switch e.Kind {
	case qsapi.KindUnauthorized:
		reason := e.Reason
		if reason == "" {
			reason = "unauthorized"
		}
		text = fmt.Sprintf("401 Unauthorized (%s): %s. Check %s; Esc then s.", role, reason, credentialEnvHint(e.Role))
	case qsapi.KindForbidden:
		text = fmt.Sprintf("403 Forbidden (%s): required %s, current %s. Esc then s.",
			role, roleOrQuestion(e.RequiredRole), roleOrQuestion(e.CurrentRole))
	case qsapi.KindConnection:
		text = "Connection failed: " + strings.TrimPrefix(e.Message, "connection failed: ") + " (check QS_URL)"
	case qsapi.KindInvalidInput:
		text = "400 Invalid input: " + e.Message
	case qsapi.KindServer:
		if e.Status != 0 {
			text = fmt.Sprintf("%d Server error: %s", e.Status, e.Message)
		} else {
			text = "Server error: " + e.Message
		}
	default:
		if e.Status != 0 {
			text = fmt.Sprintf("Request failed (HTTP %d): %s", e.Status, e.Message)
		} else if e.Message != "" {
			text = "Request failed: " + e.Message
		} else {
			text = "Request failed"
		}
	}
	return sanitize.SingleLine(text)
}
