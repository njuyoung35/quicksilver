---
author: deepseek
---
# Development

## 환경

- Node 24 (이 컨테이너 기준). **JVM 없음** — Clojure는 nbb(SCI)로 Node 위에서 실행한다.
- 패키지: `nbb` (ClojureScript 런타임), `markdown-it` (JS 엣지 렌더러).
- 설치는 컨테이너가 휘발될 수 있으므로 항상 [설치 기록](_agent/installs.md)에 남긴다.

## Substrate v1 작업 트리

`refactor/substrate-v1`에서는 실행 경계가 다음처럼 나뉜다. 기존 `main`의 경로와 명령은 유지되며, 이 절은 새 구조를 개발할 때의 위치를 설명한다.

| 역할 | 위치 |
| --- | --- |
| 순수 계약·정의 검증 | `core/src/qs/core/` |
| App 실행·명령 수명·조합 | `runtime/src/qs/`, `bundles/server.edn` |
| Node HTTP/auth/fs/legacy manifest | `hosts/node/src/qs/` |
| 조합 진입점·headless/server | `apps/server/` |
| spaces/PIM·Task | `plugins/pim/src/qs/` (PIM source group), `plugins/base/` |
| 제품 UI/실험 | `apps/workbench/`, `apps/lab/`, `plugins/ui/` |
| 공개 CLI/MCP | `packages/qs/` (KEEP) |

`npm run test:contracts`는 synthetic fixture만 사용하며, `QS_UI_MODE=headless node dev.mjs`는 브라우저 자산 없이 `/api/health`와 v1 API를 연다. `npm run test:browser:built`의 UI 테스트는 실제 synthetic 서버를 사용한다.

## 시작

```sh
./scripts/bootstrap.sh      # just를 .tools/에 설치
export PATH="$PWD/.tools:$PATH"
just setup                  # npm install (workspace 로컬 캐시)
just dev                    # http://127.0.0.1:18081/
```

## 명령

| 명령 | 설명 |
| --- | --- |
| `just setup` | 의존성 설치 |
| `just client` | 레거시 워크벤치 클라이언트 빌드 (`client/dist`) |
| `just ui` | 현재 UI 호스팅 모드와 빌드 준비 상태 |
| `just use <legacy\|declarative>` | UI 호스팅 프로파일 전환 (`.qs-ui-mode`) |
| `just ui-build` | 선택한 UI 호스팅 대상만 빌드 |
| `just ui-test` | 선언형 런타임 자체 테스트 |
| `just smoke` | 레거시 클라이언트 헤드리스 스모크 테스트 (happy-dom) |
| `just dev [port]` | 개발 서버 (기본 18081, 선택한 UI를 먼저 빌드) |
| `just seed` | 샘플 space(`notes`) 내용 복사 |
| `just check` | 엔트리 JS 구문 검사 |
| `just discovery [port]` | `/api/discovery` 조회 |
| `just spaces [port]` | 등록된 space 목록 |
| `just pages [space]` | space의 페이지 목록 (기본 docs) |

## 포트와 루트

- 개발/호스팅: `0.0.0.0:18081`. DSH 행도 같은 값을 쓴다.
- `QS_ROOT` 기본값은 `/var/lib/qs`. 개발은 `dev/qs-root`(gitignore)를 쓴다.
- `QS_PORT`, `QS_HOST`, `QS_ROOT`, `QS_PLUGINS`, `QS_REGISTRY`, `QS_SPACES`로 덮어쓸 수 있다.
- `QS_UI_MODE=legacy|declarative`는 `.qs-ui-mode`보다 우선한다. `just use`는 실행 중인 서버를 바꾸지 않으므로 재시작해야 한다.

## Space 매니페스트

- `spaces.edn`이 워크스페이스 space를 선언한다. 현재 `docs`와 `monospace`, 기본 오픈 space는 `monospace`(`:default`).
- 경로는 매니페스트 파일 기준 상대 경로이며, 부팅 시 `spaces.json`에 절대 경로로 등록·갱신된다.
- 브라우저: `/spaces/docs`, `/spaces/monospace`; API: `/api/spaces`, `/api/spaces/:name/pages`.
- `docs/_agent/`는 에이전트가 작성한 작업 문서를 격리하는 곳이다.
- `monospace/`는 ACE 구조(`+`, `atlas`, `calendar`, `effort`, `x`) 실험 space다.

## Plugins, views, view containers

- 용어 구분은 `docs/terminology.md`를 따른다. **plugin** = `plugins/<name>/` DSH 번들. `plugin.edn`이 view container/view/module 목록을 담는다.
- **view container** = `view-containers/<region>.edn`. region/layout/size/rules(`:qs/container`).
- **view** = `views/<name>.edn` 또는 code module이 등록한 view. type/props/config/placements(`:qs/view`).
- **module** = 자기 완결 manifest(`:qs/module 1`, `:id`, `:version`, `:api`)를 가진 기능 단위. 코드 module은 `modules/<name>.mod.cljc`이며 부팅 시 로드되어 `qs.contributions/register!`·`qs.commands/register!`를 호출한다. command palette/page picker/input prefix/mobile이 module이다. `plugins/qs-workbench/src/qs`는 module이 아니라 core source다. 자세한 용어는 `docs/terminology.md`.
- 서버는 `/api/workbench?space=<name>`에서 둘을 로드·검증하고 layered config를 적용해 **EDN**을 반환한다.
- config 파일: `<root>/server.edn`, `<space>/space.edn`, `<root>/users.edn` (기기/실행 레이어는 클라이언트).
- 진단은 응답의 `:diagnostics`에 담긴다(깨진 module이 서버를 죽이지 않는다).

```sh
curl 'http://127.0.0.1:18081/api/workbench?space=docs'
```

## Commands

- `qs.commands`(CLJC)에 명령을 programmatic하게 등록한다. UI 명령은 `plugins/qs-workbench/src/qs/commands/ui.cljc`, navigation/editor 명령은 `.../commands/builtin.cljs`에 있다. 핸들러는 서버에서 실행되고 effect를 반환한다.
- code module은 `modules/<name>.mod.cljc`에서 자기 manifest와 `qs.contributions/register!`(view/container/input-prefixes), `qs.commands/register!`를 함께 등록한다. `plugin.edn :modules`에 나열한다. UI renderer(Lit)는 client source에 남고 module은 view/command/prefix semantics를 소유한다.
- 취소: `POST /api/commands`의 `requestId` → `qs.cancellation` 토큰. handler는 `throw-if-cancelled!`/`on-cancel!`로 협력한다. `POST /api/commands/cancel`로 취소한다. 클라이언트는 새 command·Esc에서 이전 요청을 abort한다.
- `.cljc`=공유(nbb/CLJS에서 JVM 전용 코드 없으면 실행), `.cljs`=JS interop, `.clj`=JVM 전용이라 이 런타임에서 로드되지 않는다. **module 파일은 `.mod.cljc` 규칙**을 쓰고, core source는 일반 `.cljc`/`.cljs`다.
- 클라이언트는 `POST /api/commands`로 실행하고, `store/patch`·overlay·history·dock·theme·notify effect를 적용한다.
- `file:*`는 파일 mutation만 소유한다. explorer는 target/selection/current dir를 채우는 consumer이며, `file:new-file`/`file:new-folder`/`file:rename`/`file:delete`/`file:move`를 호출한다.
- monospace vault는 `/var/lib/qs/spaces/monospace`의 데이터다. `spaces.edn`은 절대 경로를 쓰고, 업로드는 `.qs/imports`에 stage한다.
- explorer tree는 서버의 nested `:tree` payload를 그대로 렌더한다. client에는 tree-building 로직이 없다.
- command palette namespace 목록은 서버 `:command-namespaces` payload를 쓰고, view-type 등록은 각 client component가 self-register한다.
- `when` string은 서버 `qs.when`이 AST로 compile하고 client는 AST만 평가한다. `client/core/when.cljs`는 squint로 generated JS에 compile된다.
- URL의 페이지가 없으면 공간 shell을 fallback load한 뒤 main에 recovery surface를 표시한다. recovery는 space/path/message를 보존하고 Go to space, Choose page, Retry, Create page, Dismiss를 제공한다.
- explorer는 `:menus`/`:keybindings`를 view EDN에 선언하고, 클라이언트가 **focus scope stack**으로 해석한다. 메뉴는 `file:*`를 호출한다.
- `file:*` command는 `:args`와 `:form`을 가진다. palette/explorer는 argument gateway를 통해 context/default를 채우고, 필수 인자가 없으면 `qs-form.mod` form 또는 explorer inline collector를 연다. handler는 완성된 인자만 받는다.
- `N`/`Shift-N`/`r`/`Delete`/`M`은 explorer 컨텍스트에서만 동작한다. 메뉴가 열려 있으면 메뉴 scope가 anchor target으로 view bindings를 위임하고, filter input에 포커스가 있으면 단일 키 binding은 꺼진다.
- `editor/save`는 `:key "Mod-S"`, `:scope "editor"`다. root keydown capture가 브라우저 저장을 막고 현재 editor text를 command context로 보낸다. editor 밖에서는 실행되지 않는다.
- command palette는 `/`로 시작하면 command namespace를 찾고, `Enter`/`Tab`으로 `editor: ` 같은 namespace prefix를 삽입한다. `:`와 `/` 모두 namespace 구분자로 검색한다. prefix 정의는 `modules/qs-input-prefixes.mod.cljc`의 `:input-prefixes`에 있고, 공통 해석은 `client/src/input-prefix.js`가 맡는다.
- command ID는 **네임스페이스 문법**을 강제한다(`register!`가 `/` 또는 `:` 없는 id를 거부). 예: `editor/save`, `navigation/open-page`, `navigation/switch-space`, `palette/open`, `view:toggle-panel`.
- view container `:slots`가 아이템 배치와 toolbar 상대 위치를 소유한다. 예: titlebar `:toolbar {:position :end}`, ilhs `{:position :top}`, lhs `{:position :bottom}`.
- toolbar 버튼과 explorer item은 `client/src/icons.js`의 **Lucide** 렌더러를 쓴다. command의 `:icon`은 Lucide 이름(또는 kebab alias)이며, `:ui/icon-button`/context menu/explorer가 같은 아이콘 체계를 사용한다.
- view container는 `flex:1`로 `aside`/`qs-main`을 가득 채운다. `qs-container`, `qs-slot-stack`, `qs-slot-items`가 width/height 100%를 유지한다.
- 모든 우클릭 context menu에는 두 inspect 항목이 자동으로 붙는다: `Inspect (Q)`는 browser DevTools를 시도하고, `Inspect Quicksilver (Shift+Q)`는 app 내부 inspector를 연다. browser는 보안상 실패할 수 있으며 실패 시 안내 배너를 띄운다. Quicksilver inspector는 selector/rect/target/outerHTML을 보여준다. 데스크톱 전용 토글은 모바일 CSS에서 숨긴다.
- main container는 slot-wrapper를 유지하되 `align-items:stretch`와 `qs-texteditor` flex:1로 편집기가 남는 공간을 모두 차지한다.
- 편집기/워크벤치의 저장·열기·space 전환·팔레트/피커·테마·Dock은 모두 command 호출이다.
- `:context` 메타데이터로 필요한 client context만 보낸다(팔레트/토글에는 text를 싣지 않는다). `:scope`로 shortcut 범위를 판정한다(예: `editor/save`는 editor에서만).
- bootstrap/popstate는 `push:false`로 history를 replace하고, 사용자 이동은 push한다. save는 `save/applied`로 현재 space/path/text와 일치할 때만 반영한다.
- 명령 목록/단축키는 `/api/workbench`의 `:commands`에서 오고, 팔레트가 이를 표시한다.

```sh
curl -X POST -H 'content-type: application/json' \
  -d '{"id":"editor/save","args":{"space":"notes","path":"x.md","text":"# hi"},"requestId":"r1"}' \
  http://127.0.0.1:18081/api/commands
curl -X POST -H 'content-type: application/json' \
  -d '{"requestId":"r1"}' \
  http://127.0.0.1:18081/api/commands/cancel
```

## Mobile layout

- `plugins/qs-mobile/`가 `modules/qs-mobile.mod.cljc`에서 `:devices {:mobile {...}}`를 등록한다.
- `hide-containers`, `breakpoint`, `drawer.containers/width/edge-width`를 EDN으로 조정한다.
- 클라이언트는 viewport가 breakpoint 이하이거나 mobile UA이면 `qs-mobile` 셸로 전환한다.
  - lhs/ilhs는 왼쪽 drawer(중앙 로우 전체 폭), rhs는 오른쪽 Inspector drawer. bhs는 숨김.
  - 왼쪽 가장자리 → 오른쪽 스와이프로 왼쪽 drawer, 오른쪽 가장자리 → 왼쪽 스와이프로 오른쪽 drawer. 반대 방향/☰/backdrop/×로 닫는다.
  - window capture pointer 이벤트 + 화면 끝 edge hit 영역으로 CodeMirror 위에서 시작한 스와이프도 잡는다.
  - safe-area inset과 `touch-action: pan-y` 적용.
- `@qs/mobile`이 없으면 클라이언트 기본 모바일 설정으로 폴백한다.

## PWA

- `client/public/manifest.webmanifest` + `sw.js` + `icons/`가 빌드 시 `client/dist`로 복사된다.
- 서버는 `/manifest.webmanifest`(`application/manifest+json`)와 `/sw.js`(root scope)를 서빙한다.
- service worker는 network-first 셸 캐시, `/api/*`는 network-only. 오프라인에서는 캐시된 셸만 뜬다.
- 등록은 `client/src/main.js`에서 한다. `store.environment`에 display mode/모바일 여부를 기록해 두어 향후 introspection/shortcut 충돌 안내에 쓸 수 있다.
- PWA 설치와 service worker는 secure context(HTTPS 또는 localhost)에서만 동작한다. LAN HTTP 배포는 HTTPS 리버스 프록시가 필요하다.

## Workbench 클라이언트 (Lit)

- `client/` — **Lit 3 + Zag vanilla** (light DOM), 스타일은 daisyUI 5 + Tailwind 4. React/Radix/Preact 없음.
- `just client` 빌드, `just dev`는 서버 전에 자동 빌드. `just smoke`가 happy-dom으로 셸 마운트를 검사한다.
- `/api/workbench` EDN을 `edn-data`로 파싱하고 `:containers`(해석됨) + `:commands`(registry)를 렌더한다.
- Explorer는 `/api/spaces/:name/tree`로 페이지와 디렉터리를 함께 받는다. 빈 폴더 표시는 `explorer` module의 `:show-empty-folders`(기본 true)로 제어한다.
- region 수치는 `plugins/qs-workbench/view-containers/*.edn`의 `:size`가 소유한다(ux.md 레이아웃 표).
- ilhs/bhs는 드래그·키보드로 리사이즈되고, device/local 레이어로 `localStorage`(`qs-layout`)에 저장된다. 더블클릭 초기화.
- palette(`Ctrl-/`)/picker(`Mod-K`)는 overlay 컨테이너의 view다. ↑↓/Enter/Esc, 배경 클릭 닫기.
- 명령은 `qs-command` CustomEvent로 발행된다 (`editor/save`, `navigation/open-page`, `navigation/switch-space`, `view:toggle-left-sidebar`, `view:toggle-panel`, `view:toggle-theme`).

## UI 스택 (확정)

- EDN/Clojure fence highlighting은 highlight.js Clojure grammar를 쓰고, CodeMirror에서 bracket-level rainbow 색상과 heading/fence fold를 제공한다. **DOM + Lit 3 + Zag vanilla**. 스타일은 daisyUI 5 + Tailwind CSS 4, 에디터는 CodeMirror 6.
- 구체값은 daisyUI/Tailwind 변수에서 온다(`--color-*`, `--radius-*`, `--spacing`). qs는 의미 토큰 이름만 선언한다.
- 클라이언트 선언은 **서버 EDN → custom element 레지스트리**. React/Radix/Preact는 제거했다.
- region 수치는 `layout` module이 소유한다([ux.md](ux.md) 레이아웃 표).

## CLI

```sh
just qs dev list                 # 또는 node bin/qs.mjs dev list
just qd new my-plugin            # qd = qs dev
just qd check plugins/hello
```

- `qd new <name>`은 `templates/plugin-host`에서 패키지를 생성한다.
- `qd check [dir]`는 package.json·패치·plugin.edn과 `:views`/`:view-containers`/`:modules` 정의를 검증한다(종료 코드 1 on error).
- `qd module check <file.edn>`은 단일 view/container/module 파일을 검증하고, `.clj*` code module은 존재/등록 파일로 확인한다.
- `just qs …`, `just qd …`로 실행한다. 직접 실행은 `node bin/qs.mjs`.

## Git

- 저장소는 git으로 관리한다. 에이전트 커밋 아이덴티티는 `deepseek <deepseek@quicksilver.local>`(로컬 설정).
- 커밋 전 `just check`를 돌린다.
- `node_modules/`, `.cache/`, `.tools/`, `dev/qs-root/`는 추적하지 않는다.

## 작성 규칙

- 에이전트가 작성한 마크다운에는 frontmatter로 `author: deepseek`를 남긴다.
  ```markdown
  ---
  author: deepseek
  ---
  ```
- 예외: DSH 번들 상세 문서(`bundle-docs/DETAIL*.md`)는 이미지 한 줄 규칙(dsh-doc)을 지켜야 하므로 frontmatter를 넣지 않는다.

## 플러그인/view 추가

1. `plugins/<name>/` (plugin)을 만들고 `package.json` + `cordis.patch.yml` + `plugin.edn`을 둔다.
2. `plugin.edn`의 `:view-containers`에 `view-containers/*.edn`, `:views`에 `views/*.edn`을 나열한다.
3. 새 view는 `:qs/view 1`, `:id`/`:title`/`:type`, `:placements`를 갖는다.
4. `qd plugin check plugins/<name>`과 `qd module check <file.edn>`으로 검증한다.
5. 로더는 `/api/workbench`에서 컨테이너/뷰를 조립한다(`:diagnostics`로 문제 보고).
- `qd new` 템플릿은 views/containers + code module(`modules/module.mod.cljc`) 모델로 갱신되어 `qd check`를 통과한다.

## 확인

- `curl http://127.0.0.1:18081/api/spaces`
- `curl http://127.0.0.1:18081/api/spaces/docs/pages`
- `curl 'http://127.0.0.1:18081/api/spaces/docs/page?path=adr.md'`
- `curl 'http://127.0.0.1:18081/api/spaces/docs/overview'`
- `curl 'http://127.0.0.1:18081/api/workbench?space=docs'`
- `curl -X PUT --data-binary @page.md 'http://127.0.0.1:18081/api/spaces/notes/page?path=new.md'`
