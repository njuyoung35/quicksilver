---
author: deepseek
---
# Architecture snapshot (2026-12-06)

> `docs/_agent/` 격리 문서. 공식 문서는 `docs/arch.md`, `docs/adr.md`를 따른다.

## 이 시점의 구현

- qs는 DSH Host 번들(`@local/quicksilver`)이며, 서버는 `0.0.0.0:18081`을 기본으로 바인딩한다.
- 서버 코어는 ClojureScript(`server/qs/*.cljs`)이고 nbb(SCI)로 Node 위에서 실행된다. JVM은 쓰지 않는다.
- 엔트리는 얇은 JS: `index.js`(DSH 행), `boot.mjs`(SCI 부팅·글로벌 주입), `dev.mjs`(DSH 없는 개발 실행).
- JS 엣지의 첫 사례: `render.mjs`가 markdown-it을 감싸고, Clojure는 `globalThis.__QS_RENDER__`로 HTML만 받는다.
- space 레지스트리는 `<root>/spaces.json`. 기본 `notes` space와, 저장소의 `docs/`를 절대 경로로 등록한 `docs` space가 자동 생성된다.
- API: `/api/health`, `/api/spaces`, `/api/spaces/:name/pages`, `/api/spaces/:name/page?path=`, `/api/discovery`, `/`(space 목록), `/spaces/:name`, `/spaces/:name/<page>`(마크다운 렌더).
- 플러그인 발견: `plugins/` 스캔 + `registry/index.json`.

## 결정 요약

- 기능 플러그인은 각자 패키지(독립 DSH 번들): `package.json` + `cordis.patch.yml` + `plugin.edn` + light JS + `.cljs`.
- 확장 모델은 VS Code API의 세 기둥(activation events / contribution points / API namespaces)을 EDN으로 옮긴다.
- 저장 모델은 envelope + tier 0~3 + append-only 로그 + fold.
- 생명주기 소유권은 LoD별 위임(방임 / 외부 위임 / 시스템 소유).

## 이번 턴의 변경 (2026-12-06, 2차)

- `docs/`를 space로 호스팅(18081), 문서 구조를 `docs/*.md` + `docs/_agent/`로 재편.
- 번들 상세 문서를 `bundle-docs/`로 이동(DETAIL.md는 이미지 1줄 규칙 유지).
- 마크다운 렌더러 도입(markdown-it 15.0.3, JS 엣지).
- space/page API와 HTML 뷰 추가.
- `spaces.edn` 매니페스트 도입: `docs`, `monospace` 등록. 문서/코드에서 docsDir 하드코딩 제거.
- `monospace/`(ACE 구조: `+`, `atlas`, `calendar`, `effort`, `x`) space 등록.
- git 초기화 및 최초 커밋.
- 용어집 확장(TERM-001~041), UI 계층·플러그인 티어/에디터/경로 해석 초안 작성.

## 이번 턴의 변경 (2026-12-06, 3차)

- UI 결정: DOM, daisyUI 5 + Tailwind 4 + Radix, 서버 EDN → JS 레지스트리.
- 에디터 기능 플러그인 T1 확정, 계약(`@qs/editor`)·엔진(`@qs/codemirror`)·기능(`@qs/texteditor`) 분리 제안.
- CLI 1차 구현: `qs`/`qd`, `dev new|check|list`, `templates/plugin-host`.
- 플러그인 의존성 4종과 `:requires` 초안, resolver 스키마 초안, 네이밍 3층 초안.
- JSON은 얕은 관행 영역(i18n)에 한해 허용.

## 이번 턴의 변경 (2026-12-06, 4차)

- SilverBullet-like workbench 클라이언트 구현: React 19 + CM6 + Radix, daisyUI/Tailwind.
- 레이아웃: 상단 바, 페이지 트리, 에디터(+프리뷰), 하단 Dock(Overview/Data/Console), 상태바.
- Dock 탭은 `client/src/registry.js`로 기여(플러그인 경계). 셸은 직접 import하지 않는다.
- 서버: 정적 자산 서빙(`/assets/*`, `/`·`/s/*` 셸), `PUT /api/spaces/:name/page`, `GET .../overview`.
- 클라이언트 스택 의존성 설치·기록, `just client`/`just dev` 파이프라인.

## 이번 턴의 변경 (2026-12-06, 5차)

- module/plugin 모델 구현: `plugin.edn` + `modules/*.edn` 로더·검증(`qs.modules`).
- config resolver + provenance(`qs.workbench`): module → plugin → server.edn → space.edn → users.edn.
- `/api/workbench?space=`가 workbench EDN 반환. `:diagnostics` 포함.
- 첫 plugin `plugins/qs-workbench`와 module 5개(titlebar, bhs-overview, bhs-console, statusbar, texteditor) 추가.
- `plugins/hello`를 plugin/module 모델로 이전.
- 전송 포맷 EDN 확정.

## 이번 턴의 변경 (2026-12-06, 6차)

- Lit 3 + Zag vanilla 렌더러로 `client/` 교체 (light DOM), React/Radix/Preact 제거.
- `/api/workbench` EDN을 `edn-data`로 파싱해 `<qs-workbench>`/`<qs-region>`/`:type` custom element로 조립.
- titlebar(page-name, Zag space menu), ilhs tree, bhs tabs(Overview/Console), statusbar, CM6 texteditor 구현.
- `layout.edn` module 추가: region 수치를 EDN으로 소유, `/api/workbench :layout`으로 전달.
- happy-dom 스모크 테스트와 라이브 통합 확인(페이지 열기, 메뉴, 테마, 레이아웃 변수).

## 이번 턴의 변경 (2026-12-06, 7차)

- Explorer 구현: `/api/spaces/:name/tree`가 페이지 + 빈 폴더를 포함한 디렉터리를 반환.
- `explorer` module 추가, `show-empty-folders` config(기본 true)로 빈 폴더 표시/숨김.
- `ilhs` region에 explorer 탑재, 폴더 접기/펼치기, 필터, empty 배지, active 스크롤.
- 모듈 id/타입 정리: `explorer` / `:explorer/tree`.

## 이번 턴의 변경 (2026-12-06, 8차)

- region 리사이즈: ilhs(가로)/bhs(세로) 드래그 핸들, 키보드(←→↑↓, Shift 32px), 더블클릭 초기화.
- layout module의 min/max로 클램프; 조정값은 device/local 레이어 `localStorage`에 저장.
- resizer 접근성: role=separator, aria-orientation/valuemin/valuemax/valuenow, tabindex.

## 이번 턴의 변경 (2026-12-06, 9차)

- qs-workbench EDN을 `views/`와 `view-containers/`로 분리. view는 placement로 컨테이너 슬롯에 놓인다.
- 컨테이너가 region/layout/size/rules를 소유; layout module 제거.
- `/api/workbench`가 `:views` + 해석된 `:containers`를 반환. 클라이언트는 레이아웃 모드만 렌더.
- palette/picker를 overlay 컨테이너의 view로 추가 (`Ctrl-/`, `Mod-K`).
- config 키를 view id 기준으로 정리 (`space-switcher/show`, `explorer/show-empty-folders`).
- qd check가 views/containers를 검증.

## 이번 턴의 변경 (2026-12-06, 10차)

- `qs.commands`(CLJC) command registry: `register!`/`execute!`/`metadata`, 코어 UI 명령은 `commands/ui.cljc`에 programmatic 등록.
- `POST /api/commands`가 handler를 실행하고 effect를 반환; 클라이언트는 effect만 적용.
- 클라이언트의 저장/열기/space 전환/팔레트/피커/테마/Dock이 command 호출로 통일.
- `/api/workbench :commands`로 명령 목록/단축키를 공급; command palette가 registry 목록을 사용.
- JSON 경계에서 keyword namespace를 보존하는 `json-friendly` 추가(`:view/texteditor` → "view/texteditor").

## 이번 턴의 변경 (2026-12-06, 11차)

- module을 `.edn`에서 `.clj*`로 확장: `plugin.edn :modules`의 code module을 부팅 시 로드.
- `qs.contributions`로 view/container를, `qs.commands/register!`로 command를 programmatic 등록.
- command palette를 `modules/qs-command-palette.mod.cljc`로 이동: 자기 view/placement와 `palette/open`(Ctrl-/)를 직접 등록.
- `qs.cancellation` 프로토콜(`CancellationToken`/`CancellationTokenSource`), `/api/commands/cancel`, 클라이언트 abort.
- command 실행에 requestId 토큰을 전달하고, 페이지/space handler가 협력적으로 취소 확인.

## 이번 턴의 변경 (2026-12-06, 12차)

- history: `context.push` 플래그로 bootstrap/popstate는 replace, 사용자 이동은 push; 빈 space canonical URL.
- dirty guard(confirm + beforeunload)와 save race 방지(`save/applied` identity/text 비교), 프론트매터 보존.
- command context 축소(`:context`), shortcut scope(editor/global), palette `Ctrl-/`, 팔레트 명령 overlay close.
- 에디터 페이지 전환 시 state 재생성(undo로 이전 페이지 복원 방지), wrapping/line-numbers config 소비.
- PWA: manifest, service worker(network-first shell), 192/512 icons, `/manifest.webmanifest`·`/sw.js` 라우트, environment 감지.
- smoke: client history/dirty/save race/context, server command/history/PWA, `qd check templates` 수리.

## 이번 턴의 변경 (2026-12-06, 13차)

- `@qs/mobile` plugin 추가: `:devices {:mobile ...}`로 breakpoint/hide/drawer를 EDN 정의.
- 클라이언트 모바일 셸: lhs/ilhs를 중앙 로우 전체 폭 왼쪽 drawer, rhs를 오른쪽 Inspector drawer로, bhs 숨김, topbar/statusbar 유지.
- 모바일 제스처: 왼쪽 가장자리 → 오른쪽(왼쪽 drawer), 오른쪽 가장자리 → 왼쪽(rhs Inspector drawer), 반대 방향으로 닫기. window capture + edge hit 영역으로 CodeMirror 위에서도 포착.
- safe-area inset, 40px 터치 타깃, `touch-action: pan-y` 적용. desktop layout은 유지.

## 이번 턴의 변경 (2026-12-06, 14차)

- core를 `plugins/qs-workbench/src/qs/`로 이동: commands, contributions, spaces, pages, workbench(+cancellation, builtin/ui).
- `server/qs/`는 HTTP/config/fs/modules/static/discovery/main edge만 유지. boot가 qs-workbench/src를 먼저 classpath에 추가.
- command ID를 도메인 네임스페이스로 정리: `editor/save`, `navigation/open-page`, `navigation/switch-space`; `register!`가 `/` 없는 id를 거부.
- command palette에 category 라벨 표시.

## 이번 턴의 변경 (2026-12-06, 15차)

- view container `:slots` 도입: items layout/gap/align + toolbar position(start/end/top/bottom).
- 공통 `qs-container` 렌더러가 slot을 해석; titlebar/statusbar/bhs/sidebar가 각자 위치를 정의.
- 데스크톱 titlebar toolbar에 left/right sidebar, panel, save, theme 아이콘 추가.
- `view:toggle-*` command와 `view/toggle` effect: 데스크톱 상태(leftSidebarOpen/rightSidebarOpen/panelOpen), 모바일 drawer 토글.
- command ID namespace는 `/`와 `:` 모두 허용.
- sidebar/panel 닫기·열기 상태 및 smoke 테스트 추가.

## 이번 턴의 변경 (2026-12-06, 16차)

- explorer v2: inline create/rename, `.trash` 삭제, drag/move 모드, keyboard tree, EDN context menus.
- stored state는 `explorerSelection` + `contextMenu`; focus/input/visible/hover는 DOM/이벤트에서 derive.
- shortcut은 focus scope stack(menu → view → container → app)으로 해석; 메뉴는 owner view bindings를 anchor target으로 위임.
- `when` 문자열 subset parser, context menu shortcut badges, `N`/`Shift+N`/`r`/`Delete`/`M` context bindings.
- server file ops: create/rename/trash/move, current page path/URL 보정.

## 이번 턴의 변경 (2026-12-06, 17차)

- 아이콘을 Lucide로 통일: `client/src/icons.js`, command `:icon`, explorer/toolbar/menu.
- `qs-container`를 flex:1/100%로 보정해 ilhs/main의 빈 우측 공간 제거.
- 모든 context menu에 `Inspect (Q)` → browser DevTools 시도, `Inspect Quicksilver (Shift+Q)` → app inspector 자동 추가.
- developer overlay: selector/rect/target/outerHTML 표시.
- main slot wrapper는 stretch, `qs-texteditor` flex:1로 편집기가 남는 공간을 모두 차지.
- smoke: Lucide icon count, inspect Q/devtools.

## 이번 턴의 변경 (2026-12-06, 18차)

- code module 파일을 `*.mod.cljc`로 rename하고 self-contained manifest(`:version`, `:api`)를 요구.
- page picker를 `views/`에서 `modules/qs-page-picker.mod.cljc`로 이동; command palette/input prefix도 modules.
- `qs-workbench/src/qs` = core source, `modules/` = feature modules 용어 정리.
- command palette `/` namespace mode, `:`/`/` separator, `editor: ` 삽입.
- `modules/qs-input-prefixes.mod.cljc` + `client/src/input-prefix.js` 공통 prefix 처리.
- `Ctrl/Cmd+S` editor-scoped save 문서/스모크 강화.

## 이번 턴의 변경 (2026-12-06, 19차)

- explorer mutation을 `file:*`로 이동; explorer는 context consumer, inline collector.
- command `:args` field descriptor + `:form`; invocation gateway가 missing args를 form/inline으로 수집.
- `qs-form.mod` view + `qs-command-form` client renderer; file command forms.
- palette에서 file command 실행 시 schema form; explorer는 inline.
- `file:delete` confirmation을 form field로 이동.

## 이번 턴의 변경 (2026-12-06, 20차)

- page not found/stale URL recovery surface.
- bootstrap/route fallback: space shell을 먼저 load하고 recovery state 표시.
- Go to space, Choose page, Retry, Create page, Dismiss actions.
- recovery 생성 후 file:new-file로 missing path 복구.

## 이번 턴의 변경 (2026-12-06, 21차)

- server-owned nested explorer tree, command namespaces payload.
- workbench shell/gesture/recovery/devtools 및 explorer tree helper 분해.
- command args server normalization.
- client view-type self-registration; main.js import-only.
- when AST compiler + generated squint evaluator.
- squint client core scaffold (`client/core/when.cljs`).

## 이번 턴의 변경 (2026-12-06, 22차)

- PIM vocabulary/model adopted in data-owned monospace.
- monospace moved to `/var/lib/qs/spaces/monospace`; `spaces.edn` absolute path.
- import staging `.qs/imports`, pre-change backup, upload API blocked on upstream contract.

## 알려진 한계

- 프로필의 `@local/quicksilver` DSH 행은 개발 중 **비활성화**되어 있다. 18081은 `just dev` 백그라운드 프로세스가 호스팅하며, 이 프로세스는 세션/컨테이너 수명에 묶인다. DSH로 되돌리려면 행을 다시 켜고 앱을 재시작해 새 모듈을 로드한다.
- HTTP/FS는 아직 Clojure가 직접 만진다 — Phase 1에서 TS 엣지로 이동 예정.
- 인덱서, 로그, 플러그인 API는 미구현.
