---
title: EDN/Clojure editor features
author: DeepSeek Harness
date: 2026-12-06
---

# EDN/Clojure editor features

Markdown fences tagged `edn`, `clojure`, `clj`, `cljc` or `cljs` are handled by
`client/src/edn-editor.js`.

## Highlighting

- highlight.js Clojure grammar (it also reads EDN)
- token classes map to daisyUI semantic colors in `client/styles/input.css`
- the Markdown parser no longer embeds the Lezer Clojure language; the fence
  content is decorated by the editor feature layer

## Rainbow brackets

Brackets are colored by nesting level, cycling through:

| Level | Light | Dark |
| --- | --- | --- |
| 1 | red | red |
| 2 | orange | orange |
| 3 | yellow | yellow |
| 4 | green | green |
| 5 | blue | blue |
| 6 | purple | purple |
| 7 | gray | gray |

The scanner ignores strings, comments, character escapes, and applies only
inside EDN/Clojure code fences. The palette follows Calva's rainbow-bracket
family, ordered as a conventional red→blue rainbow.

## Folding

`foldGutter`, `foldKeymap` and a custom `foldService` provide:

- heading sections, from a heading to the next heading of equal or higher level;
- EDN code fences, from the opening fence to its closing fence.

Folding a heading hides its EDN fences and content. Keyboard bindings come from
CodeMirror's `foldKeymap`; gutter markers are clickable.

## Verification

```sh
node client/build.mjs
node client/smoke.mjs
```

Live check: open a page with an EDN fence at the top of the editor, then inspect
`.qs-rainbow-*` and `.qs-hljs-*` spans and the fold gutter.
