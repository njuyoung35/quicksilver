---
author: deepseek
---
# ADR

초기 결정을 기록한다. 번호는 고정하고, 뒤집힐 때는 새 ADR로 대체한다.

## ADR-0001 — envelope-first 이벤트 모델

**맥락.** 모든 기록은 포맷과 런타임보다 오래 살아야 한다. JSON 도구 생태계에 종속되지 않으면서, 사람과 기계가 같은 로그를 읽어야 한다.

**결정.** 최소 envelope를 둔다.

| 필드 | 의미 |
| --- | --- |
| `id` | UUIDv7 (시간 정렬) |
| `ts` | RFC 3339 |
| `type` | 이벤트 타입 + 스키마 버전, 예: `note.writen.v1` |
| `src` | 출처 클래스 (`human/*`, `collector/*`, `derived/*`) |
| `data` | payload |
| `at` | `occurred_at`, 실제 발생 시각 |
| `refs` | 단방향 포인터 배열 |

**결과.** 로그는 append-only. 수정은 새 이벤트다. 뷰는 로그를 해석한 투영이다.

## ADR-0002 — 포맷보다 오래 사는 네 가지 규약

1. **자기 서술적 포인터 스킴 강제**: `ev:`, `sha256:`, `loc:`, `https:`, `ext:` 접두사 의무화.
2. **단위는 필드명에 고정**: `duration: 30` 대신 `duration_sec: 30`.
3. **필드 의미 재사용 금지**: append-only 스키마 관리 + upcaster. 같은 이름을 다른 의미로 쓰지 않는다.
4. **아카이브 옆 평문 명세**: `SPEC.txt`를 데이터와 함께 보존한다.

## ADR-0003 — 네 개의 tier와 `push` + `incremental fold`

| tier | 이름 | 성격 |
| --- | --- | --- |
| 0 | canonical asset storage `blobs/` | 불변 바이트. MIME만. 생명주기 개념 없음 |
| 1 | shared log `logs/YYYY-MM/<device_id>.edn` | 커밋된 사실(이벤트). append-only |
| 2 | variable workspace / staging | 미확정 편집, 동기화 이전 상태 |
| 3 | disposable projection & local state `.local/` | 언제든 재생성 가능한 뷰 |

**결정.** 첫 연산 추상화는 `push`(tier 1에 이벤트 추가)와 `incremental fold`(tier 3 투영 갱신) 두 개다.

## ADR-0004 — 저장 모델의 세 축 분리

양식·매체·역할·관리 연산을 한 필드에 욱여넣지 않는다.

- **매체·형식 축**: 바이트와 MIME, tier 0.
- **사건·전이 축**: `ev`, tier 1. "무슨 일이 일어났는가"만.
- **역할·생명주기 축**: tier 3 투영이 해석해 씌우는 facet. 저장소의 고정 클래스가 아니다.

## ADR-0005 — 출처 클래스

- `human/*`: 의도적 선언. 저빈도·고밀도·고신뢰.
- `collector/*`: 기계 관측. 고빈도·저밀도·노이즈.
- `derived/*`: 기계 해석. 알고리즘 교체 시 재생성 가능.

## ADR-0006 — 생명주기 소유권의 LoD 위임

| 영역 | 인지 모드 | 소유 주체 | ev 해상도 |
| --- | --- | --- | --- |
| 스트림·캡처·텔레메트리 | free & unorganized | 소유 안 함 (방임) | 발생 사실·롤업만. 망각과 확률적 검색에 위임 |
| 작업 파일·외부 플랫폼 | 작업 실행 생태계 | 외부 도구·OS·Git에 위임 | 내부 편집 추적 금지. 세션 경계·마일스톤만 |
| 시간 블록·핵심 결정 | organized & controlled | 시스템이 완전 소유 | 계획 → 실행 → 종료/폐기 상태 머신 |

모든 생명주기를 제어하려는 시도는 엔트로피와의 무모한 싸움이다.

## ADR-0007 — 서버 우선, `docs/`를 첫 space로

클라이언트보다 서버를 먼저 만든다. SilverBullet처럼 `docs/` 폴더 자체를 space로 호스팅해 초기 실험과 디버깅에 쓴다. 언어 경계는 [Drafting](architecture/contracts.md)을 따른다: 의미·조정은 Clojure/EDN, 외부 세계 접촉은 JS/TS.

## ADR-0008 — VS Code extension API를 참조한 플러그인 모델

세 기둥을 차용한다: **activation events**, **contribution points**, **API namespaces**. 단, 선언은 `package.json`이 아니라 `plugin.edn`에 둔다. JSON 중심 선언을 EDN/Clojure 중심으로 옮기는 것이 이 프로젝트의 의의다. 상세는 [Extension](architecture/extension.md).

## ADR-0009 — DOM + daisyUI/Tailwind + Radix UI (superseded by ADR-0013)

**결정.** 클라이언트는 DOM 기반으로 간다. 시각 값은 daisyUI 5 + Tailwind CSS 4가 소유하고, 행동·ARIA는 Radix UI(헤드리스)가 담당한다. quicksilver 코어는 의미 토큰 이름만 선언하며 색상값·수치를 갖지 않는다.

**근거.** 구체값은 테마 변수(`--color-*`, `--radius-*`, `--spacing`)로 제공되어 교체·다크모드가 컴포넌트 수정 없이 가능하다. Radix는 unstyled/ARIA로 Tailwind와 결합하기 쉽다. Ark UI/Zag는 상태머신이 필요해질 때 어댑터 교체로 도입한다.

## ADR-0010 — 에디터는 클라이언트 JS 플러그인(T1)

**결정.** CodeMirror 6 기반 텍스트 에디터는 클라이언트 JS의 시각 플러그인(T1)으로 둔다. 서버(Clojure)는 페이지 읽기/쓰기를 맡고, 에디터는 렌더링·입력만 담당한다. 계약·엔진·기능 패키지를 분리한다([naming draft](foundations/glossary.md)).

**근거.** CM6은 브라우저 JS 전용이다. qs 코어는 셸·커맨드 버스·레지스트리·토큰만 갖고 "슴슴"하게 유지한다.

## ADR-0011 — EDN 우선, 얕은 관행 영역은 JSON 허용

**결정.** 의미·구조·커맨드·매니페스트는 EDN으로 쓴다. i18n 라벨처럼 의미 깊이가 얕고 기존 관행이 JSON인 영역은 JSON을 허용한다. i18n은 초기 이슈가 아니다.

**근거.** EDN은 Clojure 도구·REPL·스키마와 맞물린다. 반면 번역 문자열은 도구 생태계(번역 플랫폼, JSON 로더)와 맞물리는 편이 낫다. 두 형식을 계층별로 구분해 혼용을 관리한다.

## ADR-0012 — 클라이언트는 셸 + 레지스트리, 선언은 서버 EDN으로 (superseded by ADR-0013)

**결정.** 클라이언트는 React 셸(상단 바·트리·에디터·Dock)과 **기여 레지스트리**로 구성한다. 셸은 시각 모듈을 직접 import하지 않고, 모듈이 레지스트리에 Dock 탭/뷰를 등록한다. 향후 동적 UI는 서버가 EDN 선언을 제공하고 같은 레지스트리가 렌더한다(초기 MVP는 정적 셸 + JSON 데이터 API).

**근거.** SCI를 브라우저에 넣지 않고 Clojure는 데이터·의미·커맨드에 집중시킨다. 레지스트리는 플러그인 경계이자, 셸을 "슴슴"하게 유지하는 장치다.

## ADR-0013 — Lit 3 + Zag, views/containers, command registry, PWA

**결정.** 클라이언트 렌더러는 Lit 3 + Zag vanilla(light DOM)로 확정한다. React/Radix/Preact는 제거한다. workbench는 **view container**(region/layout/size/rules)와 **view**(type/props/placements)로 분리하고, command는 `qs.commands`(CLJC)에 programmatic하게 등록한다. module은 `.edn`뿐 아니라 `.cljc`/`.cljs` code module을 허용한다. PWA(manifest/service worker)를 기본 제공하고, `@qs/mobile` plugin의 `:devices`로 모바일 drawer/hide를 정의한다.

**근거.** EDN/code module이 정적 manifest와 동작을 함께 소유하면 클라이언트는 레이아웃 모드와 effect만 알면 된다. command 단일 출처는 편집기·워크벤치·팔레트의 동작을 일관되게 만든다. PWA standalone은 브라우저 chrome 단축키 충돌을 줄인다.

**취소.** `qs.cancellation`의 `CancellationToken`/`CancellationTokenSource`를 프로토콜로 두고, command handler는 협력적으로 취소를 확인한다.

## ADR-0014 — qs-workbench을 core로 둔다

**결정.** command registry, contributions, spaces, pages, workbench 조립을 `plugins/qs-workbench/src/qs/`로 옮긴다. `packages/qs-host/src/qs/`에는 HTTP/config/fs/modules/static/discovery/main 엣지만 남긴다. boot는 `plugins/qs-workbench/src`를 main보다 먼저 classpath에 추가한다. command ID는 `namespace/action` 문법을 강제한다(예: `editor/save`, `navigation/open-page`).

**근거.** workbench는 spaces/pages/commands/contributions에 의존하므로 별도 core 묶음이 자연스럽다. "특별한 이름"의 서버 내부 디렉터리보다, 하나의 core plugin이 자기 의존성을 함께 소유하는 편이 경계가 명확하다.

## ADR-0015 — view container slots, toolbar positions and `view:` commands

**결정.** view container는 `:slots {:items ..., :toolbar ...}`로 아이템 배치와 toolbar 상대 위치를 정의한다. toolbar는 컨테이너별 `:position :start/:end/:top/:bottom`을 갖는다. sidebar/panel 토글은 `view:toggle-left-sidebar`, `view:toggle-right-sidebar`, `view:toggle-panel`, `view:toggle-theme` command로 구동하고 `view/toggle` effect를 낸다. 데스크톱 toolbar는 아이콘 버튼으로 노출하고 모바일에서는 숨긴다.

**근거.** VS Code처럼 컨테이너가 자기 chrome의 배치를 소유하고, 공통 item/toolbar 렌더러가 이를 해석한다. command namespace는 `view:`로 고정해 UI 동작이 어디에 속하는지 드러낸다.

## ADR-0016 — focus scope stack and view-declared context shortcuts

**결정.** focus/selection/hover/menu/input 개념은 유지하되, store에는 `explorerSelection`과 `contextMenu`만 둔다. focus는 `document.activeElement`와 `data-qs-scope` 조상으로, input/visible은 이벤트 시점에 파생한다. shortcut은 메뉴 → view → container → app 순서의 **focus scope stack**으로 해석하며, context menu는 owner view의 bindings를 anchor target으로 위임한다. view의 `:keybindings`가 command의 global shortcut을 context 안에서 가로챈다.

**근거.** 전역 focus/input/hover 상태 동기화 버그를 피하고, 메뉴가 닫히면 자연스럽게 하위 scope로 우선순위가 돌아간다. 사용자는 VS Code식 `view.explorer.visible`/`focusedView`/when 문자열과 같은 멘탈 모델을 유지한다.

## ADR-0017 — `*.mod.cljc` modules vs `src/qs` core

**결정.** `plugins/qs-workbench/src/qs`는 core source다. command palette, page picker, input prefix, mobile처럼 선택적으로 켜지는 기능은 `plugins/*/modules/*.mod.cljc` module로 두고, 각 module이 `:qs/module 1`, `:id`, `:version`, `:api`를 포함한 자기 완결 manifest를 소유한다. view/command/prefix는 module이 등록하되, 브라우저 Lit renderer는 client source에 남긴다. EDN은 선언 데이터, module은 기능 단위, plugin/package는 배포 단위로 구분한다.

**근거.** core에는 실행에 항상 필요한 기능만 남기고, module은 자기 contribution과 manifest를 함께 가지므로 활성화/비활성화와 확장이 명확해진다. 용어 구분은 `docs/terminology.md`에 둔다.

## ADR-0018 — file commands and schema-driven argument forms

**결정.** 파일 mutation은 `file:new-file`, `file:new-folder`, `file:rename`, `file:delete`, `file:move`가 소유하고 explorer는 target context를 공급하는 consumer로 둔다. command는 `:args` field descriptor와 `:form`을 선언하며, invocation gateway가 context/default를 해석하고 부족한 필수 인자를 `qs-form.mod`의 schema form 또는 explorer inline collector로 수집한 뒤 실행한다. server handler는 완성된 인자만 검증·실행한다.

**근거.** 파일 동작은 explorer 없이도 command palette/다른 surface에서 실행할 수 있어야 하며, UI별로 form/inline을 다르게 제공하되 command contract는 하나로 유지해야 한다.

## ADR-0019 — page recovery surface

**결정.** URL이 없는 페이지를 가리키면 space shell을 fallback load한 뒤 main editor 대신 recovery surface를 표시한다. recovery는 `space`, `path`, `message`를 보존하고 Go to space / Choose page / Retry / Create page / Dismiss command actions를 제공한다. `file:new-file`로 missing path를 직접 생성할 수 있다.

**근거.** explorer와 topbar를 유지한 채 복구 선택지를 제공해야 하며, 단순 error banner만으로는 stale URL에서 빠져나오기 어렵다.

## ADR-0020 — server-owned tree/namespaces and when AST

**결정.** explorer tree는 `qs.spaces/tree`의 nested `:tree`를 서버가 소유하고 client는 렌더만 한다. command namespace 목록은 workbench payload에 포함한다. when string은 `qs.when`이 AST로 compile하고 browser는 AST를 평가한다. client view-type은 component self-registration으로 등록한다. client 핵심 helper는 squint로 JS에 compile할 수 있도록 `client/core` 경계를 둔다.

**근거.** 정책/스키마를 서버·module에 두고 browser는 얇은 adapter로 유지한다. keydown 조건은 client 평가가 필요하므로 AST만 전달한다.

## ADR-0021 — monospace data root and PIM vocabulary

**결정.** monospace vault는 repository 밖 `/var/lib/qs/spaces/monospace`에 두고 `spaces.edn`에 absolute path로 등록한다. PIM vocabulary는 `Library/PIM.md`와 `Library/Objects.md`가 데이터로 소유하고, server code는 model/engine만 제공한다. 업로드는 `.qs/imports`에 stage하며 API 계약은 upstream 문서를 기다린다.

**근거.** 5년치 기록으로 space가 커져도 repository/build와 분리하고, 데이터는 backup/API/import 경로로 다룰 수 있어야 한다.

## 미결

- 플러그인 capability 협상과 버전 규약
- 로그 병합(envelope compaction)의 경계
- 인덱서와 `search/indexes/` 계약

## ADR-0022 — single product UI, no UI mode switch

**결정.** `legacy`, `declarative`, `headless`를 사용자 UI 모드로 제공하지 않는다. 이 branch는 하나의 제품 Workbench를 가지며, 브라우저 없는 서버 조합은 `profile=server` bundle 선택으로만 사용한다. `ui-mode.mjs`, `.qs-ui-mode`, `just use`, legacy `client/`와 기존 `ui-runtime/` 디렉터리는 제거한다.

**근거.** UI 호스팅 방식은 배포·branch 수준의 선택이지 사용자 상태가 아니다. 같은 서버가 여러 UI 구현을 동시에 지원하면 API·자산·테스트·문서의 단일 계약이 무너진다. `legacy`는 과거 branch에 보존하고 이 branch에서는 제품 Workbench만 유지한다.

## ADR-0023 — packages and bundles

**결정.** 실행 코드는 `packages/qs-core`, `qs-runtime`, `qs-base`, `qs-host`, `qs-ui`, `qs-pim`으로 나눈다. `bundles/`는 이 패키지와 플러그인을 조합하는 실행 단위다. `apps/`는 두지 않는다. `bundles/qs-server`가 서버 조합을, `bundles/qs-workbench`가 제품 UI 빌드와 Workbench 서버측 조합을, `bundles/qs-lab`이 실험 조합을 소유한다.

**근거.** "앱"은 독립 계층이 아니라 선택된 패키지·플러그인의 조합이다. 패키지는 import 방향과 소유권을, bundle은 배포·profile·feature 선택을 표현한다.

## ADR-0024 — engine port and adapters

**결정.** `qs-runtime`은 application/action/effect 수명주기의 port를 소유한다. Nexus는 UI-local dispatch adapter의 실제 후보로 검증한다. re-frame2는 공개된 안정 배포 좌표가 확인되기 전에는 vendoring하거나 기본 의존성으로 추가하지 않는다. 두 엔진을 동시에 같은 상태의 정본으로 사용하지 않는다.

**근거.** Nexus 2026.08.1은 공개 Clojars 좌표와 Replicant 연동 문서가 확인된다. re-frame2는 소스 VERSION이 `0.0.1.alpha`이고 좌표 집합이 아직 공개 release가 아니므로, 검증 없이 "도입 완료"로 표기하지 않는다. 제품 bundle은 하나의 adapter를 선택한다.

## ADR-0025 — Workbench split and plugin vocabulary

> Superseded by ADR-0026, which consolidates the split plugins into `plugins/qs-workbench` features.

**결정.** 거대한 `plugins/qs-workbench`를 `workbench-shell`, `workbench-explorer`, `workbench-editor`, `workbench-dock`, `workbench-palette`로 나눈다. Workbench server assembly·routing·asset host는 `bundles/qs-workbench`가 소유한다. `module`은 사용자 선택 단위에서 폐기하고, bundle의 plugin/feature 선택으로 대체한다.

**근거.** view container 하나와 view 하나를 위해 거대한 plugin을 유지하면 소유권·배포·테스트가 섞인다. 기존 view/command ID, placement/order/config provenance는 유지한다.

## ADR-0026 — one qs-workbench plugin with features

**결정.** `plugins/qs-workbench` 하나가 product Workbench plugin이 된다. shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile은 `features/<id>.{edn,cljc}`로 선언한다. `plugin.edn`은 `:features` map으로 default/requires/source를 소유한다. palette engine은 `src/qs/workbench_palette.cljc`에 두고, `src/qs/workbench/<feature>.cljc`처럼 feature 이름을 namespace 디렉터리로 중첩하지 않는다.

**근거.** `6d09e16` 경계 보고서와 extension taxonomy draft의 2계층 모델(plugin → feature)에 맞춘다. 이전의 `workbench-shell`/`workbench-explorer`/`workbench-command-palette`/`qs-mobile` 분리는 feature를 plugin으로 승격한 중간 상태였다. command palette는 Workbench shell과 command runtime 없이 독립 활성화될 수 없으므로 독립 plugin이 아니라 Workbench feature가 맞다. `modules/`는 신규 파일에서 폐기하고, feature loader가 data feature와 code feature를 모두 처리한다.

## ADR-0027 — one app, host profiles, bundle/plugin layers

**결정.** 제품 앱은 `apps/qs` 하나로 둔다. `web`/`headless`는 host profile이고, `pim`/`team`/`lab`/전문직 팩은 app이 아니라 bundle/plugin 조합이다. profile은 host 수준이며, space 데이터가 bundle 템플릿/팩을 선택한다. `workbench`는 space 종류가 아니라 GUI surface bundle이다.

번들/plugin에는 초기에는 `:categories`/`:tags` 메타데이터만 붙여 발견·마켓플레이스 분류에 사용하고, `pack`/`surface` 같은 별도 디렉터리나 런타임 타입을 성급히 만들지 않는다.

설정 레이어는 기본적으로 **plugin config 객체 전체 교체**다. deep merge는 삭제·기본값 복귀·tenant 누수를 설명하기 어려우므로 기본값으로 쓰지 않는다. `:requires`는 존재 보장이며 순서는 profile/space composition이 소유한다. bundle 상속 대신 순서 있는 합성을 사용한다.

PIM은 package에서 flat plugins(`qs-pages`, `qs-records`, `qs-tasks`, `qs-calendar` 등)와 `bundles/qs-pim` 조립으로 이동한다. generic space는 `packages/qs-base`가 소유한다. `packages/qs`는 CLI/MCP client distribution으로 남기고 두 번째 제품 app으로 만들지 않는다.
