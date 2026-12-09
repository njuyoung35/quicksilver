---
author: deepseek
---
# Features

초기 인벤토리. 상태 표시: `구현` / `설계` / `미정`.

**구현 순서:** 작업은 주로 이 문서를 기준으로 나아간다. workbench는 뒤로 미루고 **editing & writing**부터 시작한다. tasks, vim mode, embed, transclusion 등은 아직 다루지 않는다. 에디터·선언적 UI는 CodeMirror 6 및 EDN UI 계층 논의가 선행되어야 한다([UI layers](../architecture/packages.md)).

## v1 PIM API

- [x] EDN transport, Bearer auth/scopes, space/vocabulary/model/pages reads
- [x] PIM records, previews, transactions, blobs, query/changes
- [x] CLI/MCP/skills foundations and package docs
- [ ] vocabulary mutation/reindex and full date/revision history

## PIM / records

- [x] PIM vocabulary in monospace (`Library/PIM.md`, `Library/Objects.md`)
- [x] space data root outside the repository (`/var/lib/qs/spaces/monospace`)
- [x] import staging/backup layout
- [ ] upload API (awaiting source-machine contract)
- [ ] PIM record store + validation
- [ ] PIM views and import verification

## Workbench

- [x] overview — pages, tasks(open/done), links, top tags (Dock 구현)
- [ ] config — appearance, editor, layout, widgets, smart quotes, sync, capture, indexing, journal, query, GitHub, key bindings
- [x] console (client log); data/code/libraries/maintenance 미구현

## Editing & writing

- [x] Text editor (CodeMirror 6, 저장)
- [x] EDN/Clojure fence highlighting via highlight.js + rainbow brackets + heading/code-fence folding
- [ ] Live preview (인라인 데코레이션)
- [ ] tasks (checkbox ↔ `task.*.v1` 이벤트)
- [ ] outlining
- [ ] vim mode
- [ ] templates
- [ ] embed / media (blobs + `sha256:`)
- [ ] comment
- [ ] context menu (`-ize`): bold / italic / code / highlight / wiki-link / link / comment
- [ ] line actions: turn into heading/bullet/numbered/task, upload file, add comment (context-aware)

## Link, query, exploring

- [ ] wiki link `[[…]]`
- [ ] linked mention
- [x] explorer (파일 트리: 빈 폴더 옵션 `show-empty-folders`, 기본 표시)
- [x] view container slots (items/toolbar positions)
- [x] view toggles (left/right sidebar, panel, theme)
- [x] explorer v2 (inline create/rename, trash, drag move, EDN context menus)
- [x] Lucide icon system
- [x] developer inspector (Inspect Q browser attempt / Shift+Q Quicksilver inspector)
- [x] server-owned explorer tree + command namespaces
- [x] when AST compiler and squint client core scaffold
- [x] file commands (`file:*`) with explorer as consumer
- [x] page-not-found recovery surface
- [x] schema-driven command forms (`features/form.cljc`)
- [x] command palette namespace prefix (`/`, `:`), shortcut persistence
- [x] editor `Ctrl/Cmd+S` scoped save
- [x] object index MVP (`qs-objects`: entries, pages, taxa/frames, @/# mentions, backlinks)
- [x] time inbox (`Mod-Shift-T`, client/time provenance, `refers-to`)
- [x] command registry (`qs.commands/register!`, `/api/commands`)
- [x] code features (`features/*.cljc`, self-contained manifest)
- [x] cooperative cancellation (`qs.cancellation`, `/api/commands/cancel`)
- [x] PWA (manifest/service worker, standalone)
- [x] mobile layout (`qs-workbench` mobile feature: drawer, bhs off, swipe)
- [x] command palette (`Ctrl-/`, registry 명령 목록; `qs-workbench` palette feature)
- [x] page picker (`Mod-K`)
- [x] search (explorer 필터)
- [ ] full-text search
- [ ] transclusion
- [ ] live query
- [ ] tags
- [ ] object graph

## Customization

- [ ] space `.clj` + style + layout
- [ ] widget
- [ ] workbench
- [ ] library

## Sync & collaboration

- [ ] 공유, 동기화, 협업 (tier 1 로그 병합부터)

## Commands (초안)

`bake`, `client`, `comment`, `config`, `credentials`, `debug`, `desktop`, `document`, `editor`, `file`, `git`, `graph`, `journal`, `library`, `navigate`, `outline`, `page`, `revision`, `share`, `space`, `system`, `task`, `text`, `theme`, `widget`, `workbench`.

- command palette: `Ctrl + /`
- page picker: `Ctrl + K`
- navigate: tree
- 우측 패널은 `Navigate:` 커맨드로 연다

## Triggers

- `/` — 컨텍스트별 슬래시 커맨드
- `@` — 지목·참조(사용자, 페이지, 날짜, 파일, 폴더, 심볼)
- `:` — emoji / ex command
- `[[` — wiki link
- `#` — 태그, 채널, 이슈, 헤딩
- `{{`, `((`, `//`, `::` — 템플릿, 날짜/주석, 속성
- `>`, `-`, `*`, `+`, `---`, `#` — 블록/리스트
- `` ``` ``, `~~`, `==` — 코드, 취소선, 형광펜

상세 규칙은 [UX](../approved/ux.md).

## Meta

- [ ] URI scheme
- [x] REST API & route (`/api/spaces`, pages, page GET/PUT, overview)`
