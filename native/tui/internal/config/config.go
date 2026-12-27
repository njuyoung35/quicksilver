// Package config resolves the TUI's non-secret connection settings.
//
// Precedence is flags > QS_* environment variables > config file > defaults.
// The config file contributes only :url and :tz; credential keys are never
// read there and tokens are never written anywhere.
package config

import (
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"

	"github.com/njuyoung35/quicksilver/native/tui/internal/edn"
	tzutil "github.com/njuyoung35/quicksilver/native/tui/internal/tz"
)

// DefaultURL is the same local gateway default the CLI uses.
const DefaultURL = "http://127.0.0.1:18081"

// FlagValues holds the values the caller parsed from command-line flags.
type FlagValues struct {
	URL, TZ, Config string
	URLSet, TZSet   bool
	ConfigSet       bool
}

// FileValues holds the non-secret settings read from an optional EDN file.
type FileValues struct {
	Path   string
	Exists bool
	URL    string
	TZ     string
	HasURL bool
	HasTZ  bool
}

// Resolved is the effective URL, time zone and config path.
type Resolved struct {
	URL        string
	Zone       string
	ConfigPath string
	Exists     bool
}

// DefaultPath mirrors the CLI's config lookup: QS_CONFIG, then
// $XDG_CONFIG_HOME/quicksilver/config.edn, then $HOME/.config/...
func DefaultPath(lookupEnv func(string) (string, bool)) string {
	if lookupEnv != nil {
		if v, ok := lookupEnv("QS_CONFIG"); ok && strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
		if base, ok := lookupEnv("XDG_CONFIG_HOME"); ok && strings.TrimSpace(base) != "" {
			return filepath.Join(strings.TrimSpace(base), "quicksilver", "config.edn")
		}
		if home, ok := lookupEnv("HOME"); ok && strings.TrimSpace(home) != "" {
			return filepath.Join(strings.TrimSpace(home), ".config", "quicksilver", "config.edn")
		}
	}
	if home, err := os.UserHomeDir(); err == nil && home != "" {
		return filepath.Join(home, ".config", "quicksilver", "config.edn")
	}
	return filepath.Join(".config", "quicksilver", "config.edn")
}

// LoadFile reads :url and :tz from path. A missing file is not an error.
// Unknown keys, including any :token key, are ignored; their values are never
// returned or echoed in errors.
func LoadFile(path string, readFile func(string) ([]byte, error)) (FileValues, error) {
	values := FileValues{Path: path}
	if readFile == nil {
		readFile = os.ReadFile
	}
	data, err := readFile(path)
	if err != nil {
		if errors.Is(err, fs.ErrNotExist) {
			return values, nil
		}
		return values, fmt.Errorf("could not read config file %s", path)
	}
	values.Exists = true
	parsed, err := edn.ParseBytes(data)
	if err != nil {
		return values, fmt.Errorf("invalid EDN in config file %s: %v", path, err)
	}
	m, ok := parsed.(edn.Map)
	if !ok {
		return values, fmt.Errorf("config file %s must contain an EDN map", path)
	}
	if v, ok := m.GetKeyword("url"); ok && v != nil {
		s, ok := v.(string)
		if !ok || strings.TrimSpace(s) == "" {
			return values, fmt.Errorf("config file %s :url must be a non-empty string", path)
		}
		values.URL = strings.TrimSpace(s)
		values.HasURL = true
	}
	if v, ok := m.GetKeyword("tz"); ok && v != nil {
		s, ok := v.(string)
		if !ok || !tzutil.Valid(strings.TrimSpace(s)) {
			return values, fmt.Errorf("config file %s :tz must be an IANA time zone", path)
		}
		values.TZ = strings.TrimSpace(s)
		values.HasTZ = true
	}
	return values, nil
}

// Resolve applies flags > environment > config file > defaults. detectZone is
// called only when neither QS_TZ, --tz nor the config file supplies a zone.
func Resolve(flags FlagValues, lookupEnv func(string) (string, bool), readFile func(string) ([]byte, error), detectZone func() string) (Resolved, error) {
	if lookupEnv == nil {
		lookupEnv = os.LookupEnv
	}
	if detectZone == nil {
		detectZone = tzutil.DetectLocal
	}
	configPath := DefaultPath(lookupEnv)
	if flags.ConfigSet {
		if strings.TrimSpace(flags.Config) == "" {
			return Resolved{}, fmt.Errorf("--config must not be empty")
		}
		configPath = strings.TrimSpace(flags.Config)
	}
	file, err := LoadFile(configPath, readFile)
	if err != nil {
		return Resolved{}, err
	}

	url := DefaultURL
	if file.HasURL {
		url = file.URL
	}
	if v, ok := lookupEnv("QS_URL"); ok && v != "" {
		url = strings.TrimSpace(v)
		if url == "" {
			return Resolved{}, fmt.Errorf("QS_URL must be a non-empty string")
		}
	}
	if flags.URLSet {
		url = strings.TrimSpace(flags.URL)
		if url == "" {
			return Resolved{}, fmt.Errorf("--url must be a non-empty string")
		}
	}

	zone := ""
	if file.HasTZ {
		zone = file.TZ
	}
	if v, ok := lookupEnv("QS_TZ"); ok && v != "" {
		zone = strings.TrimSpace(v)
		if zone == "" {
			return Resolved{}, fmt.Errorf("QS_TZ must be a non-empty IANA time zone")
		}
	}
	if flags.TZSet {
		zone = strings.TrimSpace(flags.TZ)
		if zone == "" {
			return Resolved{}, fmt.Errorf("--tz must be a non-empty IANA time zone")
		}
	}
	if zone == "" {
		zone = detectZone()
	}
	if !tzutil.Valid(zone) {
		return Resolved{}, fmt.Errorf("invalid IANA time zone %q", zone)
	}
	return Resolved{URL: url, Zone: zone, ConfigPath: configPath, Exists: file.Exists}, nil
}
