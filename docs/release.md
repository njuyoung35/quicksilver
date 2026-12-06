---
title: Release and GitHub publication
author: DeepSeek Harness
date: 2026-12-06
---

# Release and GitHub publication

Target repository: <https://github.com/njuyoung35/quicksilver>

The repository is committed locally with:

```text
DeepSeek Harness <deepseek-harness@users.noreply.github.com>
```

The commit author/email are also recorded in `AUTHORS` and in both package
manifests. The GitHub remote is `origin` and the branch is `main`.

## Push

A GitHub credential is required for the first push. Use a fine-grained PAT with
`contents: write` on `njuyoung35/quicksilver`, or an SSH key registered on that
account:

```sh
# HTTPS + PAT
git push -u origin main

# or SSH
git remote set-url origin git@github.com:njuyoung35/quicksilver.git
git push -u origin main
```

No credential is embedded in this repository, its remotes, or the agent
transcript. Do not append a token to the repository URL.

## npm publication

The CLI/MCP package is `packages/qs` (`@njuyoung35/qs`). The intended install is:

```sh
npx -y @njuyoung35/qs help
npx -y @njuyoung35/qs mcp
```

Publishing requires npm ownership of the `@njuyoung35` scope and an `NPM_TOKEN`
repository secret. The npm account uses 2FA for publishes as of npm 11; a
classic web login token cannot publish without an OTP. Create a **Granular
Access Token** with package read/write access to `@njuyoung35` and **bypass 2FA**
enabled, then add it as the repository secret `NPM_TOKEN`.

The `publish-cli.yml` workflow runs on a `qs-v*` tag or manual dispatch from the
`npm` environment, with provenance. Alternatively, set `NPM_TOKEN` in the
publishing shell and run `npm publish` locally.

```sh
cd packages/qs
npm ci
npm test
npm pack --dry-run
npm publish --access public --provenance
```

## Skills

After the repository exists at GitHub:

```sh
npx skills add njuyoung35/quicksilver
```

The skills are thin wrappers around the API/CLI; they are not a second
implementation and contain no credentials.

## Verification

```sh
./.tools/just check
./.tools/just smoke
./.tools/just cli-test
```

The live Tailscale host is `https://qs.crayfish-hapatonic.ts.net`. API callers
must configure `QS_URL`, `QS_TOKEN` and `QS_SPACE`; see [API](api-v1.md).

## Git object format vs content hashes

GitHub repositories currently use Git's **SHA-1 object format** for commits,
trees and blobs. This is unrelated to Quicksilver's PIM content hashes: blobs,
preview digests and vocabulary digests use **SHA-256** as described in the API.

Check a working copy before pushing:

```sh
git rev-parse --show-object-format   # must be sha1 for GitHub
git rev-parse HEAD                   # 40 hex characters
```

A SHA-256 Git repository cannot be converted in place into a SHA-1 repository.
If a different clone prints `sha256`, recreate the repository with
`git init --object-format=sha1`, fetch the intended commits into it, and push
from that SHA-1 repository. The current `/workspace/quicksilver` repository is
SHA-1, so it is not the source of a hash-algorithm mismatch.


## Tarball fallback

The package tarball is committed at:

```text
packages/qs/release/njuyoung35-qs-0.1.0.tgz
```

It can be executed without npm publication:

```sh
npx -y https://raw.githubusercontent.com/njuyoung35/quicksilver/main/packages/qs/release/njuyoung35-qs-0.1.0.tgz help
```

Regenerate it with `npm pack --pack-destination release` after any source change
and bump the version before tapping a new tarball.


## Hosted tarball (no GitHub push required)

The running server serves the same package at:

```text
https://qs.crayfish-hapatonic.ts.net/release/qs-cli.tgz
```

```sh
npx -y https://qs.crayfish-hapatonic.ts.net/release/qs-cli.tgz help
```

This route is served from `packages/qs/release` on the server. It is a fallback
until the GitHub remote and npm publication are updated.
