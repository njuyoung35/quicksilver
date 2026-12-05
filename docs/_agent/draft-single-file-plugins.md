---
author: deepseek
---
# Drafting: 단일 파일 EDN 플러그인

> 상태: 논의용 초안. 코드/스키마 확정 전. 현재 `plugins/hello`처럼 package.json + patch + plugin.edn + JS + CLJS를 한 플러그인마다 두는 방식은 작은 UI 조각에 비해 manifest가 크다.

## 명제

- **plugin = `<plugin-name>.edn` 한 파일.** 자기완결적이고, qd의 검증·실행·문서 기능을 그 자체로 받는 단위.
- **package = DSH 번들 디렉터리.** `package.json` + `cordis.patch.yml` + 여러 `*.edn` 플러그인(+ 선택적 host 코드).
- Emacs의 "패키지가 단일 `.el` 파일일 수 있다" 철학을 따른다. `provide`/`require` 대신 `:id`/`:requires`, `defcustom` 대신 `:config`, `add-hook` 대신 `:hooks`, `define-key` 대신 `:keybindings`.

## 레이아웃 (안)

```
packages/qs-workbench/
  package.edn          # 패키지의 source of truth (이름, 버전, plugins 목록, 기본 config)
  package.json         # qd가 package.edn에서 생성 (DSH용 최소 메타)
  cordis.patch.yml     # qd가 생성 (패키지 host 로더 행 하나)
  plugins/
    titlebar.edn
    lhs-tree.edn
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
  host.cljs            # 선택: :host가 참조하는 코드
```

- 단일 파일 플러그인은 위치에 독립적이다. `qd plugin check path/to/foo.edn`은 패키지 없이도 동작해야 한다.
- 패키지는 "여러 플러그인을 DSH에 설치·활성화하는 단위"일 뿐이다. 플러그인 저작 단위와 설치 단위를 분리한다.
- `package.edn`이 정본이고 `package.json`/`cordis.patch.yml`은 생성물로 두는 안을 우선 검토한다(수동 유지보다 일관성·검증이 쉽다).

## 플러그인 스키마 (초안)

```clojure
{:qs/plugin 1
 :id "titlebar"
 :title "Title bar"
 :version "0.1.0"
 :api 1
 :description "상단 바: space 전환, 현재 페이지, 주요 액션."

 :activation {:events [{:on :startup}]}

 :config
 {:scope :ui
  :properties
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
      :command [:command :page/save]
      :when [:dirty?]}]}]

  :commands
  [{:id :page/save :title "Save page" :scope :editor}]

  :keybindings
  [{:key "mod+s" :command [:command :page/save] :scope :editor}]}

 ;; 선택: host 코드가 필요할 때만
 :host {:ns "qs-plugin.titlebar"
        :source "src/qs_plugin/titlebar.cljs"}}
```

- 필수: `:qs/plugin`, `:id`, `:title`, `:version`, `:api`. 나머지는 선택.
- UI 기여는 **선언만** 한다. `:type`은 코어 렌더러 레지스트리의 키다. 플러그인은 React/JS를 쓰지 않는다.
- `:host`가 없으면 순수 선언형 플러그인(현재 대부분의 UI 조각). 있으면 Host 로직이 EDN을 보강한다.
- `:requires`/`:capabilities`는 [dependency 초안](draft-plugin-dependencies.md)의 4종 의존을 그대로 쓴다.

## 컴포지션

1. `package.edn`이 `:plugins ["plugins/titlebar.edn" ...]`, `:config`, `:host`를 나열한다.
2. qs core(패키지 host 로더)가 EDN을 읽어 스키마·참조를 검증하고 레지스트리에 등록한다.
3. DSH에는 패키지 하나만 설치된다. 개별 EDN은 DSH 행을 갖지 않는다.
4. 개발 모드에서는 qs가 `plugins/` 디렉터리를 직접 스캔할 수 있다(패키지 없이 실험).

## qd 도구 (제안)

| 명령 | 역할 |
| --- | --- |
| `qd plugin new <name>` | 단일 `<name>.edn` 생성 |
| `qd plugin check <file.edn>` | 자기완결 검증: 필수 필드, `:type`/`:command` 참조, config 스키마, 버전 |
| `qd plugin list` | 워크스페이스의 EDN 플러그인 목록 |
| `qd package new <name>` | `package.edn` + 디렉터리 생성 |
| `qd package add <pkg> <plugin.edn>` | 플러그인을 패키지에 구성 |
| `qd package build <pkg>` | `package.json`, `cordis.patch.yml` 생성 |
| `qd package check <pkg>` | 플러그인 전체 + 컴포지션 + config 충돌 검증 |
| `qd dev` | 서버 실행(EDN 변경 시 재조립) |

- `qd plugin check`는 단일 파일만으로 통과해야 한다. 이것이 "자기완결적 단위"의 증명이다.
- 이후 `qd plugin test`, `qd plugin format`도 같은 단위에 붙는다.

## Emacs 대응

| Emacs | qs |
| --- | --- |
| 단일 `.el` 파일 | 단일 `.edn` 파일 |
| `(provide 'foo)` | `:id "foo"` |
| `(require 'bar)` | `:requires [{:kind :plugin :id "bar"}]` |
| `defcustom` | `:config {:properties {...}}` |
| `(interactive)` 명령 | `:contributes {:commands [...]}` |
| `define-key` | `:contributes {:keybindings [...]}` |
| `add-hook` | `:contributes {:hooks [...]}` |
| autoload | `:activation {:events [...]}` |
| 패키지 아카이브 | DSH package + 정적 인덱스 |

## 열린 질문

1. 레이아웃: `packages/<pkg>/plugins/*.edn` vs `plugins/*.edn` 평면 + 패키지가 목록만 참조.
2. `package.json`/`cordis.patch.yml`을 생성물로 둘지, 수동 파일로 둘지.
3. `:host` 링크 방식(같은 패키지의 JS/CLJS)과, 플러그인별 버전 vs 패키지 버전.
4. UI 기여 스키마의 최소 집합(컨테이너/아이템/툴바/커맨드/키바인딩)과 `:when` 조건 언어.
5. 단일 파일 플러그인의 배포 단위(패키지에만 포함? 개별 배포?).
6. EDN 검증 스키마를 Malli로 언제부터 쓸지.
