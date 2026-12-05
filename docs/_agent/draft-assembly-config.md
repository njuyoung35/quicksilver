---
author: deepseek
---

> 업데이트(2026-12-06): UI 조립은 view container + view + placement 모델로 대체되었다. 현재 payload/계약은 `contract-module-v0.md`를 따른다.
# Drafting: 뷰 컨테이너 조립과 config override

> 상태: 논의용 초안. `docs/ux.md`의 "confirmed by human"을 기준으로 한다. 목표: **모든 UI 조각은 단일 EDN module**이고, 클라이언트는 코어 렌더러가 조립한다. 플러그인 저자는 React를 쓰지 않는다.

## 용어 (ux.md 확정)

| 영역 | 설명 | VS Code 대응 |
| --- | --- | --- |
| `:titlebar` | 최상단 타이틀 바 | title bar |
| `:lhs` | activity bar | activity bar |
| `:ilhs` | primary sidebar | primary side bar |
| `:rhs` | secondary sidebar | secondary side bar |
| `:bhs` | 패널/composite (SB의 workbench) | panel |
| `:statusbar` | 상태바 | status bar |

- 각 컨테이너는 **선언적 API**를 가진다: `:items`(뷰/탭)와 `:toolbar`(액션).
- 공통 요소: command palette, picker, notifications, webview, context menus. (언어 기능의 hover 등은 이후 기여 지점.)
- 앞서 쓴 "Dock"은 `:bhs`와 같은 대상이다. 문서에서는 `:bhs`를 정본으로 두고 "Dock"은 별칭으로 정리한다.

## 조립 모델

1. **기여**: 각 EDN 플러그인이 `:contributes {:view/containers [...]}`로 영역/아이템/툴바를, `:commands`/`:keybindings`/`:menus`로 동작을 선언한다.
2. **수집·검증**: qs core가 활성 플러그인의 기여를 모아 스키마·참조(`:type`, `:command`)를 검증한다.
3. **config 해석**: 레이어드 config를 적용해 표시/순서/숨김/치환을 결정한다.
4. **조립 결과**: 코어가 **workbench EDN 트리**를 만들어 클라이언트에 전달한다. 클라이언트는 `:type`을 내장 렌더러에 매핑해 DOM을 그린다.
5. **상호작용**: 아이템/툴바 액션은 `[:command id args]` EDN으로 발행된다.

```clojure
;; 조립 결과의 형태 (개념)
{:workbench
 {:regions
  {:titlebar  {:items [...] :toolbar [...]}
   :lhs       {:items [...] :toolbar [...]}
   :ilhs      {:items [...] :toolbar [...]}
   :rhs       {:items [...]}
   :bhs       {:composite :bhs/tabs
               :items [{:id "console" :title "Console" :view {:type :view/console}}]}
   :statusbar {:items [...]}}}}
```

- **순서/충돌**: `:order`(숫자) → `:priority` → `:id` 사전순. 모호한 순서를 만들지 않는다.
- **조건**: `:when`은 처음엔 단순 술어(`:space`, `:path`, `:role`, `:dirty?`, `:config`)만. 세션 데이터에 의존하는 복잡한 조건은 later.
- **미지의 `:type`**: 클라이언트는 placeholder를 그리고 코어는 경고를 남긴다(플러그인 미설치/버전 불일치 시 앱이 죽지 않게).
- **렌더러 등록**: 1차에는 **코어만** `:type` 렌더러를 등록한다. 플러그인이 렌더러를 제공하는 것은 이후(클라이언트 하프가 필요한 플러그인).

### 예: 상단 바 플러그인

```clojure
{:id "titlebar"
 :contributes
 {:view/containers
  [{:region :titlebar
    :items [{:type :titlebar/page-name}]
    :toolbar [{:type :button :id :save :title "Save"
               :command [:command :editor/save] :when [:dirty?]}]}]}}
```

### 예: bhs 탭 플러그인

```clojure
{:id "bhs-console"
 :contributes
 {:view/containers
  [{:region :bhs
    :items [{:id "console" :title "Console"
             :view {:type :view/console}}]}]}}
```

## Config override 철학

조립이 유용해지려면 "플러그인 기본값은 있고, 사용자/space가 그것을 덮어쓸 수 있다"가 데이터로 보장되어야 한다.

### 레이어 (낮음 → 높음)

| 순서 | 레이어 | 위치(안) |
| --- | --- | --- |
| 1 | 플러그인 기본값 | 플러그인 EDN `:default` |
| 2 | 패키지 기본값 | `package.edn :config` |
| 3 | 배포/서버 | `<root>/server.json` |
| 4 | space | `<space>/space.edn` 또는 `spaces.json` 항목의 `:config` |
| 5 | 사용자 | `users.json`/`user.edn` |
| 6 | 기기·로컬 | `<root>/.local/config.edn` |
| 7 | 실행 시 | env/CLI override |

### 병합 규칙

- 맵: **깊은 병합**. 스칼라: 교체. 벡터: 기본 **교체**(`:merge :append|:prepend`로 명시).
- `nil`/`[:delete]`: 키 제거를 명시.
- 타입 강제 없음. 스키마 위반은 그 레이어에서 거부하고 이전 값을 유지한다.
- 같은 레이어 안에서 충돌하면 마지막 선언이 아니라 **명시적 우선순위**로 결정한다(암묵적 순서 의존 금지).

### 조립에의 적용

- `:enabled`/`:disabled`: 플러그인·아이템·툴바 단위 on/off.
- `:order`/`:priority`: 재정렬.
- `:hide`: 표시만 끔(등록은 유지).
- `:view/type` 교체: 같은 데이터를 다른 렌더러로(마크다운 에디터 → raw 뷰 등).
- `:region` 이동: 아이템을 다른 컨테이너로 옮김.
- space 단위 override가 사용자 단위보다 먼저 적용되고, 기기/실행 레이어가 최종이다.

```clojure
;; space override 예
{:config
 {:bhs-console {:enabled false}
  :titlebar {:show-space-switcher false}
  :texteditor {:view/type :view/plain
               :config {:line-numbers false}}}}
```

### 설명 가능성

- 유효 config를 `qd config show --explain`으로 레이어별 출처와 함께 보여준다.
- 조립 결과에 각 아이템의 `:source`(플러그인 id, 레이어)를 남겨 왜 그렇게 보이는지 추적 가능하게 한다.
- config 변경은 재조립만 유발하고 플러그인 코드 재시작을 요구하지 않는다(순수 데이터).

## React를 쓰지 않는다는 목표

- **플러그인 = EDN**이므로 플러그인 저자는 React를 쓰지 않는다. 렌더러는 코어에 한 번만 존재한다.
- 현재 렌더러는 React + Radix다. **Radix는 React 전용**이라 인터랙티브 컴포넌트가 React를 강제한다.
- 렌더러 교체 후보:
  - **Zag.js vanilla**(`@zag-js/vanilla`): 상태머신 기반, 프레임워크 독립. Ark UI는 React/Vue/Solid를 강제하므로 제외.
  - **Web Components / Lit**: 프레임워크 없이 컴포넌트. 직접 작성 범위가 늘어난다.
  - **plain DOM + 소형 EDN 렌더러**: 의존성 최소, 포커스·업데이트·접근성 구현 부담.
- CodeMirror 6는 프레임워크 독립이므로 렌더러 교체에도 살아남는다.
- **권고:** 첫 그림은 현재 React 렌더러를 유지하고, 플러그인/조립/config를 EDN으로 먼저 확정한다. 렌더러 교체는 EDN 스키마와 분리된 실험이므로 나중에 Zag vanilla 스파이크로 비교한다. "React 코드를 짜지 않는다"는 목표는 플러그인 계층에서 이미 달성된다. 렌더러까지 React를 없앨지는 별도 결정.

## 현재 workbench → EDN 마이그레이션 (순서)

1. 조립 결과 스키마와 렌더러 `:type` 카탈로그를 확정한다(`:titlebar/*`, `:view/*`, `:bhs/*`, `:palette`, `:picker`, ...).
2. 현재 React 셸의 UI 인스턴스를 EDN 플러그인 파일로 옮긴다. React 컴포넌트는 **내장 렌더러**로 남는다(플러그인 코드 아님).
3. 서버가 조립 결과를 `/api/workbench`로 내려주고, 클라이언트는 이를 렌더한다.
4. config 레이어와 `qd config`/`qd plugin check`를 붙인다.
5. 이후 렌더러 교체(Zag vanilla)와 클라이언트 하프 플러그인을 실험한다.

## 결정이 필요한 것

1. 패키지 레이아웃과 `package.json`/`cordis.patch.yml` 생성 여부([단일 파일 플러그인 초안](draft-single-file-plugins.md)).
2. 컨테이너/아이템/툴바 스키마의 최소 집합과 `:type` 카탈로그.
3. config 레이어 순서와 병합 규칙 확정. 사용자 config 파일 위치.
4. 조립 결과 전달 방식(서버 `/api/workbench` vs 빌드 타임 EDN).
5. React 렌더러 유지 기간과 Zag vanilla 실험 시점.
6. `:bhs`/Dock 용어 통일(문서·코드 식별자).
