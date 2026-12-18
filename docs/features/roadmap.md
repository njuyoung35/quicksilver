---
author: deepseek
human_read_pct: null
---
# Features

초기 기능 원장을 정리한 계획이다. 현행 구현 판정은 [Platform API](../architecture/platform-api.md)와 [검증 인벤토리](../architecture/current-inventory.md)를 우선한다.

**검토 순서:** 실제 기능 하나와 그에 필요한 API를 함께 검증한다. [Outline → Backlinks → Checkbox/Table 제안](../runtime/execution-paths.md)은 이 순서를 위한 첫 엮음이지, 기존 Workbench나 PIM을 대체하는 일정이 아니다.

## Substrate 트랙 (v0.4)

기능 원장과 별개로 정보 기반의 작은 수직 슬라이스를 먼저 검증한다. 순서와 판정 기준은 [Information Substrate v0.4](../architecture/information-substrate.md#실행-순서와-남은-결정)과 [저장소 토폴로지의 구현 순서](../architecture/store-topology.md#구현-순서--s1s12를-동시에-만들지-않는다)에 있다.

- [x] **P1 파일 관측·MRR** — opt-in v1 읽기, Workbench Inspector, CLI/MCP, 오프라인 verify/diff/restore. [경계](../architecture/blob-and-representation.md) · [슬라이스](../architecture/file-observation.md)
- [x] **Git revision M0/M1** — bare shadow repo, Markdown snapshot, log/show/changes, exact bytes, receipt. [구현](../architecture/revision-git.md)
- [x] **Git revision M2** — v1 API, CLI/MCP, init/manual snapshot, receipt. [구현](../architecture/revision-git.md)
- [x] **Git revision M3** — WORKING diff, path별 history, RHS history 섹션. [구현](../architecture/revision-git.md)
- [x] **Git revision M4** — managed polling/fs.watch, quiet/max debounce, author attribution. [구현](../architecture/revision-git.md)
- [x] **Git revision M5** — monospace 사본에서 managed/manual·author·비용 측정. [측정](../architecture/revision-git.md#m5-측정--monospace-사본)
- [ ] **변경→배치 op** — 감지·디바운스·expected-write/author, idempotent op. [외부 변경](../host/file-reconcile.md)
- [ ] **EAV projection** — `rel`/`kind` 최소 진입점, `qs-objects` EAV 기능의 코어 패키지 통합 검토. [EAV와 ref](../core/eav-and-refs.md) · [packages](../architecture/packages.md#direction-2026-12-13)
- [ ] **EAV introspection** — EAV history와 API reference를 LHS 탐색 영역에서 조회하고 RHS를 최소화. [디자인 원칙](../foundations/theory/architecture-principles.md#탐색-표면--lhs는-전역-rhs는-현재-맥락)
- [ ] **저장 충돌 방지 / rebind** — 사용자가 본 base와 저장 직전 파일 비교, 명시적 rebind. 안정 artifact ref는 실제 provider와 함께.
- [ ] **동기화 / lifecycle** — 로컬 기반 안정 후 Tier 0/2, 그 뒤 링크 유효기간·외부 효과. API reference 화면은 EAV introspection 뒤.

**주의:** lifecycle/API에 대한 주의력은 의도적으로 낮췄다. EAV 모델과 introspection이 먼저다. 위 항목은 기능 원장의 체크박스와 같은 의미가 아니며, monospace fixture에서 검증하기 전에는 완료가 아니다.

## v1 PIM API

- [x] EDN transport, Bearer auth/scopes, space/vocabulary/model/pages reads
- [x] PIM records, previews, transactions, blobs, query/changes
- [x] CLI/MCP/skills foundations and package docs
- [ ] vocabulary mutation/reindex and full date/revision history

## PIM / records

- [x] PIM vocabulary in monospace (`Library/PIM.md`, `Library/Objects.md`)
- [x] space data root outside the repository (`/var/lib/qs/spaces/monospace`)
- [x] import staging/backup layout
- [ ] provider-specific import orchestration/manifest (v1 blob and preview/commit exist)
- [x] PIM record store + basic validation
- [ ] PIM views and import verification

## Workbench

- [x] overview — pages, tasks(open/done), links, top tags (Dock 구현)
- [ ] config — appearance, editor, layout, widgets, smart quotes, sync, capture, indexing, journal, query, GitHub, key bindings
- [x] console (client log); data/code/libraries/maintenance 미구현

## Editing & writing

- [x] Text editor (textarea, 저장)
- [ ] CodeMirror adapter / Lezer / rich formatting (not in the current product)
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
- [ ] product developer inspector ([proposal](../ui/inspection.md); existing commands are placeholders)
- [x] server-owned explorer tree + command namespaces
- [x] when AST compiler (no active Squint product adapter)
- [x] file commands (`file:*`) with explorer as consumer
- [x] page-not-found recovery surface
- [x] schema-driven command forms (`features/form.cljc`)
- [x] command palette namespace prefix (`/`, `:`), shortcut persistence
- [x] editor `Ctrl/Cmd+S` scoped save
- [x] object index MVP (`qs-objects`: entries, pages, taxa/frames, @/# mentions, backlinks)
- [x] time inbox (`Mod-Shift-T`, client/time provenance, `refers-to`)
- [x] boot-time command catalog (`qs.command.catalog/index`, `/api/commands`)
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
