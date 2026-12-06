---
title: PIM import API notes
author: deepseek
date: 2026-12-06
status: blocked-on-upstream
---

# PIM import API notes

The API contract will be supplied by the source machine. This page records the
server-side constraints so the eventual contract can be implemented without
rework.

The API is not only file I/O. Uploaded bytes must become PIM records, and the
source machine may need to create, classify, relate and correct objects. The
incoming report should define both the material-transfer surface and the
object-model operation surface.

## Two surfaces

### Material/file surface

- upload archives, files or chunks;
- manifest/checksum verification;
- content-addressed storage under `.qs/materials`;
- extraction status and source coverage.

### Object-model surface

The source machine may send records and operations rather than only files:

- create/append a PIM record with a stable `:ref`;
- classify an existing record (type/tags/format/placement);
- add/remove a typed relation;
- attach a material to an artifact/message/task;
- correct a record under an existing revision;
- query records by type, period, source, relation and triage state;
- submit an import batch whose records reference uploaded materials.

The contract must say whether these are separate endpoints or one batch
operation. In either case the server applies the same validation before commit.

## Invariants

- staging path is always under `<space>/.qs/imports/<job>/`;
- no upload path may escape that directory;
- a job is not visible as PIM data until commit;
- checksum and byte size are verified before extraction;
- commit is idempotent by import job/source key;
- provenance fields are append-only;
- every import produces a human-readable report.

## Candidate resource shape (not implemented)

```text
POST   /api/spaces/:space/imports        create job / receive manifest
PUT    /api/spaces/:space/imports/:id/... upload content or chunks
POST   /api/spaces/:space/imports/:id/commit
GET    /api/spaces/:space/imports/:id

# object-model operations — shape is illustrative only
POST   /api/spaces/:space/pim/records    append or batch-upsert records
GET    /api/spaces/:space/pim/records    query by type/ref/time/relation
POST   /api/spaces/:space/pim/classify   propose a classification
POST   /api/spaces/:space/pim/relations  add/remove a typed relation
```

Names, auth, chunking and archive semantics must follow the upstream document.
No endpoint is implemented from this sketch.

## Manifest fields needed

```clojure
{:import/id "..."
 :source/machine "..."
 :source/path "..."
 :source/bytes 123
 :source/sha256 "..."
 :source/mtime "..."
 :source/format :pim/format-hint
 :bundle/coverage :unknown}
```

## Open questions

- Is the upload an archive, a directory tree, or file-by-file?
- Is a manifest generated on the source machine?
- Does the API need resumable chunks?
- Should commit write records directly or only stage for review?
- Which fields identify the same record across devices?
- Does the source machine send PIM records, provider-native records, or both?
- Are object-model operations part of the import job or a long-lived API?
- How are relation removals, corrections and revision conflicts represented?
- Can a batch succeed partially, or is it all-or-nothing?
- Does the source machine need read access to the adopted object model before
  sending records?
