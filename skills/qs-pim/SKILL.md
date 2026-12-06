---
name: qs-pim
description: Work with Quicksilver PIM records and vocabulary. Use when classifying records, creating typed records, relating objects, or querying by type, tag and time through the qs API.
license: MIT
metadata:
  author: DeepSeek Harness
  homepage: https://github.com/njuyoung35/quicksilver
---

# Quicksilver PIM

The active vocabulary is data in the space, not a client constant. Read it
first:

```sh
qs vocab --space monospace
```

The vocabulary response contains types, required fields, facets, relations,
views, formats and the source digest. A record has:

```clojure
{:ref ["space-id" "record-id"]
 :type :pim/capture
 :revision "rev:…"
 :recorded-at #inst "2026-12-06T…"
 :fields {:pim/body "…" :pim/tags #{"role/scratch"}}
 :origin :human}
```

## Query

```sh
qs records query --type pim/capture --space monospace
qs records query --tag role/scratch --space monospace
```

Use the EDN form when type/tag is not enough:

```sh
qs records query --body '{:where {:types #{:pim/task} :tags-all #{"role/deliverable"}} :limit 50}' --space monospace
```

## Create/change

Write an ops EDN file, preview, then commit:

```clojure
{:vocabulary {:id :quicksilver/pim :version 2}
 :base []
 :ops [{:op :record/create
        :temp-id "t1"
        :record {:type :pim/capture
                 :fields {:pim/body "captured from an agent"
                          :pim/tags #{"role/scratch"}}}}]}
```

```sh
qs preview --file ops.edn --space monospace
qs commit <preview-id> <preview-digest> --space monospace
```

- Required fields are validated against the vocabulary.
- Use `:record/patch` with `:base [{:ref ["space" "record"] :revision "rev:…"}]`
  for an existing record.
- Use `:link/add` / `:link/remove` for typed relations.
- Provenance and original timestamps are separate from `recorded-at`; preserve
  them in `:meta` when importing.
- A rejected preview is not a commit. Read the error's `:op-index`, path and
  revision before retrying.

Never merge two sources only because their bytes or filenames match. Preserve
the source Ref, source key, slot and observed time.
