---
title: PIM import API
author: DeepSeek Harness
date: 2026-12-06
status: implemented subset
human_read_pct: null
---

# PIM import API

The extension report defines material transfer and object-model operations. The
implemented contract is in [API v1](api-v1.md); this page records the import
workflow and the intentionally open parts.

## Material flow

```text
source bytes
  → PUT /v1/spaces/{space}/blobs/{sha256}
  → 201/200 verified blob
  → preview records that reference sha256:…
  → commit preview into a transaction receipt
```

`PUT` checks the URL digest against the received bytes. A mismatch is `422`;
a preview that references an unstaged blob reports `:missing-blobs`, and commit
refuses with `:missing-blob`.

## Object-model flow

1. Read `/vocabulary` and `/model`.
2. Create a preview with `:ops` (`:record/create`, `:record/patch`,
   `:record/tombstone`, `:link/add`, `:link/remove`).
3. Inspect `:items`, `:missing-blobs`, and warnings.
4. Stage missing blobs.
5. Commit with `:preview-id` and `:preview-digest`.
6. Re-read `/records/{id}` and `/changes` for evidence.

Create operations use stable `:source-key`/provenance fields in `:meta`; the
server stores them, but the provider adapter that turns source exports into
these ops is not implemented here. That adapter belongs to the source machine
or the future import runner.

## Implemented guarantees

- immutable previews with digest and expiry;
- idempotent transaction IDs and receipt replay;
- preview base/revision conflict detection;
- vocabulary type/required-field validation;
- `at-seq` historical record reads and `through` change feeds;
- content-addressed blob reads/writes.

## Open

- archive extraction job/HTTP endpoint, path traversal policy and quotas;
- provider-specific manifest → PIM op adapter;
- full byte/DB crash-recovery journal;
- vocabulary migration/reindex.

The extension report's `:migration`, `:meta` and provenance structures are
represented in the record/meta contract, but full archival importer semantics
remain the next slice.
