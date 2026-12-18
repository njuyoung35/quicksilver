---
author: deepseek
human_read_pct: null
---
# ADR

번호·제목·당시 본문은 이력으로 유지한다. **상태**는 현재 결정의 효력을, **적용**은 현재 구현 범위와 근거를 표시한다. 본문에 과거의 “결정”이라는 표현이 있어도 현재 상태가 `direction`/`deferred`면 구현·채택의 증거가 아니다.

| 상태 | 뜻 |
| --- | --- |
| `direction` · 방향 | 이론 또는 장기 지향점. 제품 계약이나 구현 요구가 아니다. |
| `proposed` · 제안 | 검토 중인 구체적인 선택. 승인이나 실행을 뜻하지 않는다. |
| `adopted` · 채택 | 현재 따르는 결정. 코드 반영과 검증 여부는 별도로 `적용`에 기록한다. |
| `deferred` · 보류 | 이유·재개 조건이 있어 지금 실행하지 않는다. |
| `superseded` · 대체 | 본래 결정은 이력이다. 대체 ADR 또는 현행 근거와, 살아남은 하위 계약을 기재한다. |

새 항목은 `맥락 → 상태/결정 → 적용(현행/부분/미구현과 증거) → 결과·후속`으로 기록한다. `human_read_pct`는 사람의 독서 표시이며 ADR 채택·구현 상태와 무관하다. [현행 API](architecture/platform-api.md) · [호환 계약](architecture/contracts.md)

## ADR-0001 — envelope-first 이벤트 모델

**상태:** `direction` · **적용:** 현재 모든 기록이 UUIDv7 envelope를 쓰지는 않는다. [식별자와 리비전](core/identity.md)에 현행 계약을 분리했다.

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

**상태:** `direction` · **적용:** 장기 보존 관례. 모든 주소·필드를 검증하는 공통 runtime 정책은 미구현.

1. **자기 서술적 포인터 스킴 강제**: `ev:`, `sha256:`, `loc:`, `https:`, `ext:` 접두사 의무화.
2. **단위는 필드명에 고정**: `duration: 30` 대신 `duration_sec: 30`.
3. **필드 의미 재사용 금지**: append-only 스키마 관리 + upcaster. 같은 이름을 다른 의미로 쓰지 않는다.
4. **아카이브 옆 평문 명세**: `SPEC.txt`를 데이터와 함께 보존한다.

## ADR-0003 — 네 개의 tier와 `push` + `incremental fold`

**상태:** `direction` · **적용:** 정본/작업/파생을 나누는 개념. 제시한 tier 디렉터리와 공통 push/fold API는 미구현.

| tier | 이름 | 성격 |
| --- | --- | --- |
| 0 | canonical asset storage `blobs/` | 불변 바이트. MIME만. 생명주기 개념 없음 |
| 1 | shared log `logs/YYYY-MM/<device_id>.edn` | 커밋된 사실(이벤트). append-only |
| 2 | variable workspace / staging | 미확정 편집, 동기화 이전 상태 |
| 3 | disposable projection & local state `.local/` | 언제든 재생성 가능한 뷰 |

**결정.** 첫 연산 추상화는 `push`(tier 1에 이벤트 추가)와 `incremental fold`(tier 3 투영 갱신) 두 개다.

## ADR-0004 — 저장 모델의 세 축 분리

**상태:** `direction` · **적용:** 매체·사건·역할의 분리 원칙. 공통 저장 스키마를 채택한 것은 아니다.

양식·매체·역할·관리 연산을 한 필드에 욱여넣지 않는다.

- **매체·형식 축**: 바이트와 MIME, tier 0.
- **사건·전이 축**: `ev`, tier 1. "무슨 일이 일어났는가"만.
- **역할·생명주기 축**: tier 3 투영이 해석해 씌우는 facet. 저장소의 고정 클래스가 아니다.

## ADR-0005 — 출처 클래스

**상태:** `direction` · **적용:** 출처 구분은 설계 어휘다. 현행 레코드와 Time Inbox의 provenance 필드는 별도 계약.

- `human/*`: 의도적 선언. 저빈도·고밀도·고신뢰.
- `collector/*`: 기계 관측. 고빈도·저밀도·노이즈.
- `derived/*`: 기계 해석. 알고리즘 교체 시 재생성 가능.

## ADR-0006 — 생명주기 소유권의 LoD 위임

**상태:** `direction` · **적용:** 생명주기 소유권 이론. 범용 statechart·수명 온톨로지는 보류.

| 영역 | 인지 모드 | 소유 주체 | ev 해상도 |
| --- | --- | --- | --- |
| 스트림·캡처·텔레메트리 | free & unorganized | 소유 안 함 (방임) | 발생 사실·롤업만. 망각과 확률적 검색에 위임 |
| 작업 파일·외부 플랫폼 | 작업 실행 생태계 | 외부 도구·OS·Git에 위임 | 내부 편집 추적 금지. 세션 경계·마일스톤만 |
| 시간 블록·핵심 결정 | organized & controlled | 시스템이 완전 소유 | 계획 → 실행 → 종료/폐기 상태 머신 |

모든 생명주기를 제어하려는 시도는 엔트로피와의 무모한 싸움이다.

## ADR-0007 — 서버 우선, `docs/`를 첫 space로

**상태:** `adopted` · **적용:** 저장소 문서를 `docs` Space로 호스팅한다.

클라이언트보다 서버를 먼저 만든다. SilverBullet처럼 `docs/` 폴더 자체를 space로 호스팅해 초기 실험과 디버깅에 쓴다. 언어 경계는 [Drafting](architecture/contracts.md)을 따른다: 의미·조정은 Clojure/EDN, 외부 세계 접촉은 JS/TS.

## ADR-0008 — VS Code extension API를 참조한 플러그인 모델

**상태:** `adopted` · **적용:** 참조 방향과 EDN 선언을 채택. 일반 activation event와 host syscall은 미구현.

세 기둥을 차용한다: **activation events**, **contribution points**, **API namespaces**. 단, 선언은 `package.json`이 아니라 `plugin.edn`에 둔다. JSON 중심 선언을 EDN/Clojure 중심으로 옮기는 것이 이 프로젝트의 의의다. 상세는 [Extension](features/extension.md).

## ADR-0009 — DOM + daisyUI/Tailwind + Radix UI (superseded by ADR-0013)

**상태:** `superseded` · **적용:** ADR-0013, 이후 single product UI/현재 Replicant 경로(ADR-0022/0024).

**결정.** 클라이언트는 DOM 기반으로 간다. 시각 값은 daisyUI 5 + Tailwind CSS 4가 소유하고, 행동·ARIA는 Radix UI(헤드리스)가 담당한다. quicksilver 코어는 의미 토큰 이름만 선언하며 색상값·수치를 갖지 않는다.

**근거.** 구체값은 테마 변수(`--color-*`, `--radius-*`, `--spacing`)로 제공되어 교체·다크모드가 컴포넌트 수정 없이 가능하다. Radix는 unstyled/ARIA로 Tailwind와 결합하기 쉽다. Ark UI/Zag는 상태머신이 필요해질 때 어댑터 교체로 도입한다.

## ADR-0010 — 에디터는 클라이언트 JS 플러그인(T1)

**상태:** `deferred` · **적용:** 현재는 textarea. [Editor 경계](ui/editor.md)의 mount/update/dispose 계약 뒤에 재검토.

**결정.** CodeMirror 6 기반 텍스트 에디터는 클라이언트 JS의 시각 플러그인(T1)으로 둔다. 서버(Clojure)는 페이지 읽기/쓰기를 맡고, 에디터는 렌더링·입력만 담당한다. 계약·엔진·기능 패키지를 분리한다([naming draft](foundations/glossary.md)).

**근거.** CM6은 브라우저 JS 전용이다. qs 코어는 셸·커맨드 버스·레지스트리·토큰만 갖고 "슴슴"하게 유지한다.

## ADR-0011 — EDN 우선, 얕은 관행 영역은 JSON 허용

**상태:** `adopted` · **적용:** EDN manifest·v1, JSON browser command 등 의도적으로 두 전송 형식을 보존.

**결정.** 의미·구조·커맨드·매니페스트는 EDN으로 쓴다. i18n 라벨처럼 의미 깊이가 얕고 기존 관행이 JSON인 영역은 JSON을 허용한다. i18n은 초기 이슈가 아니다.

**근거.** EDN은 Clojure 도구·REPL·스키마와 맞물린다. 반면 번역 문자열은 도구 생태계(번역 플랫폼, JSON 로더)와 맞물리는 편이 낫다. 두 형식을 계층별로 구분해 혼용을 관리한다.

## ADR-0012 — 클라이언트는 셸 + 레지스트리, 선언은 서버 EDN으로 (superseded by ADR-0013)

**상태:** `superseded` · **적용:** ADR-0013. 선언과 renderer 분리는 남았지만 React 셸은 현행이 아니다.

**결정.** 클라이언트는 React 셸(상단 바·트리·에디터·Dock)과 **기여 레지스트리**로 구성한다. 셸은 시각 모듈을 직접 import하지 않고, 모듈이 레지스트리에 Dock 탭/뷰를 등록한다. 향후 동적 UI는 서버가 EDN 선언을 제공하고 같은 레지스트리가 렌더한다(초기 MVP는 정적 셸 + JSON 데이터 API).

**근거.** SCI를 브라우저에 넣지 않고 Clojure는 데이터·의미·커맨드에 집중시킨다. 레지스트리는 플러그인 경계이자, 셸을 "슴슴"하게 유지하는 장치다.

## ADR-0013 — Lit 3 + Zag, views/containers, command registry, PWA

**상태:** `superseded` · **적용:** 복합 결정: Lit renderer는 현행 Replicant/Nexus 경로(ADR-0022/0024), 신규 module 형식은 ADR-0026으로 대체. view/container, PWA, 협력 취소는 유지.

**결정.** 클라이언트 렌더러는 Lit 3 + Zag vanilla(light DOM)로 확정한다. React/Radix/Preact는 제거한다. workbench는 **view container**(region/layout/size/rules)와 **view**(type/props/placements)로 분리하고, command는 `qs.commands`(CLJC)에 programmatic하게 등록한다. module은 `.edn`뿐 아니라 `.cljc`/`.cljs` code module을 허용한다. PWA(manifest/service worker)를 기본 제공하고, `@qs/mobile` plugin의 `:devices`로 모바일 drawer/hide를 정의한다.

**근거.** EDN/code module이 정적 manifest와 동작을 함께 소유하면 클라이언트는 레이아웃 모드와 effect만 알면 된다. command 단일 출처는 편집기·워크벤치·팔레트의 동작을 일관되게 만든다. PWA standalone은 브라우저 chrome 단축키 충돌을 줄인다.

**취소.** `qs.cancellation`의 `CancellationToken`/`CancellationTokenSource`를 프로토콜로 두고, command handler는 협력적으로 취소를 확인한다.

## ADR-0014 — qs-workbench을 core로 둔다

**상태:** `superseded` · **적용:** Workbench는 core가 아니다. ADR-0023의 패키지 경계와 ADR-0026/0027의 조합. [현행 경계](architecture/packages.md).

**결정.** command registry, contributions, spaces, pages, workbench 조립을 `plugins/qs-workbench/src/qs/`로 옮긴다. `packages/qs-host/src/qs/`에는 HTTP/config/fs/modules/static/discovery/main 엣지만 남긴다. boot는 `plugins/qs-workbench/src`를 main보다 먼저 classpath에 추가한다. command ID는 `namespace/action` 문법을 강제한다(예: `editor/save`, `navigation/open-page`).

**근거.** workbench는 spaces/pages/commands/contributions에 의존하므로 별도 core 묶음이 자연스럽다. "특별한 이름"의 서버 내부 디렉터리보다, 하나의 core plugin이 자기 의존성을 함께 소유하는 편이 경계가 명확하다.

## ADR-0015 — view container slots, toolbar positions and `view:` commands

**상태:** `adopted` · **적용:** container `:items`/`:toolbar`와 `view:` command는 보존. 모든 slot이 범용 renderer를 가진 것은 아니다.

**결정.** view container는 `:slots {:items ..., :toolbar ...}`로 아이템 배치와 toolbar 상대 위치를 정의한다. toolbar는 컨테이너별 `:position :start/:end/:top/:bottom`을 갖는다. sidebar/panel 토글은 `view:toggle-left-sidebar`, `view:toggle-right-sidebar`, `view:toggle-panel`, `view:toggle-theme` command로 구동하고 `view/toggle` effect를 낸다. 데스크톱 toolbar는 아이콘 버튼으로 노출하고 모바일에서는 숨긴다.

**근거.** VS Code처럼 컨테이너가 자기 chrome의 배치를 소유하고, 공통 item/toolbar 렌더러가 이를 해석한다. command namespace는 `view:`로 고정해 UI 동작이 어디에 속하는지 드러낸다.

## ADR-0016 — focus scope stack and view-declared context shortcuts

**상태:** `direction` · **적용:** context-aware shortcut 의도는 유효. 본문의 focus stack 전체는 현행 계약으로 확인되지 않았으며, 이를 모두 구현했다는 뜻이 아니다.

**결정.** focus/selection/hover/menu/input 개념은 유지하되, store에는 `explorerSelection`과 `contextMenu`만 둔다. focus는 `document.activeElement`와 `data-qs-scope` 조상으로, input/visible은 이벤트 시점에 파생한다. shortcut은 메뉴 → view → container → app 순서의 **focus scope stack**으로 해석하며, context menu는 owner view의 bindings를 anchor target으로 위임한다. view의 `:keybindings`가 command의 global shortcut을 context 안에서 가로챈다.

**근거.** 전역 focus/input/hover 상태 동기화 버그를 피하고, 메뉴가 닫히면 자연스럽게 하위 scope로 우선순위가 돌아간다. 사용자는 VS Code식 `view.explorer.visible`/`focusedView`/when 문자열과 같은 멘탈 모델을 유지한다.

## ADR-0017 — `*.mod.cljc` modules vs `src/qs` core

**상태:** `superseded` · **적용:** ADR-0026 feature layout. 구 문법 읽기는 [호환 어댑터](host/capabilities.md)만 유지.

**결정.** `plugins/qs-workbench/src/qs`는 core source다. command palette, page picker, input prefix, mobile처럼 선택적으로 켜지는 기능은 `plugins/*/modules/*.mod.cljc` module로 두고, 각 module이 `:qs/module 1`, `:id`, `:version`, `:api`를 포함한 자기 완결 manifest를 소유한다. view/command/prefix는 module이 등록하되, 브라우저 Lit renderer는 client source에 남긴다. EDN은 선언 데이터, module은 기능 단위, plugin/package는 배포 단위로 구분한다.

**근거.** core에는 실행에 항상 필요한 기능만 남기고, module은 자기 contribution과 manifest를 함께 가지므로 활성화/비활성화와 확장이 명확해진다. 용어 구분은 `docs/terminology.md`에 둔다.

## ADR-0018 — file commands and schema-driven argument forms

**상태:** `adopted` · **적용:** 파일 command ID와 arg form 사용. 모든 action의 범용 인자/컨텍스트 해석기가 있다는 뜻은 아니다.

**결정.** 파일 mutation은 `file:new-file`, `file:new-folder`, `file:rename`, `file:delete`, `file:move`가 소유하고 explorer는 target context를 공급하는 consumer로 둔다. command는 `:args` field descriptor와 `:form`을 선언하며, invocation gateway가 context/default를 해석하고 부족한 필수 인자를 `qs-form.mod`의 schema form 또는 explorer inline collector로 수집한 뒤 실행한다. server handler는 완성된 인자만 검증·실행한다.

**근거.** 파일 동작은 explorer 없이도 command palette/다른 surface에서 실행할 수 있어야 하며, UI별로 form/inline을 다르게 제공하되 command contract는 하나로 유지해야 한다.

## ADR-0019 — page recovery surface

**상태:** `adopted` · **적용:** 페이지 없음 recovery는 현행 Workbench 계약.

**결정.** URL이 없는 페이지를 가리키면 space shell을 fallback load한 뒤 main editor 대신 recovery surface를 표시한다. recovery는 `space`, `path`, `message`를 보존하고 Go to space / Choose page / Retry / Create page / Dismiss command actions를 제공한다. `file:new-file`로 missing path를 직접 생성할 수 있다.

**근거.** explorer와 topbar를 유지한 채 복구 선택지를 제공해야 하며, 단순 error banner만으로는 stale URL에서 빠져나오기 어렵다.

## ADR-0020 — server-owned tree/namespaces and when AST

**상태:** `adopted` · **적용:** 서버 tree/namespace와 when AST는 현행. Squint와 product view-type self-registration은 현행 구현이 아니다.

**결정.** explorer tree는 `qs.spaces/tree`의 nested `:tree`를 서버가 소유하고 client는 렌더만 한다. command namespace 목록은 workbench payload에 포함한다. when string은 `qs.when`이 AST로 compile하고 browser는 AST를 평가한다. client view-type은 component self-registration으로 등록한다. client 핵심 helper는 squint로 JS에 compile할 수 있도록 `client/core` 경계를 둔다.

**근거.** 정책/스키마를 서버·module에 두고 browser는 얇은 adapter로 유지한다. keydown 조건은 client 평가가 필요하므로 AST만 전달한다.

## ADR-0021 — monospace data root and PIM vocabulary

**상태:** `adopted` · **적용:** Space 모델·vocabulary는 사용자 Markdown, v1 record/commit은 별도 저장. import layout과 후속 orchestration은 [PIM](features/pim.md)에 구분.

**결정.** monospace vault는 repository 밖 `/var/lib/qs/spaces/monospace`에 두고 `spaces.edn`에 absolute path로 등록한다. PIM vocabulary는 `Library/PIM.md`와 `Library/Objects.md`가 데이터로 소유하고, server code는 model/engine만 제공한다. 업로드는 `.qs/imports`에 stage하며 API 계약은 upstream 문서를 기다린다.

**근거.** 5년치 기록으로 space가 커져도 repository/build와 분리하고, 데이터는 backup/API/import 경로로 다룰 수 있어야 한다.

## 미결

- 플러그인 capability 협상과 버전 규약
- 로그 병합(envelope compaction)의 경계
- 인덱서와 `search/indexes/` 계약

## ADR-0022 — single product UI, no UI mode switch

**상태:** `adopted` · **적용:** UI 모드 제거는 유지. `server` 표기는 ADR-0027의 `headless`에 대한 호환 alias.

**결정.** `legacy`, `declarative`, `headless`를 사용자 UI 모드로 제공하지 않는다. 이 branch는 하나의 제품 Workbench를 가지며, 브라우저 없는 서버 조합은 `profile=server` bundle 선택으로만 사용한다. `ui-mode.mjs`, `.qs-ui-mode`, `just use`, legacy `client/`와 기존 `ui-runtime/` 디렉터리는 제거한다.

**근거.** UI 호스팅 방식은 배포·branch 수준의 선택이지 사용자 상태가 아니다. 같은 서버가 여러 UI 구현을 동시에 지원하면 API·자산·테스트·문서의 단일 계약이 무너진다. `legacy`는 과거 branch에 보존하고 이 branch에서는 제품 Workbench만 유지한다.

## ADR-0023 — packages and bundles

**상태:** `superseded` · **적용:** 패키지 소유권은 유지하되 no-app/서버·Workbench 앱 번들 배치는 ADR-0027이 대체.

**결정.** 실행 코드는 `packages/qs-core`, `qs-runtime`, `qs-base`, `qs-host`, `qs-ui`, `qs-pim`으로 나눈다. `bundles/`는 이 패키지와 플러그인을 조합하는 실행 단위다. `apps/`는 두지 않는다. `bundles/qs-server`가 서버 조합을, `bundles/qs-workbench`가 제품 UI 빌드와 Workbench 서버측 조합을, `bundles/qs-lab`이 실험 조합을 소유한다.

**근거.** "앱"은 독립 계층이 아니라 선택된 패키지·플러그인의 조합이다. 패키지는 import 방향과 소유권을, bundle은 배포·profile·feature 선택을 표현한다.

## ADR-0024 — engine port and adapters

**상태:** `adopted` · **적용:** Nexus는 실제 browser build에 고정. re-frame2는 보류; 범용 engine port/선택은 아직 설계. [엔진 대조](runtime/engines.md).

**결정.** `qs-runtime`은 application/action/effect 수명주기의 port를 소유한다. Nexus는 UI-local dispatch adapter의 실제 후보로 검증한다. re-frame2는 공개된 안정 배포 좌표가 확인되기 전에는 vendoring하거나 기본 의존성으로 추가하지 않는다. 두 엔진을 동시에 같은 상태의 정본으로 사용하지 않는다.

**근거.** Nexus 2026.08.1은 공개 Clojars 좌표와 Replicant 연동 문서가 확인된다. re-frame2는 소스 VERSION이 `0.0.1.alpha`이고 좌표 집합이 아직 공개 release가 아니므로, 검증 없이 "도입 완료"로 표기하지 않는다. 제품 bundle은 하나의 adapter를 선택한다.

## ADR-0025 — Workbench split and plugin vocabulary

**상태:** `superseded` · **적용:** ADR-0026이 분리 Workbench plugin을 다시 feature로 묶었다.

> Superseded by ADR-0026, which consolidates the split plugins into `plugins/qs-workbench` features.

**결정.** 거대한 `plugins/qs-workbench`를 `workbench-shell`, `workbench-explorer`, `workbench-editor`, `workbench-dock`, `workbench-palette`로 나눈다. Workbench server assembly·routing·asset host는 `bundles/qs-workbench`가 소유한다. `module`은 사용자 선택 단위에서 폐기하고, bundle의 plugin/feature 선택으로 대체한다.

**근거.** view container 하나와 view 하나를 위해 거대한 plugin을 유지하면 소유권·배포·테스트가 섞인다. 기존 view/command ID, placement/order/config provenance는 유지한다.

## ADR-0026 — one qs-workbench plugin with features

**상태:** `adopted` · **적용:** 현행 `qs-workbench` features. 독립 선택 단위로 다시 나누려면 실제 소비와 수명 경계를 먼저 검증.

**결정.** `plugins/qs-workbench` 하나가 product Workbench plugin이 된다. shell, explorer, editor, dock, palette, page-picker, form, input-prefixes, mobile은 `features/<id>.{edn,cljc}`로 선언한다. `plugin.edn`은 `:features` map으로 default/requires/source를 소유한다. palette engine은 `src/qs/workbench_palette.cljc`에 두고, `src/qs/workbench/<feature>.cljc`처럼 feature 이름을 namespace 디렉터리로 중첩하지 않는다.

**근거.** `6d09e16` 경계 보고서와 extension taxonomy draft의 2계층 모델(plugin → feature)에 맞춘다. 이전의 `workbench-shell`/`workbench-explorer`/`workbench-command-palette`/`qs-mobile` 분리는 feature를 plugin으로 승격한 중간 상태였다. command palette는 Workbench shell과 command runtime 없이 독립 활성화될 수 없으므로 독립 plugin이 아니라 Workbench feature가 맞다. `modules/`는 신규 파일에서 폐기하고, feature loader가 data feature와 code feature를 모두 처리한다.

## ADR-0027 — one app, host profiles, bundle/plugin layers

**상태:** `adopted` · **적용:** 단일 app, host profiles, metadata, generic Space의 base 이동은 적용. space별 bundle/default evaluation, PIM flat plugin 조합은 미구현.

**결정.** 제품 앱은 `apps/qs` 하나로 둔다. `web`/`headless`는 host profile이고, `pim`/`team`/`lab`/전문직 팩은 app이 아니라 bundle/plugin 조합이다. profile은 host 수준이며, space 데이터가 bundle 템플릿/팩을 선택한다. `workbench`는 space 종류가 아니라 GUI surface bundle이다.

번들/plugin에는 초기에는 `:categories`/`:tags` 메타데이터만 붙여 발견·마켓플레이스 분류에 사용하고, `pack`/`surface` 같은 별도 디렉터리나 런타임 타입을 성급히 만들지 않는다.

설정 레이어는 기본적으로 **plugin config 객체 전체 교체**다. deep merge는 삭제·기본값 복귀·tenant 누수를 설명하기 어려우므로 기본값으로 쓰지 않는다. `:requires`는 존재 보장이며 순서는 profile/space composition이 소유한다. bundle 상속 대신 순서 있는 합성을 사용한다.

PIM은 package에서 flat plugins(`qs-pages`, `qs-records`, `qs-tasks`, `qs-calendar` 등)와 `bundles/qs-pim` 조립으로 이동한다. generic space는 `packages/qs-base`가 소유한다. `packages/qs`는 CLI/MCP client distribution으로 남기고 두 번째 제품 app으로 만들지 않는다.


## 검토 후보 (미발번)

- `proposed` — [Cold/warm/hot, generation, 파생 index](runtime/execution-paths.md)와 [Inspect 주소](ui/inspection.md). 전이를 설명하는 모델이며 런타임 기능이 아니다.
- `proposed` — [권한 범위가 좁은 host service port](host/capabilities.md). 로컬/Fake read-only 계약부터 검증한다.
- `deferred` — [시간축·fact·생명주기 온톨로지](foundations/theory/time-inbox.md). 사례를 더 받은 뒤 데이터 모델을 논의한다.
- `direction` — [가상 EAV와 물리 저장의 분리, 독립 이력, Markdown-first 복구](foundations/theory/information-and-recovery.md). [0.4 인수 원장](architecture/information-substrate.md)이 합의와 실험 후보를 구별한다.
- `proposed` — [P1 파일 관측·증거 기반 diff·MRR/MRP](architecture/file-observation.md): 기본 OFF인 읽기 pilot. release adoption, 안정 Artifact ID, Revision graph, 저장 엔진/캐시 선택을 포함하지 않는다.
- `proposed` — [저장소 토폴로지와 authority key](architecture/store-topology.md), [Blob/Artifact/Revision/Representation/Locator](architecture/blob-and-representation.md). 파일 정본을 유지한 채 fixture로 비교한다.
- `open` — [Context, Virtual Space, ACE 탐색](foundations/theory/context-and-navigation.md). 소유 범위와 저장 형식은 미결정이다. ACE는 탐색 진입점이면서 **물리 partition이어도 되고**, 코어가 경계를 규정하지 않으며 ACE 프레임워크는 plugin 수준에서 조작적으로 지원될 수 있다. 승인 UX 자체를 바꾸지 않는다.
- `direction` — **Git-backed revision store**(2026-12-13). 중앙 허브의 bare shadow Git, Markdown bytes는 파일/Revision, EAV는 외재적 속성, filter/LFS-like 정책, 클라이언트는 Git을 모름. [결정](research/open-questions.md#2026-12-13-결정--git-backed-revision-store) · [구현](architecture/revision-git.md)
- `direction` — **EAV 기반 ref/id 기판**. `rel`/`kind`를 최소 진입점으로 두고 연산 공간을 사례에 따라 펼친다. `qs-objects`의 EAV projection/index 기능은 코어 패키지 통합을 검토하되 아직 이동하지 않는다. [EAV와 ref](core/eav-and-refs.md)
- `direction` — **LHS 전역 탐색 / RHS 현재 맥락**. EAV history·API introspection을 LHS로, RHS는 최소화. [디자인 원칙](foundations/theory/architecture-principles.md#탐색-표면--lhs는-전역-rhs는-현재-맥락)
- `proposed` — [링크, lifecycle, 외부 효과](foundations/theory/links-lifecycle-effects.md). 링크 정본·temporal store·durable outbox는 실제 수요가 있을 때만.
- `pilot` — [Timebox / Session / Task](features/timebox.md). 계획과 실제를 분리하되 새 전이 엔진/Calendar 재설계는 아직 아니다.
- `deferred` — federation/CRDT/다중 tenant와 [연구 백로그](research/open-questions.md)의 P2–P3 항목. 실제 협업·측정 요구 없이 도입하지 않는다.
