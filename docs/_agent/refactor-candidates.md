---
title: Client refactor candidates — policy to modules, thin browser adapters
author: deepseek
date: 2026-12-06
status: implemented through step 6 (incremental)
---

# Client refactor candidates

## 0. Hard boundary first

`plugins/*/modules/*.mod.cljc` is loaded by nbb **on the server**. The browser
bundle is built by esbuild from `client/src/**/*.js`; it cannot import a
`.mod.cljc` file directly.

So "move this JS file to a Clojure module" has two very different meanings:

1. **Policy/data move** — the module later declares schema/conditions/defaults,
   the browser keeps a tiny generic interpreter. This works today.
2. **Implementation move** — the function itself must run in the browser.
   That requires a client ClojureScript build (squint/shadow-cljs) or generated
   JS. It is a build-system project, not a file move.

The current `qs-*` modules are server-side and cannot replace `when.js`,
`command-args.js` or `input-prefix.js` at runtime.

## 1. Candidates, highest value first

| # | Candidate | Move to | Value | Risk |
| --- | --- | --- | --- | --- |
| 1 | `edn-language.js` custom tokenizer | dependency | real EDN/Clojure parser | done |
| 2 | `util.buildTree` | `qs.spaces` server payload | explorer renderer consumes normalized tree; removes client ordering/empty logic | medium |
| 3 | `command-args` normalization/defaults | server command metadata + small client resolver | one schema source; less JS policy | medium |
| 4 | command namespace list for `/` mode | `qs-workbench` payload | palette no longer derives namespaces; input-prefix only parses | low |
| 5 | `when` grammar/validation | compile when strings server-side to AST; client evaluates AST | one grammar implementation; smaller client parser | high |
| 6 | `main.js` view-type registry | module `:client`/view-type contributions + generated build registry | modules own registration | high |
| 7 | `workbench.js` | split shell/context/commands/gestures/recovery | maintainability | low |
| 8 | `objects.js` renderer | keep client, module view type | plugin ownership boundary already OK | low |
| 9 | `components/explorer.js` | split tree/focus/DnD/edit; keep Lit | maintainability | low |
| 10 | `util.parseRoute` | shared CLJC route parser | URL semantics one place | low |
| 11 | `input-prefix.js` parser | server prefix metadata + tiny client adapter | future prefixes; no JS policy | low/medium |
| 12 | `command-args.js` implementation | shared CLJC + client CLJS build | literal Clojure implementation | very high |

## 2. `command-args`

Current JS does:

- normalize raw `:args` maps
- resolve `:source`/`:default` from client context
- identify missing required fields
- construct visible form fields

What belongs where:

- **server/module**: argument descriptors, labels, defaults, validation names,
  form title/submit, command metadata. Already in `file.cljs`.
- **client**: resolve current `space`/`currentPath`/selection; render form;
  invoke command. This is UI adaptation and cannot be server-only because the
  context lives in the browser.
- **shared CLJC**: if we add a client CLJS build, move pure normalization/
  missing-field logic to `qs.commands.arguments` and import generated JS.

Recommendation: keep `command-args.js` as a **thin browser adapter** for now;
move descriptors fully server-side (done for `file:*`) and add **server-side
argument validation** shared with the handler. Do not pretend a `.mod.cljc`
can replace it.

## 3. `input-prefix`

Definitions are already in `qs-input-prefixes.mod.cljc`. The remaining JS is:

- parse a leading prefix
- normalize a fragment
- derive namespace suggestions from commands
- insert a commit template

Suggested next move:

- server adds `:command-namespaces` (name + count) to the workbench payload;
- `input-prefix.js` only parses prefix/commit and filters the server-provided
  list. This is a small, real move of policy to Clojure without moving the
  browser UI.

## 4. `when`

Conditions depend on live browser state (`focus`, `menu`, target, visibility),
so evaluation must stay client-side.

Two good options:

1. **Keep the evaluator (current)**: `when.js` is a small platform primitive;
   move all condition strings into module/view EDN (already true).
2. **Compile in Clojure**: server parses when strings into an AST at payload
   time; client evaluates the AST. This moves grammar to Clojure and removes a
   custom parser, but adds a schema/version and a compile step.

Recommendation: option 2 if conditions grow; otherwise keep the evaluator and
treat it like a regex/DOM primitive. Do not move the evaluator to a server
module; it would require a server round-trip per keydown.

## 5. Other client files

- `main.js` — hand-written `registerType` list. Candidate for a generated
  registry from plugin `:views` types and module `:client` metadata. Needs a
  build step that emits imports.
- `util.js` — `parseRoute` and `buildTree` are pure. `buildTree` should become
  server data; `parseRoute` can stay thin or become CLJC.
- `workbench.js` (1300+ lines) — split:
  - shell/layout
  - command invocation gateway
  - focus scope/context values
  - mobile gestures
  - recovery
  - developer tools
  This is the largest single maintainability win and does not require a
  runtime change.
- `components/explorer.js` (600+ lines) — split tree renderer, focus/roving,
  inline editor, drag/drop. Commands/menus/keybindings are already EDN.
- `components/overlay.js` — palette/picker renderers. Prefix/namespace policy
  can move to server data (see above); keep DOM/keyboard rendering.
- `store.js`, `api.js`, `base.js`, `registry.js` — client platform; keep.
- `icons.js` — Lucide adapter; keep (third-party JS).
- `edn-language.js` — now a thin wrapper over the Lezer Clojure/EDN language;
  keep.

## 6. If literal Clojure client code is required

Add a small client CLJS build (recommend **squint** for this codebase, or
shadow-cljs if full CLJS tooling is desired) and compile shared CLJC:

```text
client/src/core/command_args.cljc  → generated JS
client/src/core/input_prefix.cljc  → generated JS
client/src/core/when.cljc          → generated JS
```

Then:
- `.mod.cljc` can own CLJC policy modules imported by both nbb and the browser.
- Lit components stay JS (DOM interop is the correct boundary).
- Avoid rewriting CodeMirror/Lit; only compile pure helpers.

This is a real architectural change; estimate separately.

## 7. Progress

1. **EDN/Clojure highlighter** — done (`@codincod/codemirror-lang-clojure`).
2. **Server tree + command namespaces** — done. `spaces/tree` has nested `:tree`; switch-space/file patches carry it; workbench carries `:command-namespaces`; explorer consumes server tree.
3. **Workbench/explorer split** — done incrementally: `shell.js`, `gestures.js`, `components/recovery.js`, `components/devtools.js`, `explorer-tree.js`; workbench/renderer files are smaller.
4. **Argument schema normalization** — done server-side in `qs.commands/metadata`; legacy shorthand is canonicalized.
5. **Client view-type registry** — done via component self-registration; `main.js` is now import-only. A server-manifest-generated registry remains a future enhancement because ES module imports still require a bundler manifest.
6. **When AST compiler** — done: `qs.when` compiles client conditions server-side; client evaluates AST.
7. **Squint client core** — scaffolding + first migration: `client/core/when.cljs` compiles to generated JS for AST evaluation. `command-args.js` and `input-prefix.js` remain thin browser adapters because their policy/schema is now server/module-owned; migrating them literally is optional follow-up.

## 8. Remaining optional work

- Generate client view imports from server/module manifests.
- Move `command-args` / `input-prefix` pure helpers to squint CLJC if literal Clojure browser runtime is desired.
- Further split workbench command invocation/context into standalone JS services.

## 9. EDN/Clojure highlighting

- Replaced the custom `StreamLanguage` in `client/src/edn-language.js` with
  `@codincod/codemirror-lang-clojure` (Lezer; covers Clojure, ClojureScript,
  `.cljc` and EDN).
- `codemirror-lang-edn` is a CodeMirror 0.19-era template package and is not
  compatible with the current CodeMirror 6 stack.
- Added `ednHighlightStyle` for keywords/strings/numbers/comments/brackets.
