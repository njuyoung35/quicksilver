---
title: Quicksilver v1 PIM API
author: DeepSeek Harness
date: 2026-12-06
status: implemented subset
human_read_pct: null
---

# Quicksilver v1 PIM API

This is the server design derived from the extension report (`EXT-013`–`EXT-025`)
and the PIM vocabulary in monospace. The goal is one stable external contract for
the browser, CLI, skills and MCP; the browser keeps its existing `/api` JSON
surface.

## 1. Address and URL grammar

The public base URL is:

```text
https://qs.crayfish-hapatonic.ts.net
```

- Human workbench: `/{space}/{path}` (clean alias) and `/s/{space}/{path}`
  (canonical history URL); the space name is always in the URL.
- API: `/v1/spaces/{space}/...`; the space name is the URL segment, while
  responses also expose the opaque `:space/id`.
- Logical source address: `qs://space/{space}/{path}`.
- `POST /v1/resolve` resolves a logical address or a source reference.
- The API uses `application/edn` for structured requests and responses.
  Unknown readers, duplicate map keys and extra form fields are rejected.
- Blobs use `application/octet-stream`.

The Tailscale host terminates HTTPS. Do not put an API token in a human URL,
browser history, a `Referer`, or a query string.

## 2. Authentication and scopes

API callers send:

```http
Authorization: Bearer <token>
```

Scopes:

| Scope | Allows |
| --- | --- |
| `:space/read` | space metadata, vocabulary, records, query, changes, blobs, previews, object index |
| `:space/prepare` | staging blobs and creating previews |
| `:space/commit` | committing previews and reading transaction receipts |

Server token sources, in order:

1. `QS_API_TOKEN` environment variable (single operator, all scopes);
2. `<root>/auth.edn`:

```clojure
{:version 1
 :tokens [{:token "replace-with-secret"
           :subject "source-machine"
           :scopes #{:space/read :space/prepare :space/commit}}]}
```

When neither is configured, **loopback requests** are treated as the local owner
so the embedded development server and smoke tests work. Remote requests are
then rejected with `401`. Configure a token before exposing the API beyond
localhost.

Generate a token with:

```sh
node scripts/qs-token.mjs --subject source-machine --scopes read,prepare,commit
```

The browser `/{space}/...` (and `/s/...`) surface is protected by the Tailscale
network/host; it does not read the API Bearer token. For a public deployment, put the reverse proxy or
Tailscale identity in front of the UI as well.

Never print `QS_TOKEN` in a model context, shell transcript, commit or issue.

## 3. Endpoints

All success bodies are EDN unless noted.

| Method and path | Purpose | Scope |
| --- | --- | --- |
| `GET /v1/spaces` | registered space names/kinds | read |
| `POST /v1/resolve` | resolve `qs://`/SourceRef | read |
| `GET /v1/spaces/{space}` | space ID, head, vocabulary, limits | read |
| `GET /v1/spaces/{space}/model` | visible object model + vocabulary + page list | read |
| `GET /v1/spaces/{space}/pages` | Markdown page list | read |
| `GET /v1/spaces/{space}/pages/*path` | one page and frontmatter | read |
| `GET /v1/spaces/{space}/vocabulary` | active PIM types/fields/facets/relations/views | read |
| `GET /v1/spaces/{space}/records/{id}` | current record; `?revision=` or `?at-seq=` | read |
| `POST /v1/spaces/{space}/query` | snapshot query | read |
| `GET /v1/spaces/{space}/changes?after=&limit=` | commit feed | read |
| `GET /v1/spaces/{space}/objects` | read-only object-index projection | read |
| `PUT /v1/spaces/{space}/blobs/{sha256}` | stage/verify bytes | prepare |
| `GET /v1/spaces/{space}/blobs/{sha256}` | read verified bytes | read |
| `POST /v1/spaces/{space}/previews` | create immutable preview | prepare |
| `GET /v1/spaces/{space}/previews/{id}` | read preview/request | read |
| `PUT /v1/spaces/{space}/transactions/{operation-id}` | commit preview | commit |
| `GET /v1/spaces/{space}/transactions/{operation-id}` | idempotent receipt | commit |
| `GET /v1/spaces/{space}/revisions/status` | revision mode/head/commits/uncommitted | read |
| `GET /v1/spaces/{space}/revisions?limit=&before=&q=&path=` | revision commit log, optionally one path | read |
| `GET /v1/spaces/{space}/revisions/{rev}` | one commit + changed files | read |
| `GET /v1/spaces/{space}/revisions/{rev}/changes` | changes in one commit | read |
| `GET /v1/spaces/{space}/revisions/{rev}/files/*path` | exact bytes at a revision | read |
| `GET /v1/spaces/{space}/revisions/{rev}/diff?path=` | unified commit/range diff (`text/plain`) | read |
| `GET /v1/spaces/{space}/revisions/diff?from=&to=&path=` | range diff, full revs or `HEAD` | read |
| `POST /v1/spaces/{space}/revisions/init` | enable `manual`/`managed`/`disabled` | commit |
| `POST /v1/spaces/{space}/revisions` | manual Git snapshot | commit |
| `GET /v1/spaces/{space}/revisions/operations/{operation-id}` | idempotent snapshot receipt | read |

Revision routes exist only for Spaces named in the host's `revisionSpaces` allowlist; otherwise they are unregistered or return 404. `rev` must be a full 40/64-character object id. `diff` accepts full revisions, `HEAD`, and `WORKING` (working Markdown compared through an unreferenced tree; no commit is written). The store is a bare shadow Git repository at `<space>/.qs/revisions/git`; see [Git revision store](revision-git.md).

The development [P1 file observation pilot](file-observation.md) adds a separate read-only `GET /v1/spaces/{space}/file-observation` on explicitly enabled Spaces only. It does not change page/record shapes, existing Blob endpoints, or any write permissions. It is not advertised as a generally available PIM capability.

### Space

```clojure
{:space/id "43c08de8-…"
 :space/name "monospace"
 :space/zone "UTC"
 :space/head-seq 1
 :api/version 1
 :api/capabilities #{:records :query :changes :blobs :previews :transactions :vocabulary}
 :vocabulary {:id :quicksilver/pim :version 2 :digest "sha256:…"}
 :limits {:max-edn-bytes 4194304
          :max-blob-bytes 268435456
          :max-ops 200
          :max-page-size 100}}
```

Once PIM writes a record, the persisted space ID remains authoritative. If an
existing model page declares a different ID, space metadata includes
`:space/identity-conflict` with `:committed-id` and `:model-id`; reading the
space does not rewrite the model page or any record references.

### Record

```clojure
{:record {:ref ["space-id" "record-id"]
          :type :pim/capture
          :revision "rev:…"
          :recorded-at #inst "2026-12-06T…"
          :fields {:pim/body "…" :pim/tags #{"role/scratch"}}
          :origin :human}
 :meta {:refer-at {…} :provenance {…} :evidence […]}
 :version {:state :active :seq 1 :committed-at #inst "…" :transaction-id "…"}
 :links [[from-ref :about to-ref]]}
```

`:recorded-at` is the first commit time and does not change on edits. Revisions
are opaque. The vocabulary's type/required-field rules are validated at preview
and commit.

### Query

```clojure
{:where {:types #{:pim/capture} :tags-all #{"role/scratch"}}
 :limit 50
 :cursor 0}
```

Returns `{:snapshot-seq N :items [...] :cursor ...}`. Type/tag filters and a
basic date axis are implemented: `{:date {:axis :refer-at|:occurred|:recorded-at
:from "YYYY-MM-DD" :until "YYYY-MM-DD"}}`. Partial month/year values compare at
their stated precision. Cursor expiry and index-aware pagination remain future
work.

### Blob

`PUT /blobs/{sha256}` verifies the path digest against the received bytes:

- new bytes → `201 {:blob "sha256:…" :bytes N}`;
- same bytes → `200`;
- mismatch → `422 :digest-mismatch`.

### Preview and commit

An ops preview is immutable:

```clojure
{:vocabulary {:id :quicksilver/pim :version 2}
 :base []
 :ops [{:op :record/create
        :temp-id "t1"
        :record {:type :pim/capture
                 :fields {:pim/body "hello"}}}]}
```

Supported ops: `:record/create`, `:record/patch`, `:record/tombstone`,
`:link/add`, `:link/remove`. A preview returns `:preview-id`, `:digest`,
`:items`, `:missing-blobs`, `:expires-at` and the original request. The preview
digest is SHA-256 over a canonical EDN encoding (map keys and set members are
sorted), so semantically identical requests produce the same digest. Commit:

```clojure
{:preview-id #uuid "…"
 :preview-digest "sha256:…"}
```

`operation-id` is client-generated. Re-sending the same ID and body returns the
saved receipt; a different body on the same ID is `409`. Space state, commit
feed and receipt are written together; a failed op writes no state.

### Managed Task operations

The Task Inspector uses the same preview/commit path for two namespaced
operations. They are not generic `:record/patch` calls:

```clojure
{:op :task/derive
 :temp-id "task"
 :source ["space-id" "record-id"]
 :source-revision "rev:…"
 :title "Review source"}

{:op :task/complete
 :ref ["space-id" "task-id"]
 :revision "rev:…"}
```

Derivation creates a `:pim/task` record with `:pim/status :open`, a
`:derived-from` link to the source, and source ref/revision metadata. The
source Capture is not modified. Completion requires the exact current revision
and an open managed Task. Preview/commit items expose `:action`, `:before`,
`:after`, `:source`, and `:source-revision`; receipts retain the existing
transaction/preview/digest fields. Generic mutations that would forge or change
managed Task state return `:managed-task`. A state write whose receipt is
missing returns `:transaction-reconciliation-required`; callers must not
blindly create a new operation or replay the write.

## 4. Object Index API and EXT-025

The current implementation exposes a **read-only projection**:

- `GET /objects` returns active records, the head sequence and page paths.
- `GET /records/{id}` is the canonical record read.
- `POST /query` is the canonical query.
- `GET /changes` is the canonical change feed.

Writing objects always goes through preview/commit; no index endpoint mutates a
raw source. This makes the PIM record the canonical object and the index a
rebuildable projection.

Vocabulary reads are available at `/vocabulary`. Vocabulary *mutation*
(create/retire types, switch pack versions, reindex impact) is deliberately not
implemented yet; it needs its own preview/approval and reindex contract. The
PIM page under `Library/PIM.md` is the data source, not a hidden server constant.

Reindexing is a future operation with explicit scope, base vocabulary digest and
a before/after report. Until it exists, changing the vocabulary page requires a
server restart and does not rewrite existing records.

## 5. Errors and retries

Errors are:

```clojure
{:error/code :revision-conflict
 :error/message "…"
 :error/retry :same-request
 :error/details {:ref […]}}
```

Important codes: `:authentication-required`, `:forbidden`, `:not-found`,
`:validation-failed`, `:digest-mismatch`, `:missing-blob`, `:revision-conflict`,
`:operation-id-reused`, `:preview-expired`, `:vocabulary-changed`,
`:limit-exceeded`. If an uncertain write is retried, reuse the same operation ID
and inspect the receipt; do not generate a new operation for the same intent.

## 6. Client, CLI and MCP

- CLI: `npx -y @njuyoung35/qs ...` ([CLI docs](cli.md)).
- MCP: `npx -y @njuyoung35/qs mcp` ([MCP docs](mcp.md)).
- Skills: [skills/qs](../../skills/qs/SKILL.md) and
  [skills/qs-pim](../../skills/qs-pim/SKILL.md).
- Human UI: `https://qs.crayfish-hapatonic.ts.net/{space}/{path}` or
  `https://qs.crayfish-hapatonic.ts.net/s/{space}/{path}`.

## 7. Implementation boundaries

Implemented now:

- EDN transport, Bearer auth/scopes, space list/info, vocabulary read;
- PIM record create/patch/tombstone/link ops with preview/commit receipts;
- content-addressed blob staging with digest verification;
- query by type/tags, commit feed, object projection;
- CLI and MCP wrappers.

Not yet implemented (explicitly blocked, not simulated):

- vocabulary mutation/version migration and reindex;
- cursor expiry/index-aware pagination;
- full tombstone history browsing beyond the current revision and `at-seq`;
- atomic blob/DB crash recovery beyond the file-backed receipt/state order;
- page content read/write through `/v1` (the existing `/api` JSON surface is for
  the workbench);
- automatic upload/client report importer.
