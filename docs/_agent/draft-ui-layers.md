---
author: deepseek
---

> 업데이트(2026-12-06): workbench는 view container(view-containers/)와 view(views/)로 정의된다. 아래 `:regions` 예시는 이전 초안이다.
# Drafting: UI 계층 — 선언, 토큰, 테마, 구체값

> 상태: 초안. **렌더러는 Lit 3 + Zag vanilla로 확정**(React/Radix/Preact 제거, 2026-12-06). 아래 토큰/계층 원칙은 유효하다.

## 명제

1. **qs는 구조·의미·행동만 선언한다.** 색상값(hex), 픽셀 수치, 폰트 크기를 코어 코드에 넣지 않는다.
2. **구체값은 테마 라이브러리가 소유한다.** daisyUI/Tailwind의 테마 변수와 스케일을 그대로 쓴다.
3. **선언은 EDN, 렌더링은 JS 엣지.** Clojure(서버)는 무엇을·어디에·어떤 의미로 보여줄지 선언하고, 클라이언트 JS가 그 선언을 소비해 DOM을 그린다.
4. **행동(상호작용·ARIA)은 헤드리스 라이브러리 + 커맨드 발행.** 상태는 어댑터(JS)가 소유하고, 결과는 EDN 커맨드로 올라온다.

## 계층

| 계층 | 소유 | 형식 | 예 |
| --- | --- | --- | --- |
| L0 행동 | JS 어댑터(헤드리스/CM6/DOM) | 코드 | 포커스, 열림/닫힘, 선택, 키 처리 |
| L1 구조·역할 | quicksilver (EDN) | 선언 | 화면, 뷰, 패널, 커맨드, 메뉴, 키바인딩 |
| L2 의미 토큰 | quicksilver (EDN) | 키워드 | `:tone/primary`, `:space/3`, `:radius/md` |
| L3 테마 매핑 | 테마 플러그인 | EDN/CSS | `:tone/primary → --color-primary` |
| L4 구체값 | daisyUI/Tailwind | CSS | `#…`, `0.75rem`, 폰트 스택 |

**규칙:** L1 문서에는 L3/L4 값이 등장하지 않는다. L2 토큰 이름만 쓴다. L2→L3 매핑은 테마가, L3→L4는 CSS가 해결한다.

## 결정 (2026-12-06)

- **DOM** 확정.
- 스택: **daisyUI 5 + Tailwind CSS 4 + Radix UI**. Ark UI/Zag는 상태머신이 필요해질 때 어댑터 교체로 도입(현재 선택은 Radix).
- 구체값 출처는 패키지 소스로 확인했다.
  - daisyUI 5.8.3: `--color-base-100/200/300`, `--color-base-content`, `--color-primary`…`--color-error`(각 `-content`), `--radius-box|field|selector`, `--size-field|selector`, `--border`, `--depth`, `--noise`. 테마는 `data-theme`/`prefers-color-scheme`로 전환.
  - Tailwind 4.3.5: `--spacing: 0.25rem`, `--radius-*`, `--text-*`(라인하이트 포함), `--font-*`, `--color-*` 팔레트.
- 따라서 qs는 변수 **이름**만 참조하고, 값은 daisyUI 테마와 Tailwind 스케일이 소유한다.
- CodeMirror 브리지도 같은 변수를 쓴다: `EditorView.theme({'&': {backgroundColor: 'var(--color-base-100)', color: 'var(--color-base-content)'}})`처럼 값 없이 매핑한다.

## VS Code UX 용어 매핑

| VS Code | quicksilver | 선언 지점 |
| --- | --- | --- |
| Activity Bar | `:region/activity` | workbench layout |
| Primary / Secondary Sidebar | `:region/sidebar-primary`, `:region/sidebar-secondary` | layout |
| Editor Group | `:region/main` (pane 묶음) | layout |
| Panel (terminal/problems/output) | `:region/panel` | layout |
| Status Bar | `:region/status` | layout |
| View / View Toolbar | `:view/*` + `:toolbar/view` | view 등록 |
| Sidebar / Editor / Panel Toolbar | `:toolbar/sidebar`, `:toolbar/editor`, `:toolbar/panel` | view 등록 |
| Status Bar Item | `:status/item` | command 등록 |
| Command Palette | 커맨드 팔레트 (`:workbench/palette`) | 코어 |
| Quick Pick / Input Box | `:ui/pick`, `:ui/input` | `qs.window` |
| Notification | `:ui/notify` | `qs.window` |
| Context Menu | `:menu/<context>` | `:contributes :menus` |
| Webview | `:view/webview` (격리 surface) | view 등록 |
| Walkthrough / Settings | `:workbench/onboarding`, `:workbench/settings` | T2+ 플러그인 |

## 선언 예시

```clojure
;; L1: 워크벤치 배치 — 색·수치 없음
{:workbench
 {:regions
  {:activity    {:views [:view/nav]}
   :sidebar     {:views [:view/spaces]}
   :main        {:panes [{:view :editor/text
                          :buffer [:buffer 42]
                          :size :size/fill}
                         {:view :view/outline
                          :size :size/sidebar}]}
   :status      {:items [:status/index :status/space]}}}}
```

```clojure
;; L1/L2: 뷰 props — 의미 토큰만
{:view :button
 :label "Save"
 :tone :tone/primary
 :size :size/md
 :command [:command :editor/save {:buffer 42}]}
```

```clojure
;; L3: 테마 플러그인의 매핑 (qs 코어 아님)
{:tokens
 {:tone/primary   {:bg "--color-primary" :fg "--color-primary-content"}
  :surface/raised {:bg "--color-base-200"}
  :size/md        {:height "--size-10" :px "--spacing-3"}
  :radius/md      {:value "--radius-box"}
  :font/mono      {:value "--font-mono"}}}
```

## 토큰 어휘 (초안)

- 표면: `:surface/base|raised|sunken|inverse`
- 글자: `:text/primary|muted|inverse`
- 색조: `:tone/primary|neutral|success|warning|danger|info`
- 경계: `:border/subtle|strong|focus`
- 간격: `:space/1..8` (Tailwind 스케일)
- 크기: `:size/xs|sm|md|lg|xl|fill|sidebar`
- 모서리: `:radius/sm|md|lg|full`
- 글꼴: `:font/body|mono`
- 밀도: `:density/compact|cozy`
- 그림자: `:elevation/0..3`

토큰 이름은 안정적으로, 값은 언제든 교체 가능하게.

## 라이브러리 탐색 (2026-12 기준 버전)

| 후보 | 버전 | 역할 | 비고 |
| --- | --- | --- | --- |
| **daisyUI** | 5.8.3 | L4 테마 변수·컴포넌트 클래스 | `--color-*`, `--radius-*` 등 시맨틱 변수 제공. Tailwind 4와 결합 |
| **Tailwind CSS** | 4.3.5 | L4 스케일·유틸리티 | CSS-first `@theme`로 토큰 정의 |
| **Radix UI** | 1.3.x | L0 헤드리스(React) | unstyled + ARIA. Tailwind 조합 용이 |
| **Headless UI** | 2.2.10 | L0 헤드리스 | 가볍지만 프리미티브 수 적음 |
| **React Aria Components** | 1.23.0 | L0 헤드리스 | ARIA·i18n 최강, render prop 스타일 |
| **Ark UI / Zag** | 5.40.1 / 1.49.0 | L0 상태 머신 | 상태 머신 기반 — "데이터·커맨드" 철학과 가장 가깝다 |
| **CodeMirror** | 6.7.6 / 6.44.2 | 에디터 | `EditorView.theme`으로 같은 CSS 변수에 브리지 |

- **추천:** 시각은 daisyUI + Tailwind, 행동은 **Radix UI(또는 Ark UI)** 를 어댑터 레지스트리 뒤에 둔다. 한 라이브러리에 코어를 결합하지 않는다.
- CodeMirror 테마는 별도 브리지 모듈에서 `--color-*` 변수를 참조해 정의한다(구체값 없음).
- 별도 디자인 토큰 라이브러리(Open Props 등)는 daisyUI로 부족할 때만 도입.

## CodeMirror 6의 위치

- **클라이언트 JS**다. Clojure 런타임(nbb)이나 서버에서 실행되지 않는다.
- **시각 플러그인**(`plugins/qs-editor`, T1)이 소유한다. qs 코어 클라이언트는 셸·커맨드 버스·surface·테마 토큰만 가진다.
- 조기 MVP에서는 코어 클라이언트 하프에 최소 에디터를 두고, 안정화 후 플러그인으로 추출하는 경로도 허용한다.
- 서버 역할은 페이지 읽기/쓰기(Clojure, 향후 push/fold)이고, 에디터는 렌더링만 한다.

## 컴포넌트 레지스트리

```clojure
;; EDN: 무엇을 보여줄지
{:view :ui/menu
 :trigger {:view :button :label "Actions"}
 :items [{:label "Open" :command [:command :navigation/open-page {}]}
         {:label "Delete" :tone :tone/danger :command [:command :page/delete {}]}]}
```

```js
// JS: 어떻게 그릴지 (Radix DropdownMenu + daisyUI 클래스)
registry.set('ui/menu', MenuAdapter)
```

- EDN → JS 어댑터 매핑은 레지스트리 한 곳에서만.
- 어댑터는 커맨드를 `[:command id args]` 형태의 EDN으로 발행하고, qs 코어가 실행한다.
- 열림/포커스/선택 같은 일시 상태는 어댑터(헤드리스) 내부에 둔다.

## 접근성·테마

- ARIA·키보드 내비게이션은 헤드리스 라이브러리가 제공.
- 라이트/다크는 테마 플러그인의 두 매핑으로 해결하고, 컴포넌트는 바뀌지 않는다. 기본은 시스템 설정.
- 아이콘은 심볼/이모지 대신 테마 아이콘 세트(추후 결정).

## 열린 질문

- DOM 기반(CM6 + daisyUI)으로 확정할지, 캔버스/WebGL 엔진이 필요한 순간이 올지.
- 토큰 어휘의 최소 집합과 버전 규약.
- 클라이언트를 Clojure(SCI/scittle)로 선언하고 JS 컴포넌트로 투영할지, 서버 EDN → JS 레지스트리로 갈지(현 추천: 후자).
- i18n: 라벨은 locale JSON/EDN 중 무엇을 쓰고 누가 번역하는가.
