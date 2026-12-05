---
author: deepseek
---
# Contract v0 — module, assembly, config, renderer

> 상태: 계약 v0 (EDN 전송 확정, 로더·config·`/api/workbench` 구현 시작).

## 1. 용어

| 용어 | 정의 |
| --- | --- |
| **module** | `<name>.edn` 단일 파일. 저작·검증 단위. `qd module check <file>`이 단독으로 통과해야 한다 |
| **plugin** | DSH 번들 디렉터리. 설치·활성화 단위. `package.json` + `cordis.patch.yml` + `plugin.edn` + `modules/` |
| **workbench** | 전체 UI. view container의 집합 |
| **view container** | `:titlebar`, `:lhs`, `:ilhs`, `:rhs`, `:bhs`, `:statusbar`. `items` + `toolbar`를 갖는다 |
| **main** | 중앙 편집 영역(`:main`). view container는 아니지만 module이 `:view/texteditor`를 기여하는 자리 |
| **layout** | `:workbench/layout` 기여. region별 수치(height/width/min/max/collapsed)를 소유 |
| **bhs** | 하단 패널/composite. 문서에서 "bhs(Dock)"로 병기 |

## 2. 레이아웃

```text
plugins/qs-workbench/          # plugin
  package.json                 # DSH 메타 (qd 생성 가능)
  cordis.patch.yml             # plugin host 로더 행 (qd 생성 가능)
  plugin.edn                   # modules 목록, 기본 config, host
  modules/*.edn                # module
  host.cljs                    # 선택
```

## 3. module 스키마

```clojure
{:qs/module 1
 :id "titlebar"                ; 필수, kebab-case, plugin 내 유일
 :title "Title bar"            ; 필수
 :version "0.1.0"              ; 필수
 :api 1                        ; 필수, qs API 버전
 :description "..."            ; 권장
 :activation {:events [{:on :startup}]}
 :config {:properties {...}}   ; §6
 :contributes {...}            ; §4
 :requires [...]               ; dependency 초안의 4종
 :host {:ns "..." :source "..."} ; 선택
}
```

- 검증: 필수 필드, id 형식, `:type`/`:command` 참조 해석, config 스키마, `:api` 호환.
- `:when` 문법은 §5.

## 4. 기여 스키마

### view container

```clojure
:contributes
{:view/containers
 [{:region :titlebar
   :order 10
   :items [{:id "page-name" :type :titlebar/page-name :order 10}
           {:id "space-switcher" :type :titlebar/space-switcher
            :when [:config :show-space-switcher]}]
   :toolbar [{:type :ui/button :id :save :title "Save"
              :command [:command :page/save] :when [:dirty?]}]}]}
```

- `:region` 필수. `:items`/`:toolbar`는 선택.
- item: `:id`, `:type`, `:order`, `:priority`, `:when`, `:config`, 선택적 `:toolbar`.
- toolbar item: `:type`(`:ui/button`, `:ui/icon-button`, `:ui/menu`), `:command`, `:when`.

### commands / keybindings / menus

```clojure
:commands [{:id :page/save :title "Save page" :scope :editor
            :args {:path :string}}]
:keybindings [{:key "mod+s" :command [:command :page/save] :scope :editor}]
:menus [{:context :page/list :command [:command :page/open] :group "navigation"}]
```

### 렌더러 타입 (v0 카탈로그)

| 영역 | 타입 |
| --- | --- |
| titlebar | `:titlebar/page-name`, `:titlebar/space-switcher` |
| lhs | (activity bar placeholder) |
| ilhs | `:explorer/tree` |
| rhs | `:rhs/aux` |
| bhs | `:bhs/tabs`, `:view/overview`, `:view/data`, `:view/console` |
| statusbar | `:statusbar/space`, `:statusbar/save-state` |
| main | `:view/texteditor` |
| common | `:ui/button`, `:ui/icon-button`, `:ui/menu`, `:ui/dialog`, `:ui/tabs`, `:ui/tooltip`, `:ui/input` |
| flow | `:palette/command`, `:picker/page`, `:notifications/list`, `:menu/context`, `:webview/embed` |

- 이 표는 **코어 렌더러가 제공하는 타입**이다. module은 이 타입만 참조한다.
- 미지의 타입: placeholder + 경고(앱은 죽지 않는다).

## 5. `:when` (v0)

```clojure
[:and ...] [:or ...] [:not ...]
[:config :show-save-state]      ; effective config 값
[:dirty?] [:space "docs"] [:path-prefix "Journal/"]
[:role :admin]
```

- v0는 위 형태만. 세션/로그 기반 조건은 이후.

## 6. config

### 선언

```clojure
:config
{:properties
 {:show-space-switcher {:type :boolean :default true :scope :ui}
  :tabs {:type :vector :default [:overview :data :console]
         :merge :replace}}
}
```

- 속성: `:type`(`:boolean :string :number :vector :map :keyword`), `:default`, `:scope`(`:ui :editor :space :user`), `:merge`(`:replace :append :prepend :deep`).

### 레이어 (낮음 → 높음, 확정)

`module 기본값 → plugin → server → space → user → 기기/로컬 → 실행 시`

| 레이어 | 위치 |
| --- | --- |
| module/plugin | module `:config`, `plugin.edn :config` |
| server | `<root>/server.edn` |
| space | `<space>/space.edn` |
| user | `<root>/users.edn` |
| 기기/로컬 | 클라이언트 `localStorage` (서버 미전송) |
| 실행 시 | URL 파라미터·세션 오버레이 |

- 병합(확정): 맵 깊은 병합, 스칼라 교체, 벡터 기본 교체(`:merge` 명시), `nil`/`[:delete]` 제거. 스키마 위반은 그 레이어에서 거부.
- **서버가 module~user를 조립**하고, **클라이언트가 기기/로컬·실행 오버레이**를 적용한다.
- `:source` provenance를 조립 결과에 남긴다. `qd config show --explain` 동일 정보.

## 7. `/api/workbench`

- 요청: `GET /api/workbench?space=<name>`
- 응답: **EDN 텍스트** (`content-type: application/edn`).
- 클라이언트는 `edn-data` 1.2.3 `parseEDNString(text, { mapAs: 'object', keywordAs: 'string' })`으로 파싱한다.
  - payload는 JSON 호환 형태로 제한한다: 맵은 키워드 키, 값은 스칼라/벡터/맵. 셋·리스트·심볼 금지.
  - 키워드와 문자열이 모두 문자열이 되는 경계 손실을 수용한다(타입/레지스트리 값은 문자열로 비교).

```clojure
{:qs/workbench 1
 :space "docs"
 :api 1
 :config {...}
 :provenance {:config {"titlebar/show-save-state" "user"}
              :items {"titlebar/save" "module:titlebar"}}
 :regions
 {:titlebar {:items [...] :toolbar [...]}
  :lhs {...} :ilhs {...} :rhs {...}
  :bhs {:items [...]}
  :statusbar {:items [...]}}}
```

## 8. 렌더러 (Lit + Zag)

- **light DOM** 셸(`createRenderRoot() { return this }`), 전역 `app.css`(Tailwind 4 + daisyUI 5).
- 루트 `<qs-workbench>`: store, `@lit/context`, command bus.
- `<qs-region region="…">`가 item/toolbar를 순서대로 렌더. `:type` → custom element 레지스트리.
- props는 Lit reactive property, 액션은 `qs-command` CustomEvent(`bubbles`, `composed`).
- Zag vanilla: `VanillaMachine` + `normalizeProps` + `spreadProps`; `zagProps` directive로 재사용. `connectedCallback`/`disconnectedCallback`에서 start/stop.
- CM6는 `<qs-texteditor>` 내부에서 직접 소유.
- 미지 타입은 `<qs-unknown>` + 콘솔 경고.

## 9. qd

`qd module new/check/list/test`, `qd plugin new/add/build/check`, `qd config show --explain`, `qd dev`.

- `qd module check`는 plugin 없이 단일 파일로 통과해야 한다.

## 10. 마이그레이션 체크리스트

1. module/plugin 로더·검증 (CLJS)
2. config resolver + provenance
3. `/api/workbench`
4. Lit 셸 + 첫 타입(`:titlebar/*`, `:bhs/*`, `:statusbar/*`, `:view/texteditor`)
5. 현재 React workbench와 동등성 확인 → `client/` 교체
6. React/Radix/Preact 의존성 제거, `first-picture` 태그

## 구현 상태 (2026-12-06)

- module/plugin 로더·검증: `server/qs/modules.cljs`
- config resolver + provenance: `server/qs/workbench.cljs`
- `/api/workbench` EDN 응답: 구현됨 (space 없으면 404)
- 첫 module: `plugins/qs-workbench/modules/*.edn` (titlebar, bhs-overview, bhs-console, statusbar, texteditor)
- `plugins/hello`도 plugin/module 모델로 이전
- Lit 렌더러: 첫 슬라이스 구현 (titlebar, explorer, bhs tabs, statusbar, texteditor)
- explorer: `GET /api/spaces/:name/tree` (folders + pages), `show-empty-folders` module config (default true)
- region resize: ilhs/bhs 드래그·키보드, layout min/max 클램프, device/local `localStorage` 저장
- layout module: `:contributes :workbench/layout` + `:layout` payload
- React/Radix/Preact 의존성 제거, `client/`는 Lit으로 교체 (`first-picture` 태그 보존)

## 열린 질문

1. ~~EDN over wire vs JSON transport~~ → **EDN 확정**. 클라이언트는 `edn-data`로 파싱한다.
2. user 레이어의 사용자 식별(현재 단일 사용자 가정).
3. `:when` 확장 시점. v0는 서버 조립 시 평가하므로 `:dirty?` 같은 클라이언트 상태는 항목을 제거한다(현재 Save 버튼은 `:when` 없이 항상 표시).
4. module/plugin `:api` 버전 정책과 호환성 검사 위치.
5. `:type` 이름의 네임스페이스(`region`/`view`/`ui`/...)와 렌더러 등록 방식.
