---
author: deepseek
---
# Extension model

VS Code 확장 API의 세 기둥을 참조하되, 선언 형식을 JSON에서 EDN으로 옮긴다.

1. **activation events** — 언제 플러그인을 깨울 것인가
2. **contribution points** — 무엇을 어디에 기여하는가
3. **API namespaces** — 어떤 함수를 호출하는가

`package.json`에는 DSH가 요구하는 최소 메타(이름, 버전, exports, `dsh.bundle.patch`, 의존성)만 둔다. 그 밖의 모든 선언은 `plugin.edn`에 둔다. **이것이 "JSON 중심 → EDN 중심" 이동의 핵심이다.**

## 매니페스트: `plugin.edn`

```clojure
{:id "hello"
 :title "Hello"
 :version "0.1.0"
 :api 1                              ; qs 플러그인 API 버전
 :description "Example feature plugin."
 :entry "qs-plugin.hello"            ; 로드할 ns
 :source "src/qs_plugin/hello.cljs"

 :activation
 {:events [{:type :on-command :command "hello/say"}]}

 :contributes
 {:commands [{:id "hello/say"
              :title "Hello: 인사하기"
              :category "hello"}]
  :keybindings [{:command "hello/say" :key "Ctrl-Alt-H" :when "space"}]
  :menus [{:id "page/context" :command "hello/say" :group "hello"}]
  :configuration {:properties [{:key "hello.format" :type :string :default "plain"}]}}

 :capabilities #{:spaces/read :storage/kv :log/append}}
```

`capabilities`는 플러그인이 요구하는 권한이다. 코어는 설치·활성화 시 이 집합을 검사하고, 이후 API 호출에서 강제한다(설계 예정).

## 플러그인 티어 (초안)

| 티어 | 의미 | 배포/활성화 |
| --- | --- | --- |
| T0 builtin | 코어 런타임 (커맨드 버스, spaces API) | qs 패키지 내부, 항상 |
| T1 builtin pre-activated | 에디터·워크벤치 등 권장 세트 | qs 저장소의 별도 번들, 기본 켜짐 |
| T2 official optional | 공식 선택 플러그인 | 공식 레지스트리, 기본 꺼짐 |
| T3 official latent | 실험/특수 배포 | 공식이지만 기본 미노출 |
| T4 community/personal | 개인·커뮤니티 배포 | npm/GitHub tag |

상세와 설치 메커니즘은 [ecosystem draft](_agent/draft-ecosystem.md)를 따른다.

## 활성화 이벤트

| qs 이벤트 | VS Code 대응 | 트리거 |
| --- | --- | --- |
| `:on-startup` | `onStartupFinished` | 서버 부팅 |
| `:on-command` | `onCommand` | 해당 command 첫 실행 |
| `:on-space-open` | `onLanguage` | space가 열릴 때 |
| `:on-page-open` | `onLanguage` | page가 열릴 때 |
| `:on-view` | `onView` | 특정 surface가 보일 때 |
| `:on-event` | `onDebug…` | 특정 로그 이벤트 타입 수신 시 |
| `:on-interval` | (없음) | 주기 실행(저빈도) |

lazy activation이 기본이다. `:on-startup`은 최소한만 쓴다.

## 기여 지점

| qs | 내용 | VS Code 유사 |
| --- | --- | --- |
| `:commands` | 명령 정의(제목, 카테고리, 인자 스키마) | `contributes.commands` |
| `:keybindings` | 키 → 명령 | `contributes.keybindings` |
| `:menus` | 컨텍스트 메뉴 항목 | `contributes.menus` |
| `:views` | 워크벤치 패널/트리. `:slots`로 items/toolbar 배치 | `contributes.views` |
| `:devices` | 기기별 레이아웃 override (drawer/hide) | `contributes.views` 유사 |
| `:surfaces` | 4개 평면(아래 [UX](ux.md))에 붙는 화면 | `contributes.views` |
| `:pages` | 특수 페이지 뷰(예: workbench overview) | custom editor |
| `:widgets` | 인라인 위젯/블록 | — |
| `:templates` | 캡처·저널 템플릿 | `contributes.snippets` 유사 |
| `:configuration` | space/플러그인 설정 스키마 | `contributes.configuration` |
| `:triggers` | 인라인 트리거 문자 확장 | — |

## View menus and context keybindings

A view may declare menus and context-only keybindings:

```clojure
{:menus [{:id "explorer/page"
          :when "explorer.target.kind == 'page'"
          :items [{:command "navigation/open-page"}
                  {:separator true}
                  {:command "file:rename"}
                  {:command "file:delete" :danger true}]}]
 :keybindings [{:key "r" :command "file:rename"
                :when "explorer.target.kind == 'page' || explorer.target.kind == 'folder'"}]}
```

`when` supports `!`, `&&`, `||`, `==`, `!=`, parentheses, strings, booleans and
context keys such as `view.explorer.visible`, `focusedView`,
`explorer.target.kind`, `menu.open`. A view's bindings are active only while
that view (or its owned menu) is in the focus scope stack.

Commands may declare `:icon "file-plus"` (Lucide name or kebab alias), `:args`
field descriptors and `:form`. Menus, toolbar buttons and explorer rows render
through the same Lucide helper.

```clojure
:args {:space {:type :string :source :context :hidden true :required true}
       :name  {:type :string :label "Name" :widget :text :required true}}
:form {:title "New file" :submit "Create"}
```

Required args are collected by the invocation gateway. Explorer supplies
context and inline name; palette uses the `qs-form.mod` schema form. File
mutations live in the `file:` namespace; explorer is a consumer.
Every context menu automatically gets `Inspect (Q)` →
`developer:open-browser-devtools` and `Inspect Quicksilver (Shift+Q)` →
`developer:toggle-devtools`. The browser DevTools attempt may fail; the
Quicksilver inspector is always available.

## API 네임스페이스 (목표)

Clojure 네임스페이스로 노출한다. 인자는 EDN 데이터, 반환은 EDN 또는 `Promise`/`future`.

| ns | 역할 | 지금 상태 |
| --- | --- | --- |
| `qs.spaces` | space 목록·경로·page 읽기 | 읽기 구현 |
| `qs.pages` | page 목록·frontmatter·본문 | 읽기 구현 |
| `qs.log` | `append!`·`fold`·질의 | 설계 |
| `qs.commands` | `register!`·`execute!` | 구현 |
| `qs.contributions` | view/container programmatic 등록 | 구현 |
| `qs.cancellation` | `CancellationToken`/`CancellationTokenSource` | 구현 |
| `qs.views` | surface/view 등록 | 설계 |
| `qs.workbench` | 패널, 상태바, 개요 | 설계 |
| `qs.storage` | 전역/space/플러그인 스코프 KV | 설계 |
| `qs.window` | 알림, quick pick, input | 설계 |
| `qs.progress` | 진행 표시 | 설계 |
| `qs.events` | 로그/수명주기 이벤트 구독 | 설계 |
| `qs.disposables` | 해제 스택 | 설계 |

## Code modules (.mod.cljc)

용어는 [terminology.md](terminology.md)를 따른다. core source와 module을 구분한다.

module은 `.edn`에 한정되지 않는다. `plugin.edn :modules`에 `.clj*` 파일을 넣으면 부팅 시 로드되고, 코드가 자기 manifest(views/containers)와 command를 직접 등록한다.

```clojure
(ns my-plugin.modules.my-view
  (:require [qs.contributions :as contributions]
            [qs.commands :as commands]))

(contributions/register!
 {:qs/module 1
  :id "my-view"
  :title "My view"
  :version "0.1.0"
  :api 1
  :views [{:qs/view 1 :id "my-view" :title "My view" :type :view/console
           :placements [{:container "bhs" :slot :items :order 50}]}]})

(commands/register!
 {:id "my/open" :title "Open my view" :category "View" :key "Mod-Shift-M"
  :handler (fn [_ _] {:effects [{:effect "overlay/open" :view "my-view"}]})})
```

- `qs-workbench/modules/qs-command-palette.mod.cljc`, `qs-page-picker.mod.cljc`, `qs-input-prefixes.mod.cljc`가 이 방식의 사례다. 각 module은 자기 view/command/prefix를 자기 manifest와 함께 등록한다.
- 코드 module 파일은 `*.mod.cljc` 규칙을 쓰고, `plugins/qs-workbench/src/qs`는 core source다. package/plugin/module/view/EDN 용어는 `docs/terminology.md`를 따른다.
- input prefix는 module의 `:input-prefixes`로 선언한다. `qs-workbench/modules/qs-input-prefixes.mod.cljc`가 `/` namespace prefix를 제공하고, 공통 client 해석기는 `client/src/input-prefix.js`에 있다.
- overlay 컨테이너 스키마는 별도 EDN(`view-containers/overlay.edn`)으로 유지한다.
- **module 파일은 `*.mod.cljc`**: 이 서버는 nbb(ClojureScript)에서 실행된다. core source는 `.cljc`/`.cljs`를 쓸 수 있지만, module convention은 `.mod.cljc`다. `.clj`는 JVM 전용이라 이 런타임에서 로드되지 않는다.
- host plugin activation(설치된 플러그인의 `activate` 호출)은 후속이며, 현재 `plugins/`의 module 파일은 부팅 시 로드된다.

## Command registry (구현)

명령은 `qs.commands`(CLJC)에 **프로그래밍 방식으로** 등록한다. 핸들러는 서버에서 실행되고, 클라이언트가 effect를 적용한다.

```clojure
(ns my.plugin
  (:require [qs.cancellation :as cancellation]
            [qs.commands :as commands]))

(commands/register!
 {:id "hello/say"
  :title "Hello: 인사하기"
  :category "hello"
  :scope "global"
  :key "Ctrl-Alt-H"
  :cancelable true
  :handler (fn [ctx _args]
             (when-let [token (:token ctx)]
               (cancellation/throw-if-cancelled! token))
             {:effects [{:effect "notify" :message "hello"}]})})
```

- 등록: `register!` / `unregister!` / `all` / `metadata` / `execute!`. ID는 네임스페이스 문법(`editor/save`)을 강제한다. `:palette false`는 내부 명령을 팔레트에서 숨긴다.
- 코어 명령: `navigation/switch-space`, `navigation/open-page`, `editor/save`, `palette/open`, `picker/open`, `overlay/close`, `view:toggle-left-sidebar`, `view:toggle-right-sidebar`, `view:toggle-panel`, `view:toggle-theme`.
- 클라이언트는 `POST /api/commands`로 실행을 요청하고 effect를 적용한다.
- effect: `store/patch`, `overlay/open`, `overlay/close`, `history/push`, `view/toggle`, `theme/toggle`, `notify`.
- 편집기·워크벤치 동작(저장, 페이지 열기, space 전환, 팔레트/피커, 테마, Dock)은 모두 이 호출을 거친다.
- host plugin activation(CLJC 로드 후 `activate`)은 후속. 등록 API는 이미 공개되어 있다.

## 생명주기와 취소

- `activate`/`deactivate` (JS 엔트리에서 cljs ns 로드 후 호출).
- 모든 등록은 `Disposable`을 돌려주고, 플러그인 해제 시 역순으로 정리한다.
- **취소 토큰**: `qs.cancellation`의 `CancellationToken`/`CancellationTokenSource`. VS Code처럼 협력적 취소이며 강제 종료가 아니다.
  - command handler는 `(:token ctx)`를 확인하고 `throw-if-cancelled!`/`on-cancel!`을 사용한다.
  - 클라이언트는 새 command 실행·Esc·다른 페이지 열기 시 이전 요청을 abort하고 `POST /api/commands/cancel {requestId}`를 보낸다.
  - effect는 취소된 요청에서 적용하지 않는다.
- **원자적 커밋**: 파일/로그 변경은 임시 파일 + rename, 또는 단일 append로 커밋한다. 부분 상태를 남기지 않는다.

## VS Code ↔ qs 매핑

| VS Code | qs |
| --- | --- |
| `package.json` `contributes` | `plugin.edn` `:contributes` |
| `activationEvents` | `:activation {:events [...]}` |
| `extensionDependencies` | `:requires` + `:api` 버전 |
| `vscode.commands.executeCommand` | `qs.commands/execute!` |
| `workspaceState` / `globalState` | `qs.storage` 스코프 |
| `storageUri` / `globalStorageUri` | `qs.storage/dir` |
| `CancellationTokenSource` | `qs.cancellation/source` |
| `Disposable` | `qs.disposables/dispose!` |
| `vscode.window.showInformationMessage` | `qs.window/notify!` |
| `vscode.window.showQuickPick` | `qs.window/pick!` |

## 효과 경계

효과가 필요한 API(파일, HTTP, 프로세스, 서드파티)는 JS/TS 어댑터가 구현하고, Clojure API는 그 위의 데이터 인터페이스만 노출한다. 예: 마크다운 렌더링은 `render.mjs`(markdown-it)가 하고, Clojure는 `globalThis.__QS_RENDER__`를 통해 문자열만 받는다. 경계 원칙은 [Drafting: effect boundary](_agent/draft-effect-boundary.md)에 정리했다.

## 에디터 계약과 도구

- **계약·엔진·기능 패키지 분리**: `@qs/editor`(계약), `@qs/codemirror`(엔진 라이브러리), `@qs/texteditor`(T1 기능). 상세 [naming draft](_agent/draft-naming.md).
- **의존성**: 라이브러리·계약·플러그인 요구·서비스 주입의 4종. `plugin.edn` `:requires`로 선언하고 설치 시 검증. 상세 [dependency draft](_agent/draft-plugin-dependencies.md).
- **경로 해석기**: space별 `:resolvers` 선언. 상세 [resolver draft](_agent/draft-resolvers.md).
- **도구**: `qs dev new/check/list` 구현, `run/test/build/pack` 예정. 템플릿 점진 유형화. 상세 [tooling draft](_agent/draft-tooling.md).

## 미결

- API 버전 협상과 capability 강제 시점
- 플러그인 샌드박스(별도 프로세스 vs 동일 SCI 런타임)
- 클라이언트 하프가 있는 플러그인의 배포 단위(별도 패키지)

## **confirmed by human**

레이어: module 기본값 → plugin → 서버 → space → 사용자 → 기기/로컬 → 실행 시 override. (module = 단일 `<name>.edn`, plugin = DSH 번들 디렉터리)

병합(현재 구현): 맵은 깊은 병합, 스칼라는 교체, 벡터는 기본 교체 `:merge` 지원. `nil`/`[:delete]` 삭제와 타입/스키마 검증은 후속.

조립 override: :enabled, :hide, :order, :region 이동, :view/type 치환을 데이터로 선언.
추적 가능성: qd config show --explain과 조립 결과의 :source로 "왜 이렇게 보이는지"를 남깁니다. config 변경은 재조립만 유발합니다.