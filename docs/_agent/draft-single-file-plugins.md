---
author: deepseek
---

> 업데이트(2026-12-06): UI 정의는 `views/`와 `view-containers/`로 분리되었고, module은 이제 `.edn`뿐 아니라 `.cljc`/`.cljs` code module도 될 수 있다(부팅 시 programmatic 등록). 현재 계약은 `contract-module-v0.md`를 따른다.

# Drafting: 단일 파일 EDN module

> 상태: 논의용 초안. **plugin = DSH 번들 디렉터리(설치·활성화 단위), module = `<name>.edn` 단일 파일(저작·검증 단위)** 로 용어를 고정한다.

## 명제

- **module = `<module-name>.edn` 한 파일.** 자기완결적이고, qd의 검증·실행·문서 기능을 그 자체로 받는 단위.
- **plugin = DSH 번들 디렉터리.** `package.json` + `cordis.patch.yml` + `plugin.edn`(구성) + `modules/*.edn` (+ 선택적 host 코드).
- Emacs의 "패키지가 단일 `.el` 파일일 수 있다" 철학을 module에 적용한다. `provide`/`require` 대신 `:id`/`:requires`, `defcustom` 대신 `:config`, `add-hook` 대신 `:hooks`, `define-key` 대신 `:keybindings`.

## 레이아웃 (안)

```text
plugins/qs-workbench/          # plugin (DSH bundle)
  package.json                 # DSH 최소 메타 (qd가 생성 가능)
  cordis.patch.yml             # plugin host 로더 행 하나 (qd가 생성 가능)
  plugin.edn                   # plugin 구성: modules 목록, 기본 config, host
  modules/
    titlebar.edn               # module
    lhs-tree.edn               # module
    ilhs-outline.edn
    rhs-aux.edn
    bhs-overview.edn
    bhs-console.edn
    statusbar.edn
    palette.edn
    picker.edn
    notifications.edn
    context-menu.edn
    texteditor.edn
  host.cljs                    # 선택: :host가 참조하는 코드
```

- module은 위치에 독립적이다. `qd module check path/to/foo.edn`은 plugin 없이도 동작해야 한다.
- plugin은 "여러 module을 DSH에 설치·활성화하는 단위"다. 저작 단위(module)와 설치 단위(plugin)를 분리한다.
- `plugin.edn`이 정본이고 `package.json`/`cordis.patch.yml`은 생성물로 두는 안을 우선 검토한다.

## module 스키마 (초안)

```clojure
{:qs/module 1
 :id "titlebar"
 :title "Title bar"
 :version "0.1.0"
 :api 1
 :description "상단 바: space 전환, 현재 페이지, 주요 액션."

 :activation {:events [{:on :startup}]}

 :config
 {:properties
  {:show-space-switcher {:type :boolean :default true}
   :show-save-state     {:type :boolean :default true}}}

 :contributes
 {:view/containers
  [{:region :titlebar
    :items
    [{:type :titlebar/page-name}
     {:type :titlebar/space-switcher
      :when [:config :show-space-switcher]}]
    :toolbar
    [{:type :button :id :save :title "Save"
      :command [:command :editor/save]
      :when [:dirty?]}]}]

  :commands [{:id :editor/save :title "Save page" :scope :editor}]
  :keybindings [{:key "mod+s" :command [:command :editor/save] :scope :editor}]}

 ;; 선택: host 코드가 필요할 때만
 :host {:ns "qs-plugin.titlebar" :source "host/titlebar.cljs"}}
```

- 필수: `:qs/module`, `:id`, `:title`, `:version`, `:api`. 나머지는 선택.
- UI 기여는 선언만 한다. `:type`은 코어 렌더러 레지스트리의 키다. module 저자는 Lit/JS를 쓰지 않는다.
- `:host`가 없으면 순수 선언형 module(현재 대부분의 UI 조각). 있으면 Host 로직이 EDN을 보강한다.
- `:requires`/`:capabilities`는 [dependency 초안](draft-plugin-dependencies.md)의 4종 의존을 따른다.

## plugin 구성 (`plugin.edn`)

```clojure
{:qs/plugin 1
 :id "qs-workbench"
 :modules ["modules/titlebar.edn"
           "modules/bhs-console.edn"
           "modules/texteditor.edn"]
 :config {:titlebar {:show-save-state true}}
 :host {:ns "qs-plugin.workbench" :source "host/workbench.cljs"}}
```

- 순서·기본 config·host를 담는 곳이 필요하므로 `plugin.edn`을 두는 안을 권한다(디렉터리 스캔만 하는 대안은 순서/기본값 표현이 약하다).
- DSH에는 plugin 하나만 설치된다. module은 DSH 행을 갖지 않는다.

## qd 도구 (제안)

| 명령 | 역할 |
| --- | --- |
| `qd module new <name>` | 단일 `<name>.edn` 생성 |
| `qd module check <file.edn>` | 자기완결 검증: 필수 필드, `:type`/`:command` 참조, config 스키마, 버전 |
| `qd module list` | 워크스페이스의 module 목록 |
| `qd plugin new <name>` | plugin 디렉터리 + `plugin.edn` 생성 |
| `qd plugin add <plugin> <module.edn>` | plugin에 module 구성 |
| `qd plugin build <plugin>` | `package.json`, `cordis.patch.yml` 생성 |
| `qd plugin check <plugin>` | module 전체 + 컴포지션 + config 충돌 검증 |
| `qd dev` | 서버 실행(module 변경 시 재조립) |

- `qd module check`는 단일 파일만으로 통과해야 한다. 이것이 "자기완결적 단위"의 증명이다.
- 이후 `qd module test`, `qd module format`도 같은 단위에 붙는다.

## Emacs 대응

| Emacs | qs |
| --- | --- |
| 단일 `.el` 파일 | 단일 `.edn` module |
| `(provide 'foo)` | `:id "foo"` |
| `(require 'bar)` | `:requires [{:kind :module :id "bar"}]` |
| `defcustom` | `:config {:properties {...}}` |
| `(interactive)` 명령 | `:contributes {:commands [...]}` |
| `define-key` | `:contributes {:keybindings [...]}` |
| `add-hook` | `:contributes {:hooks [...]}` |
| autoload | `:activation {:events [...]}` |
| 패키지 아카이브 | DSH plugin + 정적 인덱스 |

## 열린 질문

1. `modules/` 디렉터리 이름과 `plugin.edn`의 최소 필드.
2. `package.json`/`cordis.patch.yml`을 생성물로 둘지, 수동 파일로 둘지.
3. `:host` 링크 방식(plugin 디렉터리 기준)과 module별 버전 vs plugin 버전.
4. UI 기여 스키마의 최소 집합(컨테이너/아이템/툴바/커맨드/키바인딩)과 `:when` 조건 언어.
5. module 배포 단위(plugin에만 포함? 개별 배포?).
6. EDN 검증 스키마를 Malli로 언제부터 쓸지.
