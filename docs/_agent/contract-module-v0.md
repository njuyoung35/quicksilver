---
author: deepseek
---
# Contract v0 — views, view containers, assembly, config, renderer

> 상태: 계약 v0.1 (views/containers 분리, EDN 전송, palette/picker 구현).

## 1. 용어

| 용어 | 정의 |
| --- | --- |
| **view container** | 레이아웃 영역. `:region`, `:layout`, `:size`, `:rules`를 정의하고 `items`/`toolbar` 슬롯을 제공한다. |
| **module** | `.edn` 정의 묶음 또는 `.clj*` 코드 단위. 코드 module은 부팅 시 view/container/command를 등록한다. |
| **view** | 컨테이너 안에 배치되는 UI 단위. `:type`, `:props`, config, `:when`, `:placements`를 갖는다. 재사용 가능. |
| **placement** | view를 container/slot에 놓는 선언. `{:container "ilhs" :slot :items :order 10}`. |
| **plugin** | DSH 번들 디렉터리. `plugin.edn`이 `:view-containers`와 `:views` 목록을 갖는다. |
| **overlay** | `:layout :overlay` 컨테이너. palette/picker 같은 modal view를 담는다. |
| **bhs** | 하단 Dock. `:layout :tabs`. |

## 2. 레이아웃

```text
plugins/qs-workbench/
  package.json
  cordis.patch.yml
  plugin.edn                    ; :view-containers [...], :views [...]
  view-containers/
    titlebar.edn  lhs.edn  ilhs.edn  main.edn
    rhs.edn       bhs.edn  statusbar.edn  overlay.edn
  views/
    page-name.edn  space-switcher.edn  save-button.edn ...
    explorer.edn   overview.edn        console.edn
    texteditor.edn
  modules/
    qs-command-palette.mod.cljc     ; code module: view + command + shortcut
    qs-input-prefixes.mod.cljc      ; / namespace prefix
    qs-page-picker.mod.cljc         ; picker view + picker/open
    qs-form.mod.cljc                ; command-form view
  index.js
```

## 3. view container 스키마

```clojure
{:qs/container 1
 :id "ilhs"
 :title "Primary sidebar"
 :region :ilhs                 ; titlebar/lhs/ilhs/rhs/main/bhs/statusbar/overlay
 :layout :column               ; row/column/fill/tabs/overlay
 :size {:width 280 :min-width 200 :max-width 420}
 :rules {:resizable true :scroll true}
 :slots {:items {:layout :column :align :stretch}
         :toolbar {:position :top :gap 4}}}
```

- `:slots`는 아이템/툴바의 **공통 컨테이닝 규칙**이다.
  - `:items {:layout :row|:column|:fill|:tabs|:overlay, :gap, :align}` — 컨테이너별 아이템 배치.
  - `:toolbar {:position :start|:end|:top|:bottom, :gap}` — 툴바의 상대 위치는 각 컨테이너가 정의한다.
  - titlebar/statusbar는 `:end`, 사이드바는 `:top`/`:bottom`, bhs는 탭 바 `:end`.
- view는 `:menus`와 `:keybindings`를 가질 수 있다. 메뉴는 command wrapper 목록이고, keybinding은 focus scope 안에서만 활성화된다. `:when`은 `!`, `&&`, `||`, `==`, `!=`, parentheses와 context key를 지원하는 문자열 subset이다.
- shortcut 해석은 `menu → view → container → app` focus scope stack을 따른다. context menu는 owner view bindings를 anchor target으로 위임한다.
- `:size`는 height/width와 min/max를 담는다. **레이아웃 수치는 테마가 아니라 컨테이너 EDN이 소유**한다.
- resizable 컨테이너는 클라이언트가 `size`의 min/max로 클램프한다. 조정값은 device/local 레이어(`localStorage: qs-layout`)에 저장.
- `:rules`: `:resizable`, `:scroll`, `:collapsed`, `:toolbar`, `:modal`, `:backdrop`, `:align`.

## 3.5 module (.clj*)

module은 `.edn`에 한정되지 않는다. `plugin.edn :modules`의 `.clj*` 파일은 부팅 시 로드되고, 코드가 view/container/command를 programmatic하게 등록한다.

```clojure
(contributions/register!
 {:qs/module 1 :id "my-module"
  :views [{:qs/view 1 ... :placements [...]}]})

(commands/register! {...})
```

- `qs.contributions/register!` — view/container manifest. `:devices`를 추가로 기여할 수 있다(예: `@qs/mobile`의 `{:mobile {...}}`).
- `qs.commands/register!` — command + shortcut + handler.
- module 코드는 `*.mod.cljc` convention을 쓴다. core source는 `.cljc`/`.cljs`; `.clj`는 JVM 전용이라 현재 로드 대상이 아니다.
- command palette/picker/input-prefix module이 각자의 view/command/prefix를 직접 등록한다. module 파일은 `*.mod.cljc`이고 `:qs/module 1`, `:id`, `:version`, `:api`를 포함한다.

## 4. view 스키마

```clojure
{:qs/view 1
 :id "explorer"
 :title "Explorer"
 :type :explorer/tree
 :config {:properties
          {:show-empty-folders {:type :boolean :default true}}}
 :when [:config :show]          ; 선택
 :props {:placeholder "..."}    ; 선택
 :placements [{:container "ilhs" :slot :items :order 10}]}
```

- `:placements`는 1개 이상. `:slot`은 `:items` 또는 `:toolbar`.
- `:props`는 조립 시 item에 병합된다. `:props {:title "Save" :command [:command :editor/save]}`.
- overlay를 여는 동작은 view `:activation`이 아니라 **command effect**(`:overlay/open`)가 담당한다.
- 검증: 필수 필드, placement 슬롯, container 참조, config 스키마. 실패는 `:diagnostics`로 보고하고 나머지는 계속 조립한다.
- view는 여러 컨테이너에 배치될 수 있다.

## 5. 렌더러 타입 (v0 카탈로그)

| 영역 | 타입 |
| --- | --- |
| titlebar | `:titlebar/page-name`, `:titlebar/space-switcher` |
| ilhs | `:explorer/tree` |
| bhs | `:view/overview`, `:view/console` |
| statusbar | `:statusbar/space`, `:statusbar/save-state` |
| main | `:view/texteditor` |
| overlay | `:palette/command`, `:picker/page` |
| common | `:ui/button`, `:ui/icon-button`, `:ui/menu`, `:ui/input` |

- 미지의 `:type`은 `<qs-unknown>` placeholder + 경고. 앱은 죽지 않는다.
- `:type`은 렌더러 레지스트리 키이며 view EDN은 JS를 참조하지 않는다.

## 6. config

### 선언

view/container의 `:config :properties`. 현재 스키마는 `explorer/show-empty-folders`, `space-switcher/show`, `texteditor/wrapping`.

```clojure
:config
{:properties
 {:show-empty-folders {:type :boolean :default true}
  :show {:type :boolean :default true}}}
```

- config 키는 view id 또는 container id. 예: `space-switcher/show`, `explorer/show-empty-folders`.

### 레이어 (낮음 → 높음)

`view/container 기본값 → server.edn → space.edn → users.edn → 기기/로컬(localStorage) → 실행 시`

| 레이어 | 위치 |
| --- | --- |
| 정의 기본값 | view/container `:config :properties :default` |
| server | `<root>/server.edn` |
| space | `<space>/space.edn` |
| user | `<root>/users.edn` |
| 기기/로컬 | `localStorage` (레이아웃 `qs-layout`, 테마 `qs-theme`) |
| 실행 시 | URL·세션 |

- 병합(현재 구현): 맵 깊은 병합, 스칼라 교체, 벡터 기본 교체(`:merge :append/:prepend/:deep`). `nil`/`[:delete]` 삭제와 타입 검증은 아직 미구현이며 후속 과제다.
- 서버가 기본값~user를 조립하고, 클라이언트가 기기/로컬·실행 오버레이를 적용한다.
- provenance: `<definition-id>/<prop>` → layer.

## 7. `/api/workbench`

- 요청: `GET /api/workbench?space=<name>`
- 응답: **EDN** (`application/edn`), 클라이언트는 `edn-data`로 파싱 (`keywordAs: 'string'`).

```clojure
{:qs/workbench 1
 :space "docs"
 :api 1
 :config {:explorer {:show-empty-folders true}
          :space-switcher {:show true}}
 :provenance {:config {"space-switcher/show" "server"}}
 :devices {:mobile {:breakpoint 768
                    :hide-containers ["lhs" "ilhs" "bhs" "rhs"]
                    :drawer {:containers ["lhs" "ilhs"] :right-containers ["rhs"] :width "100%"}}}
 :commands [{:id "palette/open" :title "Command palette" :category "View" :key "Ctrl-/"}
            {:id "editor/save" :title "Save page" :category "Editor" :key "Mod-S"}]
 :views {"command-palette" {:id "command-palette" :title "Command palette"
                            :type :palette/command}}
 :containers
 {"titlebar" {:id "titlebar" :region :titlebar :layout :row
              :size {:height 48} :rules {:toolbar true}
              :items [{:id "page-name" :type :titlebar/page-name
                       :source "page-name" :order 10}]
              :toolbar [...]}
  "ilhs" {:id "ilhs" :region :ilhs :layout :column
          :size {:width 280 :min-width 200 :max-width 420}
          :rules {:resizable true :scroll true}
          :items [{:id "explorer" :type :explorer/tree :source "explorer" :order 10}]
          :toolbar []}
  "overlay" {:id "overlay" :region :overlay :layout :overlay
             :size {:width 640 :max-width 720 :max-height 480}
             :rules {:modal true :backdrop true :align :top}
             :items [...] :toolbar []}}}
```

- `:views`는 view 정의 맵, `:commands`는 command registry 메타데이터(id/title/category/key/icon).
- `:containers`는 해석된 컨테이너. items는 view + props 병합본이며 `:source`가 view id.
- `:diagnostics`는 로더/조립 문제.

## 8. palette / picker / overlay

- overlay 컨테이너: `width 640`, `max-width 720`, `max-height 480`, `:modal true`, `:backdrop true`.
- 명령 팔레트: `:palette/command`, registry 명령 목록(`workbench.commands`)을 표시. `Ctrl-/`.
- 페이지 피커: `:picker/page`, `Mod-K`.
- 키보드: ↑↓ 이동, Enter 실행/열기, Esc 닫기. 배경 클릭 닫기.
- 동작은 모두 command 호출이다. 클라이언트는 `POST /api/commands`로 실행하고 effect를 적용한다.
- view/container 정의가 늘어나는 대신 클라이언트는 레이아웃 모드(`row/column/fill/tabs/overlay`)만 이해한다.

## 9. Command registry

```clojure
(ns my.plugin
  (:require [qs.commands :as commands]))

(commands/register!
 {:id "hello/say" :title "Hello" :category "hello" :scope "global" :key "Ctrl-Alt-H"
  :handler (fn [ctx args] {:effects [{:effect "notify" :message "hello"}]})})
```

- `qs.commands`는 CLJC. `register!`/`unregister!`/`all`/`metadata`/`execute!`. ID는 namespace/action 문법을 강제한다.
- `POST /api/commands` body: `{id, args, context, requestId}`. `context`는 `{space, path, text}`.
- 응답: `{:ok true :id ... :effects [...]}` 또는 `{:ok false :error ... :cancelled ...}`.
- command metadata: `:context`(필요한 client context 키), `:scope`(shortcut 범위), `:palette`, `:cancelable`.
- `requestId`가 있으면 `commands/begin!`이 취소 토큰을 만들고 `(:token ctx)`로 전달한다.
- `POST /api/commands/cancel {requestId}`로 진행 중 command를 cooperative cancel한다.
- history: `context.push`가 false면 `history/replace`, true면 `history/push`. bootstrap/popstate는 replace.
- save: `save/applied` effect에 `space`/`path`/`text`/`savedAt`을 실어 현재 상태와 일치할 때만 적용한다. 현재 페이지가 없으면 no-op.
- effect 종류: `store/patch`, `overlay/open`, `overlay/close`, `history/push`, `view/toggle`, `theme/toggle`, `notify`.
- **취소**: `qs.cancellation`의 `CancellationToken`/`CancellationTokenSource`. handler는 `throw-if-cancelled!`/`on-cancel!`로 협력한다. 클라이언트는 새 command·Esc 시 이전 요청을 abort + cancel하고, 취소된 결과의 effect는 적용하지 않는다.
- 코어 명령: `navigation/switch-space`, `navigation/open-page`, `editor/save`, `palette/open`, `picker/open`, `overlay/close`, `view:toggle-left-sidebar`, `view:toggle-right-sidebar`, `view:toggle-panel`, `view:toggle-theme`. `:palette false`는 팔레트에서 숨긴다.
- `view:toggle-*`는 `view/toggle` effect(`target: left|right|panel`)를 낸다. 데스크톱에서는 sidebar/panel 상태, 모바일에서는 drawer를 토글한다.
- 클라이언트는 명령별 분기 없이 effect만 적용한다. 편집기/워크벤치 동작은 command 호출로 통일.

## 10. :when (v0)

```clojure
[:and ...] [:or ...] [:not ...]
[:config :show] [:dirty?] [:space "docs"] [:path-prefix "Journal/"] [:role :admin]
```

- v0는 서버 조립 시 평가. `:dirty?` 같은 클라이언트 상태는 아직 미지원(Save 버튼은 항상 표시).

## 11. qd / 구현 상태

- `qd plugin check <dir>`: plugin.edn의 views/containers/modules 목록과 각 정의 파일 검증.
- `qd module check <file>`: view/container/module 단일 파일 검증.
- 구현: 로더(`qs.modules`), 조립(`qs.workbench`), `/api/workbench`, Lit 렌더러, explorer, resize, palette/picker.
- command registry: `plugins/qs-workbench/src/qs/commands.cljc`, UI 명령 `.../commands/ui.cljc`(CLJC), navigation/editor 명령 `.../commands/builtin.cljs`, `POST /api/commands`, client effect applier.
- code module: `plugins/qs-workbench/modules/qs-command-palette.mod.cljc` (view/placement + `palette/open` 자체 등록), `plugins/qs-workbench/modules/qs-form.mod.cljc` (command form view), `qs.contributions`.
- cancellation: `qs.cancellation` + `POST /api/commands/cancel` + client abort. `just smoke`가 overlay flow를 검증.
- `plugins/hello`는 legacy `:modules` 예제로 유지.
- `qd new` 템플릿은 아직 이전 레이아웃(후속).

## 열린 질문

1. user 레이어의 사용자 식별(현재 단일 사용자 가정).
2. `:when`의 클라이언트 상태 지원 시점.
3. `:api` 버전 정책과 컨테이너/view 버전 필드.
4. view 재사용/상속(`:extends`)과 container별 props override 규칙.
5. container config(예: `ilhs/width`)의 서버 override 허용 여부.
