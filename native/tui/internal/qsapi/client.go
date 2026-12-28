package qsapi

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
)

// ErrorKind classifies a failed API operation for display purposes.
type ErrorKind string

const (
	KindUnauthorized ErrorKind = "unauthorized"
	KindForbidden    ErrorKind = "forbidden"
	KindInvalidInput ErrorKind = "invalid-input"
	KindNotFound     ErrorKind = "not-found"
	KindConflict     ErrorKind = "conflict"
	KindServer       ErrorKind = "server"
	KindConnection   ErrorKind = "connection"
	KindProtocol     ErrorKind = "protocol"
	KindRequest      ErrorKind = "request"
	KindOther        ErrorKind = "other"
)

// APIError is a typed failure from the Quicksilver HTTP API. It never carries
// request headers or tokens; Message only contains server-provided error text
// or a transport description.
type APIError struct {
	Kind         ErrorKind
	Role         Role
	Method       string
	Path         string
	Status       int
	Code         string
	Message      string
	Reason       string
	RequiredRole string
	CurrentRole  string
	Details      edn.Map
	Err          error
}

func (e *APIError) Error() string {
	if e == nil {
		return "<nil>"
	}
	var b strings.Builder
	b.WriteString("api(")
	b.WriteString(string(e.Role))
	b.WriteString(") ")
	if e.Method != "" {
		b.WriteString(e.Method)
		b.WriteByte(' ')
	}
	b.WriteString(e.Path)
	b.WriteString(": ")
	if e.Status != 0 {
		b.WriteString(strconv.Itoa(e.Status))
		b.WriteByte(' ')
	}
	b.WriteString(string(e.Kind))
	if e.Code != "" {
		b.WriteString(" [")
		b.WriteString(e.Code)
		b.WriteByte(']')
	}
	if e.Reason != "" {
		b.WriteString(" reason=")
		b.WriteString(e.Reason)
	}
	if e.RequiredRole != "" || e.CurrentRole != "" {
		b.WriteString(" required=")
		b.WriteString(e.RequiredRole)
		b.WriteString(" current=")
		b.WriteString(e.CurrentRole)
	}
	if e.Message != "" {
		b.WriteString(": ")
		b.WriteString(e.Message)
	}
	return b.String()
}

func (e *APIError) Unwrap() error { return e.Err }

// Client is an HTTP/EDN client for the Quicksilver gateway. Tokens are always
// passed per call so the caller can keep read and append credentials separate
// and in memory.
type Client struct {
	base *url.URL
	http *http.Client
}

const maxResponseBytes = 16 << 20

// NewClient validates baseURL and returns a client. baseURL must be http(s),
// must not contain userinfo, query or fragment, and may carry a base path for
// a reverse proxy. Redirects are not followed so a token is never forwarded to
// another location.
func NewClient(baseURL string, httpClient *http.Client) (*Client, error) {
	raw := strings.TrimSpace(baseURL)
	if raw == "" {
		return nil, fmt.Errorf("empty server URL")
	}
	u, err := url.Parse(raw)
	if err != nil {
		return nil, fmt.Errorf("invalid server URL: %w", err)
	}
	scheme := strings.ToLower(u.Scheme)
	if scheme != "http" && scheme != "https" {
		return nil, fmt.Errorf("server URL must use http or https")
	}
	if u.Host == "" {
		return nil, fmt.Errorf("server URL must include a host")
	}
	if u.User != nil {
		return nil, fmt.Errorf("server URL must not include credentials")
	}
	if u.RawQuery != "" || u.ForceQuery || u.Fragment != "" {
		return nil, fmt.Errorf("server URL must not include a query or fragment")
	}
	u.Scheme = scheme
	if u.Path == "/" {
		u.Path = ""
	}
	u.Path = strings.TrimRight(u.Path, "/")
	u.RawPath = ""

	if httpClient == nil {
		httpClient = &http.Client{}
	}
	clone := *httpClient
	if clone.CheckRedirect == nil {
		clone.CheckRedirect = func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		}
	}
	return &Client{base: u, http: &clone}, nil
}

// BaseURL returns the configured base URL without query or credentials. It is
// safe to display because NewClient rejects userinfo.
func (c *Client) BaseURL() string {
	if c == nil || c.base == nil {
		return ""
	}
	u := *c.base
	return u.String()
}

func (c *Client) endpoint(path string, query url.Values) string {
	u := *c.base
	u.Path = c.base.Path + path
	u.RawPath = ""
	if len(query) > 0 {
		u.RawQuery = query.Encode()
	} else {
		u.RawQuery = ""
	}
	return u.String()
}

func kindForStatus(status int) ErrorKind {
	switch {
	case status == http.StatusUnauthorized:
		return KindUnauthorized
	case status == http.StatusForbidden:
		return KindForbidden
	case status == http.StatusBadRequest || status == http.StatusUnprocessableEntity:
		return KindInvalidInput
	case status == http.StatusNotFound:
		return KindNotFound
	case status == http.StatusConflict:
		return KindConflict
	case status >= 500:
		return KindServer
	case status >= 400:
		return KindOther
	default:
		return KindProtocol
	}
}

func requestError(role Role, method, path, msg string) *APIError {
	return &APIError{Kind: KindRequest, Role: role, Method: method, Path: path, Message: msg}
}

func protocolError(role Role, method, path string, status int, msg string) *APIError {
	return &APIError{Kind: KindProtocol, Role: role, Method: method, Path: path, Status: status, Message: msg}
}

func transportError(role Role, method, path string, err error) *APIError {
	cause := err
	var urlErr *url.Error
	if errors.As(err, &urlErr) && urlErr.Err != nil {
		cause = urlErr.Err
	}
	msg := cause.Error()
	switch {
	case errors.Is(err, context.Canceled):
		msg = "request cancelled"
	case errors.Is(err, context.DeadlineExceeded):
		msg = "request timed out"
	default:
		msg = "connection failed: " + msg
	}
	return &APIError{Kind: KindConnection, Role: role, Method: method, Path: path, Message: msg, Err: err}
}

func keywordName(v edn.Value) string {
	if k, ok := v.(edn.Keyword); ok {
		return string(k)
	}
	return ""
}

// apiErrorFromEnvelope builds an APIError from an error envelope. It never
// includes the token or raw response body.
func apiErrorFromEnvelope(role Role, method, path string, status int, env edn.Map) *APIError {
	e := &APIError{
		Kind:   kindForStatus(status),
		Role:   role,
		Method: method,
		Path:   path,
		Status: status,
	}
	errValue, ok := env.GetKeyword("error")
	if !ok {
		if status >= 200 && status < 300 {
			e.Kind = KindProtocol
			e.Message = "error envelope with HTTP 2xx"
		} else {
			e.Message = "HTTP " + strconv.Itoa(status)
		}
		return e
	}
	errMap, ok := errValue.(edn.Map)
	if !ok {
		e.Message = "malformed error envelope"
		return e
	}
	if v, ok := errMap.GetKeyword("code"); ok {
		if name := keywordName(v); name != "" {
			e.Code = name
		} else if s, ok := v.(string); ok {
			e.Code = s
		}
	}
	if v, ok := errMap.GetKeyword("message"); ok {
		if s, ok := v.(string); ok {
			e.Message = s
		}
	}
	if v, ok := errMap.GetKeyword("details"); ok {
		if dm, ok := v.(edn.Map); ok {
			e.Details = dm
			if reason, ok := dm.GetKeyword("reason"); ok {
				e.Reason = keywordName(reason)
			}
			if required, ok := dm.GetKeyword("required-role"); ok {
				e.RequiredRole = keywordName(required)
			}
			if current, ok := dm.GetKeyword("current-role"); ok {
				e.CurrentRole = keywordName(current)
			}
		}
	}
	if status >= 200 && status < 300 {
		// A 2xx response with :ok false is a protocol violation, not an
		// authorization answer by itself; the caller still gets the code.
		e.Kind = KindProtocol
	}
	if e.Message == "" {
		e.Message = "HTTP " + strconv.Itoa(status)
	}
	return e
}

// do executes one request and returns the decoded success envelope. Error
// responses become *APIError values. Response bodies are parsed as EDN and are
// never copied into error text.
func (c *Client) do(ctx context.Context, role Role, method, path string, query url.Values, token string, payload []byte) (int, edn.Map, *APIError) {
	var reader io.Reader
	if payload != nil {
		reader = bytes.NewReader(payload)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.endpoint(path, query), reader)
	if err != nil {
		return 0, nil, requestError(role, method, path, "could not build request")
	}
	req.Header.Set("Accept", "application/edn")
	req.Header.Set("User-Agent", "qs-tui")
	if payload != nil {
		req.Header.Set("Content-Type", "application/edn")
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return 0, nil, transportError(role, method, path, err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxResponseBytes+1))
	if err != nil {
		return 0, nil, transportError(role, method, path, err)
	}
	status := resp.StatusCode
	if len(raw) > maxResponseBytes {
		return 0, nil, protocolError(role, method, path, status, "response is too large")
	}
	if len(raw) == 0 {
		if status >= 200 && status < 300 {
			return 0, nil, protocolError(role, method, path, status, "empty response body")
		}
		return 0, nil, &APIError{
			Kind: kindForStatus(status), Role: role, Method: method, Path: path, Status: status,
			Message: "HTTP " + strconv.Itoa(status) + " with an empty body",
		}
	}
	value, parseErr := edn.ParseBytes(raw)
	if parseErr != nil {
		if status >= 200 && status < 300 {
			return 0, nil, protocolError(role, method, path, status, "invalid EDN response")
		}
		return 0, nil, &APIError{
			Kind: kindForStatus(status), Role: role, Method: method, Path: path, Status: status,
			Message: "HTTP " + strconv.Itoa(status) + " with a non-EDN response",
		}
	}
	env, ok := value.(edn.Map)
	if !ok {
		if status >= 200 && status < 300 {
			return 0, nil, protocolError(role, method, path, status, "response envelope is not a map")
		}
		return 0, nil, &APIError{
			Kind: kindForStatus(status), Role: role, Method: method, Path: path, Status: status,
			Message: "HTTP " + strconv.Itoa(status) + " with a malformed error response",
		}
	}

	if status < 200 || status >= 300 {
		return 0, nil, apiErrorFromEnvelope(role, method, path, status, env)
	}
	okValue, hasOK := env.GetKeyword("ok")
	okBool, isBool := okValue.(bool)
	if !hasOK || !isBool {
		return 0, nil, protocolError(role, method, path, status, "response envelope has no boolean :ok")
	}
	if !okBool {
		return 0, nil, apiErrorFromEnvelope(role, method, path, status, env)
	}
	return status, env, nil
}

func dataMap(env edn.Map, role Role, method, path string, status int) (edn.Value, *APIError) {
	data, ok := env.GetKeyword("data")
	if !ok {
		return nil, protocolError(role, method, path, status, "response envelope has no :data")
	}
	return data, nil
}

func (c *Client) requireOKStatus(status int, role Role, method, path string) *APIError {
	if status != http.StatusOK {
		return protocolError(role, method, path, status, "unexpected HTTP status")
	}
	return nil
}

var dayPattern = regexp.MustCompile(`^\d{4}-\d{2}-\d{2}$`)

func validDay(day string) bool {
	if !dayPattern.MatchString(day) {
		return false
	}
	t, err := time.Parse("2006-01-02", day)
	if err != nil {
		return false
	}
	return t.Format("2006-01-02") == day
}

// Today returns GET /q/today for the supplied IANA zone.
func (c *Client) Today(ctx context.Context, readToken, tz string, includeRetro bool) (*DayView, *APIError) {
	const method, path = http.MethodGet, "/q/today"
	if strings.TrimSpace(tz) == "" {
		return nil, requestError(RoleRead, method, path, "time zone is required")
	}
	q := url.Values{}
	q.Set("tz", tz)
	q.Set("include-retroactive", strconv.FormatBool(includeRetro))
	status, env, apiErr := c.do(ctx, RoleRead, method, path, q, readToken, nil)
	if apiErr != nil {
		return nil, apiErr
	}
	if e := c.requireOKStatus(status, RoleRead, method, path); e != nil {
		return nil, e
	}
	data, apiErr := dataMap(env, RoleRead, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	view, err := decodeDayView(data, env)
	if err != nil {
		return nil, protocolError(RoleRead, method, path, status, "invalid day view response: "+err.Error())
	}
	return view, nil
}

// Day returns GET /q/day/:day for the supplied IANA zone.
func (c *Client) Day(ctx context.Context, readToken, day, tz string, includeRetro bool) (*DayView, *APIError) {
	const method = http.MethodGet
	path := "/q/day/" + day
	if !validDay(day) {
		return nil, requestError(RoleRead, method, path, "day must be YYYY-MM-DD")
	}
	if strings.TrimSpace(tz) == "" {
		return nil, requestError(RoleRead, method, path, "time zone is required")
	}
	q := url.Values{}
	q.Set("tz", tz)
	q.Set("include-retroactive", strconv.FormatBool(includeRetro))
	status, env, apiErr := c.do(ctx, RoleRead, method, path, q, readToken, nil)
	if apiErr != nil {
		return nil, apiErr
	}
	if e := c.requireOKStatus(status, RoleRead, method, path); e != nil {
		return nil, e
	}
	data, apiErr := dataMap(env, RoleRead, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	view, err := decodeDayView(data, env)
	if err != nil {
		return nil, protocolError(RoleRead, method, path, status, "invalid day view response: "+err.Error())
	}
	return view, nil
}

// Logs returns GET /q/logs. The TUI reads the full log vector and filters
// explicit :planning/resume props locally; no planning judgment is performed.
func (c *Client) Logs(ctx context.Context, readToken string) ([]LogEntry, *APIError) {
	const method, path = http.MethodGet, "/q/logs"
	status, env, apiErr := c.do(ctx, RoleRead, method, path, nil, readToken, nil)
	if apiErr != nil {
		return nil, apiErr
	}
	if e := c.requireOKStatus(status, RoleRead, method, path); e != nil {
		return nil, e
	}
	data, apiErr := dataMap(env, RoleRead, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	entries, err := decodeLogList(data)
	if err != nil {
		return nil, protocolError(RoleRead, method, path, status, "invalid logs response: "+err.Error())
	}
	return entries, nil
}

// Horizon returns GET /q/horizon for one of the server lenses.
func (c *Client) Horizon(ctx context.Context, readToken, lens string) (*Horizon, *APIError) {
	const method, path = http.MethodGet, "/q/horizon"
	switch lens {
	case "work", "review", "all":
	default:
		return nil, requestError(RoleRead, method, path, "lens must be work, review or all")
	}
	q := url.Values{}
	q.Set("lens", lens)
	status, env, apiErr := c.do(ctx, RoleRead, method, path, q, readToken, nil)
	if apiErr != nil {
		return nil, apiErr
	}
	if e := c.requireOKStatus(status, RoleRead, method, path); e != nil {
		return nil, e
	}
	data, apiErr := dataMap(env, RoleRead, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	horizon, err := decodeHorizon(data, env)
	if err != nil {
		return nil, protocolError(RoleRead, method, path, status, "invalid horizon response: "+err.Error())
	}
	return horizon, nil
}

// Refs returns GET /q/refs?id=UUID for the selected anchor.
func (c *Client) Refs(ctx context.Context, readToken, id string) (*RefResult, *APIError) {
	const method, path = http.MethodGet, "/q/refs"
	u, err := edn.ParseUUID(id)
	if err != nil {
		return nil, requestError(RoleRead, method, path, "anchor id must be a UUID")
	}
	q := url.Values{}
	q.Set("id", u.String())
	status, env, apiErr := c.do(ctx, RoleRead, method, path, q, readToken, nil)
	if apiErr != nil {
		return nil, apiErr
	}
	if e := c.requireOKStatus(status, RoleRead, method, path); e != nil {
		return nil, e
	}
	data, apiErr := dataMap(env, RoleRead, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	result, err := decodeRefResult(data, env)
	if err != nil {
		return nil, protocolError(RoleRead, method, path, status, "invalid refs response: "+err.Error())
	}
	return result, nil
}

// AppendLog posts one pre-encoded LogEntryInput to POST /cmd/log. The payload
// bytes are sent exactly as supplied so a retry can reuse the frozen UUID, at,
// tz and body without re-encoding.
func (c *Client) AppendLog(ctx context.Context, appendToken string, payload []byte) (*AppendResult, *APIError) {
	const method, path = http.MethodPost, "/cmd/log"
	if len(payload) == 0 {
		return nil, requestError(RoleAppend, method, path, "empty log payload")
	}
	status, env, apiErr := c.do(ctx, RoleAppend, method, path, nil, appendToken, payload)
	if apiErr != nil {
		return nil, apiErr
	}
	if status != http.StatusCreated && status != http.StatusOK {
		return nil, protocolError(RoleAppend, method, path, status, "unexpected HTTP status for append")
	}
	data, apiErr := dataMap(env, RoleAppend, method, path, status)
	if apiErr != nil {
		return nil, apiErr
	}
	result, err := decodeAppendResult(data, status, env)
	if err != nil {
		return nil, protocolError(RoleAppend, method, path, status, "invalid append response: "+err.Error())
	}
	if err := validateAppendEntries(payload, result); err != nil {
		return nil, protocolError(RoleAppend, method, path, status, "invalid append response: "+err.Error())
	}
	return result, nil
}

// validateAppendEntries checks that the optional returned entry identifies the
// same frozen payload. An empty 201 entries list is allowed by the HTTP
// contract; a present entry must be the just-appended log.
func validateAppendEntries(payload []byte, result *AppendResult) error {
	if result == nil || result.Status != http.StatusCreated || len(result.Entries) == 0 {
		return nil
	}
	v, err := edn.ParseBytes(payload)
	if err != nil {
		return fmt.Errorf("append payload is not EDN: %w", err)
	}
	m, ok := v.(edn.Map)
	if !ok {
		return fmt.Errorf("append payload is %T, want map", v)
	}
	idv, ok := m.GetKeyword("log/id")
	if !ok {
		return fmt.Errorf("append payload is missing :log/id")
	}
	id, ok := idv.(edn.UUID)
	if !ok {
		return fmt.Errorf("append payload :log/id is %T, want uuid", idv)
	}
	entry := result.Entries[0]
	if entry.ID != id.String() {
		return fmt.Errorf("201 returned entry %s does not match payload %s", entry.ID, id)
	}
	if at, ok, err := instantField(m, "log/at"); err != nil {
		return err
	} else if !ok || !entry.At.Equal(at) {
		return fmt.Errorf("201 returned entry time %s does not match payload", entry.At)
	}
	if body, ok, err := stringField(m, "log/body"); err != nil {
		return err
	} else if !ok || entry.Body != body {
		return fmt.Errorf("201 returned entry body does not match payload")
	}
	if entry.TZ != "" {
		if tz, ok := entryFieldsString(m, "log/tz"); !ok || entry.TZ != tz {
			return fmt.Errorf("201 returned entry timezone %s does not match payload", entry.TZ)
		}
	}
	if entry.Kind != "" {
		if kind, ok := entryFieldsString(m, "log/kind"); !ok || entry.Kind != kind {
			return fmt.Errorf("201 returned entry kind %s does not match payload", entry.Kind)
		}
	}
	return nil
}

func entryFieldsString(m edn.Map, name string) (string, bool) {
	v, ok := m.GetKeyword(name)
	if !ok || v == nil {
		return "", false
	}
	switch s := v.(type) {
	case string:
		return s, true
	case edn.Keyword:
		return string(s), true
	default:
		return "", false
	}
}
