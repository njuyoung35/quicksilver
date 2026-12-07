# Building and verifying the standalone UI runtime

From `ui-runtime`, use Node 22+ (tested with Node 24), JDK 21 on `PATH`, and npm. Shadow resolves Replicant 2026.07.1 from Clojars and the compiler from Clojars and Maven Central. There is no Clojure CLI dependency.

```sh
npm ci
npm test                   # shadow-cljs :node-test, then the Node test runner
npm run install:browser    # install Playwright's headless Chromium
npm run test:browser       # optimized static build, then Chromium integration tests
```

`npm run dev` (`just dev`) runs the Shadow browser watcher at `http://127.0.0.1:8765`. That static server has no `/api/*`, so use `http://127.0.0.1:8765/?surface=lab` for the P1 lab; the data workbench is served by the root QS server (`just dev` on 18081). To look at an optimized release, run `npm run build`, then `npm run preview` (`just preview`); use `npm run preview -- 8766` for a different loopback port, and append `?surface=lab` for the lab. Dev and preview are foreground commands; stop them with Ctrl-C. The release is static: serve the `public` directory, which includes generated `public/js/main.js`. That static preview does not use the legacy UI or DSH; the data workbench's API calls need the root QS server.

`npm run test:browser:built` runs the tests against a release already built in `public`; do not run the watcher during release build or verification because the browser targets share their output directory. Playwright starts disposable loopback servers on OS-assigned ports and closes them when each worker finishes. The standalone pull-request workflow uses Node 22/JDK 21 and only triggers for changes to `ui-runtime` or the workflow itself.

## Browser verification scope (UI Runtime report §32–33)

- The actual Zag disclosure accepts mouse/keyboard input and EDN API commands. Alias and canonical commands agree with rendered attributes and observed dimensions.
- Dynamic props apply to the existing generation; controlled state converges from both the application and input. Nested disclosures have distinct ARIA targets and independent state.
- Disposing and recreating the same logical ID rejects older work. Repeated mount/unmount returns live/retiring counts and global DOM listeners to baseline; rerenders do not duplicate the trigger listener.
- Light and dark token values are scoped to the lab. This checks CSS token application, not visual approval or physical-device input.
- The workbench tests boot a disposable QS server: spaces, switch-space, explorer, page open, save, URL reload, dirty guard, palette and layout restore are checked against real API/effects.
- Mobile tests use a 390×844 viewport: menu/close, left and right edge swipes, and drawer content are checked.
- CodeMirror isolation, recursive editor groups and Zag Splitter/Tabs/Dialog/Combobox remain deferred. There are no legacy parity tests.

## Workspace-local tools for this Debian 12 x64 host

The following is a fallback for the restricted worktree environment, **not** a build requirement. Keep all tools in the ignored cache of the original workspace. No system installs or global npm/Maven configuration changes are used.

```sh
tools_dir=/workspace/quicksilver/.cache/qs-ui-tools
jdk=zulu21.54.201-ca-jdk21.0.13.1-linux_x64
mkdir -p "$tools_dir/java-home"
if [ ! -x "$tools_dir/$jdk/bin/java" ]; then
  curl --fail --location --output "$tools_dir/$jdk.tar.gz" "https://cdn.azul.com/zulu/bin/$jdk.tar.gz"
  printf '%s  %s\n' 510696f7da795e08b48432268173b060a49a6a3b05430690e776b5f3ddecac5e \
    "$tools_dir/$jdk.tar.gz" | sha256sum --check && tar -xzf "$tools_dir/$jdk.tar.gz" -C "$tools_dir"
fi
export JAVA_HOME="$tools_dir/$jdk"
export PATH="$JAVA_HOME/bin:$PATH"
export JAVA_TOOL_OPTIONS="-Duser.home=$tools_dir/java-home"
export npm_config_cache=/workspace/quicksilver/.cache/npm
export PLAYWRIGHT_BROWSERS_PATH="$tools_dir/playwright"
npm ci
npm run install:browser
```

When Playwright reports missing shared libraries on this Debian 12 host, extract the distribution's official packages instead of installing them. APT's source list, package indexes, status overlay, downloads and extracted filesystem all stay in the local cache. The normal Playwright browser does not need the following environment overrides on a host with its libraries installed.

```sh
browser_apt="$tools_dir/chromium-apt"
mkdir -p "$browser_apt/lists/partial" "$browser_apt/archives/partial" \
  "$browser_apt/debs" "$browser_apt/root" "$browser_apt/font-cache"
printf 'deb [signed-by=/usr/share/keyrings/debian-archive-keyring.gpg] https://deb.debian.org/debian bookworm main\n' > "$browser_apt/sources.list"
touch "$browser_apt/status"
printf '%s\n' \
  'Dir::Etc::Parts "-";' 'Dir::Etc::main "/dev/null";' \
  "Dir::Etc::sourcelist \"$browser_apt/sources.list\";" 'Dir::Etc::sourceparts "-";' \
  "Dir::State::status \"$browser_apt/status\";" "Dir::State::lists \"$browser_apt/lists\";" \
  "Dir::Cache::archives \"$browser_apt/archives\";" \
  'Dir::Cache::pkgcache "";' 'Dir::Cache::srcpkgcache "";' 'Acquire::Languages "none";' > "$browser_apt/apt.conf"
(
  set -e
  cd "$browser_apt/debs"
  export APT_CONFIG="$browser_apt/apt.conf"
  apt-get update
  apt-get -o Dir::State::status=/var/lib/dpkg/status --simulate --no-install-recommends install \
    libglib2.0-0 libnspr4 libnss3 libatk1.0-0 libatk-bridge2.0-0 libdbus-1-3 libx11-6 \
    libxcomposite1 libxdamage1 libxext6 libxfixes3 libxrandr2 libgbm1 libxcb1 \
    libxkbcommon0 libasound2 libatspi2.0-0 libfontconfig1 fonts-liberation > "$browser_apt/plan.txt"
  awk '/^Inst / {print $2}' "$browser_apt/plan.txt" | xargs -r apt-get download
  for package in ./*.deb; do
    [ -f "$package" ] || continue
    dpkg-deb --extract "$package" "$browser_apt/root"
  done
)
printf '%s\n' '<?xml version="1.0"?>' '<!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">' '<fontconfig>' \
  "  <dir>$browser_apt/root/usr/share/fonts</dir>" "  <cachedir>$browser_apt/font-cache</cachedir>" '</fontconfig>' > "$browser_apt/fonts.conf"
export LD_LIBRARY_PATH="$browser_apt/root/usr/lib/x86_64-linux-gnu:$browser_apt/root/lib/x86_64-linux-gnu${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export XKB_CONFIG_ROOT="$browser_apt/root/usr/share/X11/xkb"
export FONTCONFIG_FILE="$browser_apt/fonts.conf"
npm run test:browser
```
