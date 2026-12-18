---
title: Workbench — 공통 컴포넌트와 주소
status: observed crosswalk and draft vocabulary
human_read_pct: null
---
# Workbench — 공통 컴포넌트와 주소

[사람이 승인한 UX 원본](../../approved/ux.md)의 상태 표기는 이 문서가 변경하지 않는다. 여기서는 같은 구성 요소가 [desktop](desktop.md)과 [mobile](mobile.md)에 어떻게 놓이는지 설명한다. **정의가 있다 / 렌더된다 / 승인됐다**는 각각 다른 질문이다.

| 재사용할 설명 단위 | 책임 — 화면마다 다시 그리지 않는 부분 |
| --- | --- |
| **Shell / chrome** | 타이틀·activity 선택·탐색/UI action·상태를 제공. drawer/topbar/nav 같은 실제 틀은 화면별 sheet에서 정의. |
| **View Container** | `items`와 `toolbar`를 받는 선언 주소. chrome·레이아웃 담당. `View`는 배치될 수 있는 기능 화면. 제품에는 슬롯이 선언됐더라도 모든 타입이 렌더되는 것은 아니다. |
| **Pane / view** | Explorer·Search·Calendar·Inspector 등의 제목/내용/action을 설명하는 재사용 단위. 로컬 collapse/focus와 domain 데이터는 별개. |
| **Editor Group / Editor** | 한 영역의 탭·도구·viewport와 현재 편집 대상. 승인 문서의 재귀 split tree는 별도 설계이며 현재 제품 `textarea` 1개를 다중 그룹으로 부르지 않는다. |
| **Transient surface** | palette/picker/form/sheet 등. 별도 focus, 닫기, 호출 의도를 가진다. overlay 선언과 특정 디바이스의 chrome은 같지 않다. |

### 트리를 접을 때 재사용할 구성

- `PaneFrame := Header(label, actions*) + ViewBody*` — sidebar/Inspector는 chrome의 위치만 바꾼다. 개별 view의 header/badge/actions와 body를 매번 상위 화면 트리에 풀어 쓰지 않는다.
- `EditorGroup := Header(tabs, actions) + Navigation? + Viewport(active editor)`. 승인 원본의 split은 `Group | Split(axis, children)`으로 따로 설명할 수 있다. 탭·breadcrumb·편집 도구는 editor group 안에 있고 `vloc:main`의 식별자는 유지한다.
- `TransientList := Input? + ResultGroups + Actions?`; palette/picker는 개별 command와 focus 동작을 보존하고 공통 틀만 공유한다. 이 이름은 문서에서만 쓴다. 코드나 새 contribution 타입으로 채택한 것이 아니다.

## 주소는 타입이 있는 값

| 종류 | 실제 예 | 의미 |
| --- | --- | --- |
| 승인 문서의 위치 라벨 | `vloc:ilhs`, `vloc:tbar` | 사람이 읽는 위치. manifest parser에서 이 문자열을 ID alias로 해석하지 않는다. |
| Product container ID / region | `:id "ilhs"`, `:region :ilhs` | 문자열 ID와 키워드 region은 별 필드. 동일 철자라도 값의 자리가 다르다. |
| Product slot / placement | `{:container "ilhs" :slot :items :order 10}` | 어느 container의 어느 구획에 놓는가. order/priority는 정렬, view ID나 물리적 좌표가 아니다. |
| View ID / type / definition ref | `"explorer"`, `:explorer/tree`, `[:view "explorer"]` | 각각 뷰 자체, renderer가 해석할 타입, core snapshot 참조. |
| Command ID / UI action | `"navigation/open-page"` / `:wb/open-page` | 서버 command string과 browser action keyword. legacy `view:toggle-left-sidebar`처럼 콜론인 ID도 보존한다. |
| Browser state 및 DOM hook | `[:layout :ilhs]`, `[data-wb-resizer="ilhs"]` | 각각 Explorer 폭과 리사이저 선택자. 주소/권한이 아니다. |
| Lab counterpart | `:vloc/ilhs`, `:container/explorer`, `:view/explorer` | 이름이 같은 부분이 있어도 [Lab EDN](../../../apps/qs/lab/resources/qs/ui/seed/v0.1/workbench.edn#L14-L24)과 제품 타입은 다르다. |

[`shell.edn`](../../../plugins/qs-workbench/features/shell.edn#L1)과 [`explorer.edn`](../../../plugins/qs-workbench/features/explorer.edn#L1)이 실제 입력이다. [`qs.modules`](../../../packages/qs-host/src/qs/modules.cljs#L23-L60)는 문자열 container와 slot 표현을, [plan](../../../apps/qs/src/qs/workbench/legacy_plan.cljs#L11-L29)은 reference 존재를 확인한다. [Workbench assembly](../../../apps/qs/src/qs/workbench.cljs#L130-L185)는 placement의 `:source`에 view ID를 담고 정렬한다. `/api/workbench` EDN에서는 `"ilhs"`가 container map key다. JSON command patch가 [키를 keywordize](../../../apps/qs/src/qs/ui/workbench/http.cljs#L6-L14)하므로 브라우저 안에서는 `:ilhs`로 조회한다. `:hide-containers` 같은 벡터의 **값**까지 keyword가 되지는 않는다.

### Product crosswalk

| UX 위치(라벨) | Container ID | 대표 선언 |
| --- | --- | --- |
| `vloc:tbar` | `"titlebar"` | `:items` `"page-name"`, `"space-switcher"`; toolbar의 palette/save/layout 버튼 |
| `vloc:lhs` | `"lhs"` | `"activity"` |
| `vloc:ilhs` | `"ilhs"` | `"explorer"`, `"search"`, `"calendar"` (`:items`) |
| `vloc:main` | `"main"` | `"texteditor"` |
| `vloc:rhs` | `"rhs"` | `"rhs-aux"` (렌더 label: Inspector) |
| `vloc:bhs` | `"bhs"` | `"overview"`, `"console"` |
| `vloc:sbar` | `"statusbar"` | `"statusbar-space"`, `"statusbar-save-state"` |
| transient | `"overlay"` | `"command-palette"`, `"page-picker"`, `"command-form"`, 선택된 `"objects-inbox"` |

**명명 제안:** 새 이름을 붙일 때 코드 namespace(`qs.ui.*`), 선언 타입(`:domain/name`), ID(외부에서 비교하는 안정 이름), 실제 placement(별도 record)의 축을 먼저 정한다. 작동하는 주소 위에서 `ilhs / items / explorer`처럼 읽기용 표기를 파생하되 문자열을 새로운 URL/API로 도입하지 않는다. 서로 다른 주소 축 사이를 이동할 때 기준 필드를 명시한다. [Inspector 계획](../inspection.md)은 이 모델을 화면에서 확인할 수 있게 하는 첫 소비자다.
