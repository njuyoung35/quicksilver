# quicksilver — development commands
# The container is ephemeral: installs are recorded in docs/_agent/installs.md.

set shell := ["bash", "-uc"]

repo := justfile_directory()

default:
    @{{just_executable()}} --list

bootstrap:
    "{{repo}}/scripts/bootstrap.sh"

# Install root and workbench-bundle dependencies with a workspace-local cache.
setup:
    cd "{{repo}}" && npm_config_cache="{{repo}}/.cache/npm" npm install --no-fund --no-audit
    cd "{{repo}}/bundles/qs-workbench" && npm_config_cache="{{repo}}/.cache/npm" npm install --no-fund --no-audit

# Build the product UI bundle.
build:
    cd "{{repo}}/bundles/qs-workbench" && npm run build:workbench

# Run the product server; build the UI first.
dev port="18081": build
    cd "{{repo}}" && QS_PORT={{port}} QS_ROOT="{{repo}}/dev/qs-root" node bundles/qs-server/dev.mjs

# Host the product Workbench bundle against an existing root.
# QS_ROOT and QS_SPACES can point at a persistent deployment root/manifest.
host port="18081": build
    cd "{{repo}}" && QS_PORT={{port}} QS_ROOT="${QS_ROOT:-{{repo}}/dev/qs-root}" QS_SPACES="${QS_SPACES:-{{repo}}/spaces.edn}" node bundles/qs-server/dev.mjs

# Data-only server composition for headless checks.
server:
    cd "{{repo}}" && QS_PROFILE=server QS_ROOT="{{repo}}/dev/qs-root" node bundles/qs-server/dev.mjs

seed:
    mkdir -p "{{repo}}/dev/qs-root/spaces/notes"
    cp -R "{{repo}}/dev/seed/notes/." "{{repo}}/dev/qs-root/spaces/notes/"

check:
    cd "{{repo}}" && npm run check
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/workbench-shell
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/qs-mobile
    cd "{{repo}}" && node bin/qs.mjs dev check plugins/qs-objects

# Contract tests use synthetic roots and loopback only.
test:
    cd "{{repo}}" && npm run test:contracts
    cd "{{repo}}" && npm run test:ui
    cd "{{repo}}/packages/qs" && npm test

# Browser tests need the workbench bundle installed and Chromium.
test-browser:
    cd "{{repo}}/bundles/qs-workbench" && npm run test:browser:built

cli-test:
    cd "{{repo}}/packages/qs" && npm test

qs *args:
    cd "{{repo}}" && node bin/qs.mjs {{args}}

qd *args:
    cd "{{repo}}" && node bin/qs.mjs dev {{args}}

discovery port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/discovery" | jq .

spaces port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/spaces" | jq .

pages space="docs" port="18081":
    curl -fsS "http://127.0.0.1:{{port}}/api/spaces/{{space}}/pages" | jq .
