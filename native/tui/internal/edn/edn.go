// Package edn implements the small EDN subset exchanged with the Quicksilver
// HTTP gateway.
//
// Supported values: nil, booleans, integers, floats, strings, keywords,
// symbols, vectors, lists, sets, maps, #uuid and #inst. Keywords are stored
// without the leading colon. Maps and sets are keyed by the canonical EDN
// encoding of their key/element, which keeps them deterministic and makes them
// comparable with reflect.DeepEqual. The M4 HTTP gateway never emits lists or
// symbols, but accepting them makes the reader tolerant of diagnostic data.
package edn

import (
	"fmt"
	"math"
	"reflect"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// Value is the dynamic type of a decoded EDN value.
type Value = any

// Keyword is an EDN keyword without its leading colon, e.g. "log/body".
type Keyword string

func (k Keyword) String() string { return ":" + string(k) }

// Symbol is an EDN symbol.
type Symbol string

func (s Symbol) String() string { return string(s) }

// UUID is an EDN #uuid value.
type UUID [16]byte

// Vector is an EDN vector.
type Vector []Value

// List is an EDN list. The gateway currently uses only vectors, but lists are
// read as a distinct sequence type so malformed diagnostics stay inspectable.
type List []Value

// Map is an EDN map keyed by the canonical EDN encoding of each key. Use the
// Get*/Set* helpers rather than indexing with a plain string.
type Map map[string]Value

// Set is an EDN set keyed by the canonical EDN encoding of each element.
type Set map[string]Value

// Entry is one sorted map entry. Key is the canonical EDN encoding of the key.
type Entry struct {
	Key   string
	Value Value
}

// SyntaxError reports an EDN syntax error and the byte offset where it was
// detected.
type SyntaxError struct {
	Offset int
	Msg    string
}

func (e *SyntaxError) Error() string {
	return fmt.Sprintf("edn: %s at byte %d", e.Msg, e.Offset)
}

// Parse decodes exactly one EDN value from s. Comments and commas are ignored.
func Parse(s string) (Value, error) {
	p := &parser{src: s}
	p.skipSpace()
	if p.pos >= len(p.src) {
		return nil, p.errorf("unexpected end of input")
	}
	v, err := p.value()
	if err != nil {
		return nil, err
	}
	p.skipSpace()
	if p.pos < len(p.src) {
		return nil, p.errorf("unexpected trailing input")
	}
	return v, nil
}

// ParseBytes decodes exactly one EDN value from b.
func ParseBytes(b []byte) (Value, error) {
	return Parse(string(b))
}

// Encode returns the compact, deterministic EDN encoding of v.
func Encode(v Value) (string, error) {
	var b strings.Builder
	if err := encode(&b, v); err != nil {
		return "", err
	}
	return b.String(), nil
}

// EncodeBytes is Encode returning bytes.
func EncodeBytes(v Value) ([]byte, error) {
	s, err := Encode(v)
	if err != nil {
		return nil, err
	}
	return []byte(s), nil
}

// MustEncode is Encode for values known to be encodable, such as parsed
// server responses. It panics on an unsupported value and is intended for
// tests and display helpers.
func MustEncode(v Value) string {
	s, err := Encode(v)
	if err != nil {
		panic(err)
	}
	return s
}

// ParseUUID parses the canonical 8-4-4-4-12 UUID form.
func ParseUUID(s string) (UUID, error) {
	var u UUID
	if len(s) != 36 || s[8] != '-' || s[13] != '-' || s[18] != '-' || s[23] != '-' {
		return u, fmt.Errorf("invalid UUID %q", s)
	}
	hex := strings.ReplaceAll(s, "-", "")
	if len(hex) != 32 {
		return u, fmt.Errorf("invalid UUID %q", s)
	}
	for i := 0; i < 16; i++ {
		hi, err := hexVal(hex[2*i])
		if err != nil {
			return u, fmt.Errorf("invalid UUID %q", s)
		}
		lo, err := hexVal(hex[2*i+1])
		if err != nil {
			return u, fmt.Errorf("invalid UUID %q", s)
		}
		u[i] = hi<<4 | lo
	}
	return u, nil
}

func hexVal(c byte) (byte, error) {
	switch {
	case c >= '0' && c <= '9':
		return c - '0', nil
	case c >= 'a' && c <= 'f':
		return c - 'a' + 10, nil
	case c >= 'A' && c <= 'F':
		return c - 'A' + 10, nil
	default:
		return 0, fmt.Errorf("not hex")
	}
}

// String renders the lowercase canonical UUID form.
func (u UUID) String() string {
	var b strings.Builder
	const hex = "0123456789abcdef"
	for i, x := range u {
		if i == 4 || i == 6 || i == 8 || i == 10 {
			b.WriteByte('-')
		}
		b.WriteByte(hex[x>>4])
		b.WriteByte(hex[x&0x0f])
	}
	return b.String()
}

// Len returns the number of entries.
func (m Map) Len() int { return len(m) }

// Get looks up a key by its EDN value.
func (m Map) Get(key Value) (Value, bool) {
	canonical, err := Encode(key)
	if err != nil {
		return nil, false
	}
	v, ok := m[canonical]
	return v, ok
}

// GetKeyword looks up a keyword key by its name without the leading colon.
func (m Map) GetKeyword(name string) (Value, bool) {
	v, ok := m[":"+name]
	return v, ok
}

// GetString looks up a string key by its unquoted value.
func (m Map) GetString(key string) (Value, bool) {
	v, ok := m[canonicalString(key)]
	return v, ok
}

// HasKeyword reports whether a keyword key is present, even when its value is
// nil.
func (m Map) HasKeyword(name string) bool {
	_, ok := m[":"+name]
	return ok
}

// Set stores value under the canonical encoding of key.
func (m Map) Set(key, value Value) error {
	if m == nil {
		return fmt.Errorf("edn: cannot set into a nil map")
	}
	canonical, err := Encode(key)
	if err != nil {
		return err
	}
	m[canonical] = value
	return nil
}

// SetKeyword stores value under a keyword key.
func (m Map) SetKeyword(name string, value Value) {
	m[":"+name] = value
}

// SetString stores value under a string key.
func (m Map) SetString(key string, value Value) {
	m[canonicalString(key)] = value
}

// Entries returns entries sorted by canonical key. Keys are not decoded; the
// canonical form is itself valid EDN and is what the display helpers use.
func (m Map) Entries() []Entry {
	if len(m) == 0 {
		return nil
	}
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	entries := make([]Entry, 0, len(keys))
	for _, k := range keys {
		entries = append(entries, Entry{Key: k, Value: m[k]})
	}
	return entries
}

// Elements returns set elements sorted by canonical encoding.
func (s Set) Elements() []Value {
	if len(s) == 0 {
		return nil
	}
	keys := make([]string, 0, len(s))
	for k := range s {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	out := make([]Value, 0, len(keys))
	for _, k := range keys {
		out = append(out, s[k])
	}
	return out
}

// CanonicalKey exposes the canonical map/set key used internally. It is handy
// when inspecting raw props maps.
func CanonicalKey(v Value) (string, error) {
	return Encode(v)
}

func canonicalString(s string) string {
	// The encoder for strings cannot fail for valid UTF-8 input.
	var b strings.Builder
	_ = encodeString(&b, s)
	return b.String()
}

// ---------------------------------------------------------------------------
// Encoding

func encode(b *strings.Builder, v Value) error {
	switch x := v.(type) {
	case nil:
		b.WriteString("nil")
	case bool:
		if x {
			b.WriteString("true")
		} else {
			b.WriteString("false")
		}
	case Keyword:
		if !validKeywordName(string(x)) {
			return fmt.Errorf("edn: invalid keyword %q", string(x))
		}
		b.WriteByte(':')
		b.WriteString(string(x))
	case Symbol:
		if !validSymbolName(string(x)) {
			return fmt.Errorf("edn: invalid symbol %q", string(x))
		}
		b.WriteString(string(x))
	case string:
		return encodeString(b, x)
	case UUID:
		b.WriteString(`#uuid "`)
		b.WriteString(x.String())
		b.WriteByte('"')
	case time.Time:
		b.WriteString(`#inst "`)
		b.WriteString(x.UTC().Format(time.RFC3339Nano))
		b.WriteByte('"')
	case Vector:
		if err := encodeSequence(b, "[", "]", x); err != nil {
			return err
		}
	case List:
		if err := encodeSequence(b, "(", ")", x); err != nil {
			return err
		}
	case Set:
		keys := make([]string, 0, len(x))
		for k := range x {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		b.WriteString("#{")
		for i, k := range keys {
			if i > 0 {
				b.WriteByte(' ')
			}
			b.WriteString(k)
		}
		b.WriteByte('}')
	case Map:
		entries := x.Entries()
		b.WriteByte('{')
		for i, entry := range entries {
			if i > 0 {
				b.WriteByte(' ')
			}
			b.WriteString(entry.Key)
			b.WriteByte(' ')
			if err := encode(b, entry.Value); err != nil {
				return err
			}
		}
		b.WriteByte('}')
	default:
		return encodeNumber(b, v)
	}
	return nil
}

func encodeSequence(b *strings.Builder, open, close string, xs []Value) error {
	b.WriteString(open)
	for i, x := range xs {
		if i > 0 {
			b.WriteByte(' ')
		}
		if err := encode(b, x); err != nil {
			return err
		}
	}
	b.WriteString(close)
	return nil
}

func encodeString(b *strings.Builder, s string) error {
	if !utf8.ValidString(s) {
		return fmt.Errorf("edn: string is not valid UTF-8")
	}
	b.WriteByte('"')
	for _, r := range s {
		switch r {
		case '"':
			b.WriteString(`\"`)
		case '\\':
			b.WriteString(`\\`)
		case '\n':
			b.WriteString(`\n`)
		case '\r':
			b.WriteString(`\r`)
		case '\t':
			b.WriteString(`\t`)
		case '\b':
			b.WriteString(`\b`)
		case '\f':
			b.WriteString(`\f`)
		default:
			if r < 0x20 || r == 0x7f || (r >= 0x80 && r <= 0x9f) {
				fmt.Fprintf(b, `\u%04x`, r)
			} else {
				b.WriteRune(r)
			}
		}
	}
	b.WriteByte('"')
	return nil
}

func encodeNumber(b *strings.Builder, v Value) error {
	switch x := v.(type) {
	case int:
		b.WriteString(strconv.FormatInt(int64(x), 10))
	case int8:
		b.WriteString(strconv.FormatInt(int64(x), 10))
	case int16:
		b.WriteString(strconv.FormatInt(int64(x), 10))
	case int32:
		b.WriteString(strconv.FormatInt(int64(x), 10))
	case int64:
		b.WriteString(strconv.FormatInt(x, 10))
	case uint:
		b.WriteString(strconv.FormatUint(uint64(x), 10))
	case uint8:
		b.WriteString(strconv.FormatUint(uint64(x), 10))
	case uint16:
		b.WriteString(strconv.FormatUint(uint64(x), 10))
	case uint32:
		b.WriteString(strconv.FormatUint(uint64(x), 10))
	case uint64:
		b.WriteString(strconv.FormatUint(x, 10))
	case float32:
		return encodeFloat(b, float64(x), 32)
	case float64:
		return encodeFloat(b, x, 64)
	default:
		return fmt.Errorf("edn: unsupported value type %T", v)
	}
	return nil
}

func encodeFloat(b *strings.Builder, f float64, bits int) error {
	if math.IsNaN(f) || math.IsInf(f, 0) {
		return fmt.Errorf("edn: %v is not representable", f)
	}
	s := strconv.FormatFloat(f, 'g', -1, bits)
	if !strings.ContainsAny(s, ".eE") {
		s += ".0"
	}
	b.WriteString(s)
	return nil
}

func validKeywordName(s string) bool {
	if s == "" || strings.HasPrefix(s, ":") {
		return false
	}
	for _, r := range s {
		if isDelimiter(r) {
			return false
		}
	}
	return true
}

func validSymbolName(s string) bool {
	if s == "" || s == "nil" || s == "true" || s == "false" {
		return false
	}
	for _, r := range s {
		if isDelimiter(r) {
			return false
		}
	}
	return true
}

func isDelimiter(r rune) bool {
	switch r {
	case ' ', '\t', '\n', '\r', '\f', ',', '[', ']', '{', '}', '(', ')', '"', ';':
		return true
	default:
		return false
	}
}

// ---------------------------------------------------------------------------
// Parsing

type parser struct {
	src string
	pos int
}

func (p *parser) errorf(format string, args ...any) error {
	return &SyntaxError{Offset: p.pos, Msg: fmt.Sprintf(format, args...)}
}

func (p *parser) skipSpace() {
	for p.pos < len(p.src) {
		c := p.src[p.pos]
		switch c {
		case ' ', '\t', '\n', '\r', '\f', ',':
			p.pos++
		case ';':
			for p.pos < len(p.src) && p.src[p.pos] != '\n' {
				p.pos++
			}
		default:
			return
		}
	}
}

func (p *parser) value() (Value, error) {
	p.skipSpace()
	if p.pos >= len(p.src) {
		return nil, p.errorf("unexpected end of input")
	}
	c := p.src[p.pos]
	switch c {
	case '{':
		return p.mapValue()
	case '[':
		return p.sequence('[', ']', false)
	case '(':
		return p.sequence('(', ')', true)
	case '"':
		s, err := p.stringValue()
		if err != nil {
			return nil, err
		}
		return s, nil
	case ':':
		p.pos++
		name, err := p.token()
		if err != nil {
			return nil, err
		}
		if name == "" {
			return nil, p.errorf("empty keyword")
		}
		return Keyword(name), nil
	case '#':
		return p.dispatch()
	case '\\':
		return nil, p.errorf("character literals are not supported")
	default:
		tok, err := p.token()
		if err != nil {
			return nil, err
		}
		return p.atom(tok)
	}
}

func (p *parser) dispatch() (Value, error) {
	// p.src[p.pos] == '#'
	if p.pos+1 < len(p.src) && p.src[p.pos+1] == '{' {
		p.pos += 2
		return p.setValue()
	}
	p.pos++
	tagStart := p.pos
	if p.pos < len(p.src) && p.src[p.pos] == '_' {
		return nil, p.errorf("#_ discard is not supported")
	}
	for p.pos < len(p.src) {
		r, size := utf8.DecodeRuneInString(p.src[p.pos:])
		if isDelimiter(r) {
			break
		}
		p.pos += size
	}
	tag := p.src[tagStart:p.pos]
	if tag == "" {
		return nil, p.errorf("missing tagged literal name")
	}
	p.skipSpace()
	switch tag {
	case "uuid":
		if p.pos >= len(p.src) || p.src[p.pos] != '"' {
			return nil, p.errorf("#uuid expects a string")
		}
		s, err := p.stringValue()
		if err != nil {
			return nil, err
		}
		u, err := ParseUUID(s)
		if err != nil {
			return nil, p.errorf("%v", err)
		}
		return u, nil
	case "inst":
		if p.pos >= len(p.src) || p.src[p.pos] != '"' {
			return nil, p.errorf("#inst expects a string")
		}
		s, err := p.stringValue()
		if err != nil {
			return nil, err
		}
		t, err := time.Parse(time.RFC3339Nano, s)
		if err != nil {
			return nil, p.errorf("invalid #inst %q", s)
		}
		return t.UTC(), nil
	default:
		return nil, p.errorf("unsupported tagged literal #%s", tag)
	}
}

func (p *parser) mapValue() (Value, error) {
	p.pos++ // {
	m := make(Map)
	for {
		p.skipSpace()
		if p.pos >= len(p.src) {
			return nil, p.errorf("unterminated map")
		}
		if p.src[p.pos] == '}' {
			p.pos++
			return m, nil
		}
		k, err := p.value()
		if err != nil {
			return nil, err
		}
		p.skipSpace()
		if p.pos >= len(p.src) {
			return nil, p.errorf("unterminated map")
		}
		if p.src[p.pos] == '}' {
			return nil, p.errorf("map has an odd number of forms")
		}
		v, err := p.value()
		if err != nil {
			return nil, err
		}
		canonical, err := Encode(k)
		if err != nil {
			return nil, p.errorf("unsupported map key: %v", err)
		}
		m[canonical] = v
	}
}

func (p *parser) setValue() (Value, error) {
	set := make(Set)
	for {
		p.skipSpace()
		if p.pos >= len(p.src) {
			return nil, p.errorf("unterminated set")
		}
		if p.src[p.pos] == '}' {
			p.pos++
			return set, nil
		}
		v, err := p.value()
		if err != nil {
			return nil, err
		}
		canonical, err := Encode(v)
		if err != nil {
			return nil, p.errorf("unsupported set element: %v", err)
		}
		set[canonical] = v
	}
}

func (p *parser) sequence(open, close byte, list bool) (Value, error) {
	p.pos++ // opening delimiter
	xs := make([]Value, 0)
	for {
		p.skipSpace()
		if p.pos >= len(p.src) {
			return nil, p.errorf("unterminated %c sequence", open)
		}
		if p.src[p.pos] == close {
			p.pos++
			if list {
				return List(xs), nil
			}
			return Vector(xs), nil
		}
		v, err := p.value()
		if err != nil {
			return nil, err
		}
		xs = append(xs, v)
	}
}

func (p *parser) stringValue() (string, error) {
	p.pos++ // opening quote
	var b strings.Builder
	for p.pos < len(p.src) {
		c := p.src[p.pos]
		switch c {
		case '"':
			p.pos++
			return b.String(), nil
		case '\\':
			p.pos++
			if p.pos >= len(p.src) {
				return "", p.errorf("unterminated string escape")
			}
			e := p.src[p.pos]
			p.pos++
			switch e {
			case '"', '\\', '/':
				b.WriteByte(e)
			case 'n':
				b.WriteByte('\n')
			case 'r':
				b.WriteByte('\r')
			case 't':
				b.WriteByte('\t')
			case 'b':
				b.WriteByte('\b')
			case 'f':
				b.WriteByte('\f')
			case 'u':
				if p.pos+4 > len(p.src) {
					return "", p.errorf("short unicode escape")
				}
				n, err := strconv.ParseUint(p.src[p.pos:p.pos+4], 16, 32)
				if err != nil {
					return "", p.errorf("invalid unicode escape")
				}
				p.pos += 4
				b.WriteRune(rune(n))
			default:
				return "", p.errorf("unsupported string escape \\%c", e)
			}
		default:
			r, size := utf8.DecodeRuneInString(p.src[p.pos:])
			if r == utf8.RuneError && size == 1 {
				return "", p.errorf("invalid UTF-8 in string")
			}
			b.WriteRune(r)
			p.pos += size
		}
	}
	return "", p.errorf("unterminated string")
}

func (p *parser) token() (string, error) {
	start := p.pos
	for p.pos < len(p.src) {
		r, size := utf8.DecodeRuneInString(p.src[p.pos:])
		if isDelimiter(r) {
			break
		}
		p.pos += size
	}
	tok := p.src[start:p.pos]
	if tok == "" {
		return "", p.errorf("expected token")
	}
	return tok, nil
}

func (p *parser) atom(tok string) (Value, error) {
	switch tok {
	case "nil":
		return nil, nil
	case "true":
		return true, nil
	case "false":
		return false, nil
	}
	if looksLikeNumber(tok) {
		if isIntegerToken(tok) {
			n, err := strconv.ParseInt(tok, 10, 64)
			if err != nil {
				return nil, p.errorf("invalid integer %q", tok)
			}
			return n, nil
		}
		f, err := strconv.ParseFloat(tok, 64)
		if err != nil || math.IsNaN(f) || math.IsInf(f, 0) {
			return nil, p.errorf("invalid number %q", tok)
		}
		return f, nil
	}
	if !validSymbolName(tok) {
		return nil, p.errorf("invalid symbol %q", tok)
	}
	return Symbol(tok), nil
}

func looksLikeNumber(tok string) bool {
	if tok == "" {
		return false
	}
	c := tok[0]
	if c >= '0' && c <= '9' {
		return true
	}
	if (c == '+' || c == '-') && len(tok) > 1 {
		n := tok[1]
		return n >= '0' && n <= '9'
	}
	return false
}

func isIntegerToken(tok string) bool {
	if tok == "" {
		return false
	}
	i := 0
	if tok[0] == '+' || tok[0] == '-' {
		i++
	}
	if i == len(tok) {
		return false
	}
	for ; i < len(tok); i++ {
		if tok[i] < '0' || tok[i] > '9' {
			return false
		}
	}
	return true
}

// Equal reports whether two EDN values are semantically equal. Map and set
// insertion order are ignored because both are keyed canonically.
func Equal(a, b Value) bool {
	return reflect.DeepEqual(a, b)
}
