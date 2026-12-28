// Command qs-tui is a keyboard-driven terminal client for the Quicksilver
// HTTP gateway. Read and append credentials are supplied separately and held
// only in memory.
package main

import (
	"errors"
	"flag"
	"fmt"
	"io"
	"os"

	tea "github.com/charmbracelet/bubbletea"

	"github.com/njuyoung35/quicksilver/native/tui/internal/app"
	"github.com/njuyoung35/quicksilver/native/tui/internal/config"
	"github.com/njuyoung35/quicksilver/native/tui/internal/qsapi"
)

// version can be overridden at build time with -ldflags "-X main.version=...".
var version = "0.1.0"

const usageText = `Usage: qs-tui [--url URL] [--tz IANA] [--config PATH] [--version] [--help]

Keyboard-driven terminal client for the Quicksilver HTTP gateway.

Flags:
  --url URL       Server URL (default QS_URL, config :url, or http://127.0.0.1:18081)
  --tz IANA       IANA time zone for /q/today and /q/day/:day
                  (default QS_TZ, config :tz, or the local zone)
  --config PATH   EDN config read only for :url and :tz
                  (default QS_CONFIG or the XDG quicksilver/config.edn path)
  --version       Print the version
  --help          Show this help

Environment:
  QS_READ_TOKEN    Token used for GET queries (role :read)
  QS_APPEND_TOKEN  Token used for POST /cmd/log (role :append)
  QS_TOKEN         Shared fallback when a role-specific token is unset
  QS_URL, QS_TZ, QS_CONFIG
  NO_COLOR         Disable colors

Tokens are kept in memory only and are never printed or written to disk.
The TUI has no offline spool. It must be run in a terminal.
`

func main() {
	os.Exit(run(os.Args, os.LookupEnv, os.Stdout, os.Stderr))
}

// credentialPair wires the separate read and append roles. QS_TOKEN is only a
// shared fallback for each role, and all values stay in memory.
func credentialPair(lookupEnv func(string) (string, bool)) (app.Credential, app.Credential) {
	env := func(name string) string {
		v, _ := lookupEnv(name)
		return v
	}
	return app.NewCredential(env("QS_READ_TOKEN"), "QS_READ_TOKEN", env("QS_TOKEN"), "QS_TOKEN"),
		app.NewCredential(env("QS_APPEND_TOKEN"), "QS_APPEND_TOKEN", env("QS_TOKEN"), "QS_TOKEN")
}

func run(args []string, lookupEnv func(string) (string, bool), stdout, stderr io.Writer) int {
	if lookupEnv == nil {
		lookupEnv = os.LookupEnv
	}
	fs := flag.NewFlagSet("qs-tui", flag.ContinueOnError)
	fs.SetOutput(io.Discard)
	fs.Usage = func() {}
	urlFlag := fs.String("url", "", "")
	tzFlag := fs.String("tz", "", "")
	configFlag := fs.String("config", "", "")
	versionFlag := fs.Bool("version", false, "")
	helpFlag := fs.Bool("help", false, "")
	if err := fs.Parse(args[1:]); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			fmt.Fprint(stdout, usageText)
			return 0
		}
		fmt.Fprintln(stderr, "qs-tui:", err)
		fmt.Fprint(stderr, usageText)
		return 2
	}
	if fs.NArg() > 0 {
		fmt.Fprintf(stderr, "qs-tui: unexpected argument %q\n", fs.Arg(0))
		fmt.Fprint(stderr, usageText)
		return 2
	}
	if *helpFlag {
		fmt.Fprint(stdout, usageText)
		return 0
	}
	if *versionFlag {
		fmt.Fprintf(stdout, "qs-tui %s\n", version)
		return 0
	}
	set := map[string]bool{}
	fs.Visit(func(f *flag.Flag) { set[f.Name] = true })
	resolved, err := config.Resolve(config.FlagValues{
		URL: *urlFlag, TZ: *tzFlag, Config: *configFlag,
		URLSet: set["url"], TZSet: set["tz"], ConfigSet: set["config"],
	}, lookupEnv, nil, nil)
	if err != nil {
		fmt.Fprintln(stderr, "qs-tui:", err)
		return 2
	}
	client, err := qsapi.NewClient(resolved.URL, nil)
	if err != nil {
		fmt.Fprintln(stderr, "qs-tui:", err)
		return 2
	}
	readCredential, appendCredential := credentialPair(lookupEnv)
	color := true
	if _, ok := lookupEnv("NO_COLOR"); ok {
		color = false
	}
	if term, ok := lookupEnv("TERM"); ok && term == "dumb" {
		color = false
	}
	m := app.New(app.Options{
		Client:             client,
		URL:                resolved.URL,
		ConfigPath:         resolved.ConfigPath,
		Zone:               resolved.Zone,
		IncludeRetroactive: true,
		ReadCredential:     readCredential,
		AppendCredential:   appendCredential,
		Color:              color,
	})
	program := tea.NewProgram(m, tea.WithAltScreen())
	if _, err := program.Run(); err != nil {
		if errors.Is(err, tea.ErrInterrupted) {
			return 0
		}
		fmt.Fprintln(stderr, "qs-tui:", err)
		return 1
	}
	return 0
}
