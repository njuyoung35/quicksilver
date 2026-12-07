# quicksilver — development commands
# The container is ephemeral: every install is recorded in docs/_agent/installs.md.

set shell := ["bash", "-uc"]

repo := justfile_directory()

# List available recipes.
default:
    @{{just_executable()}} --list

# Install project-local just into .tools/ (idempotent).
bootstrap:
    "{{repo}}/scripts/bootstrap.sh"

# Install node dependencies (nbb, markdown-it) with a workspace-local npm cache.
setup:
    cd "{{repo}}" && npm_config_cache="{{repo}}/.cache/npm" npm install --no-fund --no-audit

# Build the legacy workbench client bundle (esbuild + Tailwind/daisyUI).
client:
    cd "{{repo}}" && node client/build.mjs

# Show the active UI hosting mode and whether its build is present.
ui:
    @cd "{{repo}}" && node ui-mode.mjs status

# Switch UI hosting. Usage: just use legacy | just use declarative.
use mode:
    @cd "{{repo}}" && node ui-mode.mjs set {{mode}}

# Build the selected UI hosting target (legacy or declarative).
ui-build:
    @cd "{{repo}}" && node ui-mode.mjs build

# Test the declarative runtime in its own toolchain.
ui-test:
    cd "{{repo}}/ui-runtime" && npm test

# Headless smoke test for the legacy workbench client.
smoke: client
    cd "{{repo}}" && node client/smoke.mjs
    cd "{{repo}}" && node server/smoke.mjs

# Run the qs server with the selected UI hosting target.
dev port="18081": ui-build
    cd "{{repo}}" && QS_PORT={{port}} QS_ROOT="{{repo}}/dev/qs-root" node dev.mjs

# Copy the sample space into the dev root.
seed:
    mkdir -p "{{repo}}/dev/qs-root/spaces/notes"
    cp -R "{{repo}}/dev/seed/notes/." "{{repo}}/dev/qs-root/spaces/notes/"

# Static checks that do not need a running server.
check:
    cd "{{repo}}" && node --check index.js
    cd "{{repo}}" && node --check boot.mjs
    cd "{{repo}}" && node --check render.mjs
    cd "{{repo}}" && node --check dev.mjs
    cd "{{repo}}" && node --check ui-mode.mjs
    cd "{{repo}}" && node --check bin/qs.mjs
    cd "{{repo}}" && node --check bin/qd.mjs
    cd "{{repo}}" && node --check cli/main.mjs
    cd "{{repo}}" && node --check client/build.mjs
    cd "{{repo}}" && node --check scripts/make-pwa-icons.mjs
    cd "{{repo}}" && node client/build.mjs
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/qs-workbench
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/qs-mobile
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/qs-objects

# Test the self-contained CLI/MCP package.
cli-test:
    cd "{{repo}}/packages/qs" && npm test

# Run the quicksilver CLI (qs ...).
qs *args:
    cd "{{repo}}" && node bin/qs.mjs {{args}}

# Alias for `qs dev` (qd ...).
qd *args:
    cd "{{repo}}" && node bin/qs.mjs dev {{args}}

# Query a running dev server's discovery report.
discovery port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/discovery" | jq .

# List registered spaces.
spaces port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/spaces" | jq .

# List pages in a space (default: docs).
pages space="docs" port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/spaces/{{space}}/pages" | jq .
