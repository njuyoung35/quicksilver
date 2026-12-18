---
title: PIM vocabulary and import plan
author: deepseek
date: 2026-12-06
status: draft
human_read_pct: null
---

# PIM vocabulary and import plan

## 1. What changed

The external PIM pack started as a review draft. The monospace space now has an
adopted, Quicksilver-shaped vocabulary:

- `Library/PIM.md` — the full PIM vocabulary (types, fields, facets, relations,
  views, formats, tag axes, format policy) plus the foundational value,
  classification, contract and policy appendix.
- `Library/Objects.md` — the stateful object model using that vocabulary.
- `config.md` — space data root and PIM/import settings.

The pack's document IDs are retained as `:pim/id` so mapping back to the
external draft remains possible. Internal type/relation keys are unqualified
(`:capture`, `:derived-from`) to match the existing object model and handles.

## 2. Data root

The monospace vault is no longer inside the Quicksilver checkout:

```text
/var/lib/qs/spaces/monospace/
  config.md
  Library/
    Objects.md
    PIM.md
  .qs/
    entries.edn          # object-index entries (existing)
    imports/             # upload/import staging; not committed data
    backup/              # pre-change snapshots
```

`spaces.edn` points at the absolute path. A space is data: it can grow without
changing the repository, and server backups can own the path.

Future PIM data uses the same space-local pattern:

```text
.qs/
  pim/records.edn        # append-only PIM records (proposed)
  pim/revisions/         # optional per-record history
  materials/<sha256>     # source bytes, content-addressed
  imports/<job>/         # uploaded archives and manifests
  indexes/               # rebuildable projections
```

Markdown pages remain the human-readable surface. Bulk records belong in the
sidecar, not in pages.

## 3. Our PIM shape

A record has:

```clojure
{:ref [space-id "record-id"]
 :type :capture
 :revision "rev:..."
 :recorded-at "2026-12-06T..."
 :fields {:body "..."
          :tags #{"topic/pkm"}}
 :origin :human}
```

Rules:

- `recorded-at` is the first record time, not the last edit.
- revisions are opaque and compared, never parsed as a date.
- type/field/facet rules come from `Library/PIM.md`.
- provenance (`source-ref`, `source-key`, `source-time`, `observed-at`) survives
  import even when the classification is later corrected.
- the object index is a rebuildable projection over records and pages.

## 4. Feature map

| # | Feature | State | Notes |
| --- | --- | --- | --- |
| 1 | PIM vocabulary in monospace | done | PIM page + object model |
| 2 | external data root | done | `/var/lib/qs/spaces/monospace` |
| 3 | import staging layout | done | `.qs/imports` + backup |
| 4 | transfer/object API | implemented subset | blobs, previews, transactions, record ops |
| 5 | PIM record store | done | `.qs/pim/state.edn` + append-only commits |
| 6 | record validation | done (basic) | required fields at preview/commit |
| 7 | PIM views | next | inbox, atlas, calendar, today, efforts, archive |
| 8 | format classification | later | format namespace and ambiguity policy |
| 9 | materials/source manifest | later | hash-addressed files, source ranges |
| 10 | bulk import verification | later | dry-run, checksums, reports |
| 11 | relation traversal | later | incoming/outgoing views |
| 12 | revision/history browser | later | Core history for corrections |

## 5. Import pipeline

The API contract arrived and is implemented as the v1 EDN API. It covers
material transfer and object-model operations. The provider-specific importer
and archive runner remain future work:

1. **stage** — receive an upload into `.qs/imports/<job>/incoming/`.
2. **manifest** — require a manifest with source path, size, sha256, mtime and
   optional provider keys.
3. **verify** — reject checksum/size mismatches before extraction.
4. **inspect** — classify formats and PIM type candidates without mutating
   adopted records.
5. **materialize** — move verified source bytes to `.qs/materials/<sha256>`.
6. **ingest** — append PIM records and/or create Markdown pages.
7. **index** — rebuild `.qs/indexes`; leave the original upload report.
8. **report** — counts, unknown formats, duplicates, failed records.

Safety rules:

- no partial import is visible as committed data;
- idempotency by source key + content hash;
- path traversal is rejected at extraction;
- quota/temporary-space checks happen before writing;
- imported provenance is never replaced by a later classification;
- the source archive can be retained or removed by explicit policy.

## 6. API — pending importer design

The [v1 API](../architecture/api-v1.md) already offers blob, preview, and commit operations. The source-machine design will inform orchestration on top of these; the following are questions, not new endpoints. Consider two surfaces:

**material transfer** — archive/chunks, manifest, checksums, extraction paths,
retention and size limits;

**object-model operations** — append records, classify types/tags/formats,
add/remove typed relations, attach materials, correct revisions, query records
and decide commit semantics.

The incoming contract needs to answer:

- single archive vs. many files vs. resumable chunks;
- authentication and source-machine identity;
- idempotency key and retry semantics;
- manifest format and checksum algorithm;
- commit vs. dry-run behavior;
- maximum size and retention policy;
- how extraction paths and duplicate names are resolved;
- whether records arrive as PIM records, provider-native records, or both;
- how relation/correction operations and partial failures are represented.

The server-side interface should stay small: one import job resource, one
manifest, a staging state and a commit/report step. See
[PIM import API notes](../architecture/pim-import-api.md).

## 7. Next implementation slices

1. Preserve the shipped `state.edn` / commit / receipt contract when separating host and PIM.
2. Consider PIM record projections independently of the [Markdown index](markdown-objects.md).
3. a read-only `objects/pim` view for counts, unknown types and import jobs.
4. import manifest reader + checksum verification (without HTTP).
5. upload endpoint once the contract arrives.
6. views and format classification after real data is staged.
