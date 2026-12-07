---
author: deepseek
date: 2026-12-07
status: draft
---
# Drafting: extension taxonomy — plugin + feature

> 현행 구조 리뷰는 [codebase boundaries review](review-codebase-boundaries.md)에 있다. 이 문서는 **무엇을 설치하고, 무엇을 켜고, 무엇을 기여하는가**를 다시 나누는 초안이다. 아직 계약을 확정하지 않는다.

## 1. 문제

현재 `plugin`, `module`, `bundle`, `view`가 서로 다른 층인데 같은 문장에서 쓰인다.

- `plugins/qs-workbench`는 DSH bundle이면서 core source이면서 UI 선언 묶음이다.
- `*.mod.cljc`는 code module이지만 사용자가 켜고 끄는 단위가 아니다.
- `qs-mobile`은 20줄 선언을 위해 plugin 전체를 차지한다.
- `qs-objects`는 하나의 module 안에 capture/inbox/model/index가 모두 들어 있다.
- `ui-runtime`은 generic engine과 QS workbench, demo seed를 함께 갖는다.

따라서 필요한 것은 “plugin을 더 잘게 쪼개기”가 아니라 **설치 단위, 활성화 단위, 기능 단위, 기여 단위를 분리하는 것**이다.

## 2. 사례 조사

| 사례 | 단위 | 배울 점 | 그대로 가져오지 않을 점 |
| --- | --- | --- | --- |
| **Cargo features** ([문서](https://doc.rust-lang.org/cargo/reference/features.html)) | package + `[features]`; `default`; optional dependency; additive | 기능 집합은 **가산적(additive)** 이고 default set을 가진다. feature가 다른 feature를 활성화할 수 있다 | compile-time conditional compilation이며, 상호 배타적 UI host 선택에는 맞지 않는다 |
| **VS Code** ([manifest](https://code.visualstudio.com/api/references/extension-manifest)) | extension + `contributes` + `activationEvents`; extension pack/dependency | extension은 identity/activation 단위, contribution은 등록 데이터. extension pack은 설치 묶음 | extension 하나에 기여가 매우 많아도 sub-extension은 없다. QS는 feature 계층이 필요 |
| **Emacs** ([Named Features](https://www.gnu.org/software/emacs/manual/html_node/elisp/Named-Features.html)) | package + named feature(`provide`/`require`), subfeature, autoload | 한 package가 여러 named feature를 제공하고, 필요한 시점에 로드한다. **plugin(배포) + feature(능력)** 의 좋은 선례 | symbol 전역 namespace 충돌 위험. QS는 namespaced ID와 manifest 검증이 필요 |
| **Neovim packages** ([pack](https://neovim.io/doc/user/pack/)) | package가 plugin들을 포함; `start`/`opt`; `:packadd` | 설치 단위(package)와 활성화 단위(plugin, opt)를 분리한다 | 런타임 파일 탐색이 암묵적. QS는 명시 manifest와 진단이 필요 |
| **Obsidian** ([manifest](https://docs.obsidian.md/Reference/Manifest)) | plugin = manifest + `main.js`; settings | 단일 plugin의 단순함. 기능은 설정으로 조절 | sub-plugin/feature 계층이 없다. QS의 domain plugin에는 부족 |
| **Backstage** ([feature flags](https://backstage.io/docs/plugins/feature-flags/)) | plugin + plugin-local feature flags | feature flag를 plugin 내부에 두고 사용자별로 노출을 제한한다 | 앱 전체 host 선택과 feature flag를 섞지 않는다 |
| **SilverBullet Plugs** ([Plugs](https://silverbullet.md/Plugs)) | self-contained `.plug.json`; load/unload/update; core/space plugs; permissions | 단일 파일 배포, 런타임 load/unload, capability 고려 | 모든 plug가 같은 권한 모델은 아니다. QS는 server/browser 반쪽이 있다 |
| **DSH bundle/profile** (설치 문서) | bundle = npm package + patch layer; profile = ordered bundles; plugin rows | **bundle(설치) / plugin row(활성화) / profile(조합)** 을 분리한다. bundle 하나가 여러 row를 삽입할 수 있다 | DSH bundle은 config layer 중심이며, QS의 UI/feature 계층은 별도로 정의해야 한다 |

### 조사에서 얻은 결론

1. **feature는 배포 단위가 아니다.** Cargo feature, Emacs feature, Backstage feature flag 모두 package/plugin 안의 능력이다.
2. **bundle/package와 plugin은 다를 수 있다.** VS Code extension pack, Neovim package, DSH bundle이 그렇다.
3. **상호 배타적인 것은 feature가 아니라 profile/host다.** Cargo feature는 가산적이며, mutually exclusive UI 선택을 feature로 표현하면 조합 폭발과 검증 문제가 생긴다.
4. **module은 사용자 단위로 부적합하다.** Emacs feature처럼 “named capability”로 재정의하거나, 구현 파일로만 남겨야 한다.

## 3. 제안하는 2계층 모델

```text
Bundle / Profile          ← 설치·버전·배포·호스트 선택 (envelope)
  └─ Plugin               ← identity, lifecycle, enable/disable, dependency, capability
       └─ Feature         ← capability, default, config, contribution family
            └─ Contribution ← view/command/menu/device data
                 └─ Adapter  ← CLJS/JS/server handler implementation
```

**개념적으로는 2계층(plugin → feature)이다.** bundle과 profile은 배포·조합을 담는 envelope이지, 기능 단위가 아니다.

| 용어 | 정의 | 사용자가 하는 일 |
| --- | --- | --- |
| **Bundle** | npm/DSH 패키지. `package.json`, `cordis.patch.yml`, version, dependency | 설치/업데이트 |
| **Profile** | bundle 목록 + config + enabled features + UI host 선택 | 프로필 선택/전환 |
| **Plugin** | activation/lifecycle/identity 단위. `plugin.edn` 하나 | 켜기/끄기 |
| **Feature** | plugin 내부의 named capability. default/enable/config/dependency | 기능 토글 |
| **Contribution** | extension point에 등록되는 데이터 (view/command/device) | 직접 다루지 않음 |
| **Adapter** | contribution을 실행하는 구현 (Zag/CM6/handler) | 직접 다루지 않음 |
| **Module** | **폐기 제안.** feature의 구현 파일(`.edn`/`.cljc`)로만 남기고, 공개 단위로 쓰지 않는다 | — |

### 규칙

1. **feature는 가산적이다.** `explorer`와 `palette`를 동시에 켤 수 있어야 한다. `legacy`/`declarative`처럼 하나만 가능한 선택은 feature가 아니라 **profile의 host**로 둔다.
2. **default feature set**을 가진다. 사용자는 `default`를 기준으로 추가/제외한다. Cargo의 `--no-default-features`에 해당하는 profile 설정을 허용한다.
3. feature 간 의존은 **DAG**다. `palette`가 `shell`을 요구할 수 있지만 순환은 금지한다. plugin 간 의존은 별도 계층에서 검사한다.
4. 하나의 feature는 하나의 **contribution family**를 소유한다. 같은 view/command ID를 두 feature가 기여하면 진단한다.
5. **capability/permission은 feature와 별개**다. feature를 켠다고 파일/네트워크 권한이 생기지 않는다.
6. enabled feature set은 server가 한 번 계산해 **payload에 포함**하고, browser는 같은 집합으로 contribution과 view type을 필터한다. 클라이언트가 독자적으로 feature를 추측하지 않는다.
7. code feature는 lazy activation할 수 있다. EDN feature는 조립 시 eager하게 해석한다.
8. feature 상태는 **plugin default → server.edn → space.edn → users.edn → profile/runtime** 순으로 병합한다. feature는 secret/credential 저장소가 아니다.
9. feature ID는 namespaced다: `qs.workbench/explorer`, `qs.objects/capture`. 기존 command ID(`editor/save`, `file:new-file`)는 호환을 위해 유지한다.

## 4. 매니페스트 초안

### plugin

```clojure
{:qs/plugin 1
 :id "qs.workbench"
 :title "Workbench"
 :version "0.2.0"
 :api 1
 :requires [{:kind :plugin :id "qs.ui-runtime" :range ">=1 <2"}]
 :capabilities #{:ui/workbench :spaces/read :commands/invoke}

 :features
 {:shell     {:default true  :title "Workbench shell"
              :source "features/shell.edn"}
  :explorer  {:default true  :requires [:shell]
              :source "features/explorer.edn"}
  :editor    {:default true  :requires [:shell]
              :source "features/editor.cljc"}
  :palette   {:default true  :requires [:shell]
              :source "features/palette.edn"}
  :mobile    {:default false :requires [:shell :explorer]
              :source "features/mobile.edn"}
  :inspector {:default false :requires [:shell]
              :source "features/inspector.edn"}}

 :contributes
 {:commands [...]}}  ; 항상 켜지는 최소 기여
```

- `:features`의 `:source`는 EDN 또는 CLJC다. feature 파일은 `:qs/feature 1` manifest를 가진다.
- plugin의 `:contributes`는 feature와 무관하게 항상 필요한 최소 기여만 둔다. 나머지는 feature 파일로 옮긴다.
- `:requires`는 feature ID(같은 plugin) 또는 `{:kind :plugin :id ...}`(다른 plugin)을 구분한다.

### feature

```clojure
{:qs/feature 1
 :id "explorer"
 :title "Explorer"
 :requires [:shell]
 :config {:properties {:show-empty-folders {:type :boolean :default true}}}
 :contributes
 {:views [{:qs/view 1 :id "explorer" :type :explorer/tree
           :placements [{:container "ilhs" :slot :items :order 10}]}]
  :commands []  ; 보통 code feature가 등록
  }}
```

- `.cljc` feature는 feature manifest를 코드에 두고 `register!` 시점에 contribution을 등록한다. **plugin.edn이 feature 파일을 나열하고, loader가 enabled feature만 로드**한다.
- 기존 `.mod.cljc`는 `features/<id>.cljc`로 이름을 바꾸거나, migration 기간에는 `:modules`를 deprecated alias로 읽어 `{:id <module-id> :default true}` feature로 합성한다.
- `hello`의 `:host`처럼 선언만 있고 로더가 읽지 않는 필드는 제거하거나 feature source로 승격한다.

### profile/config

```clojure
;; server.edn / space.edn / users.edn
{:features
 {:qs.workbench {:enabled [:shell :explorer :editor :palette] :disabled [:mobile]}}
 :ui {:host :declarative}}   ; host 선택은 profile 영역
```

- `:enabled`/`:disabled` 중복은 오류다. `default`를 기준으로 계산한다.
- `:ui/host`(legacy/declarative)는 feature가 아니라 host다. 둘을 동시에 켜지 않는다.

## 5. module 논의

### 대안 A — plugin + feature (권장)

- `module`을 공개 단위에서 제거한다.
- 기능은 **feature**로 켜고 끈다.
- `.cljc`/`.edn` 파일은 feature 구현이다.
- 장점: 사용자 토글, default set, dependency DAG, contribution 소유권, 테스트 단위가 하나로 정리된다.
- 비용: 기존 `plugin.edn :modules`, `.mod.cljc` 규칙, `plugin-id`/`:api` 검증을 migration해야 한다.

### 대안 B — plugin + module (현행 유지)

- module을 계속 “자기 완결 기능 단위”로 두고, module에 enable/disable을 추가한다.
- 장점: 파일 이동이 적다.
- 단점: module이 이미 code registration과 EDN definition을 혼합한다. module version/API와 plugin version/API가 중복되고, feature flag·default set·dependency를 module에 다시 붙여야 한다.

**권장: A.** module은 “feature implementation”이라는 내부 용어로만 남긴다. `docs/terminology.md`의 module 정의는 A로 대체한다.

## 6. 인스턴스 배분 계획

현재 3개 plugin과 `ui-runtime`을 다음처럼 재배치한다. **아직 실제 이동은 하지 않은 계획**이다.

| 기능/자산 | 현재 | 제안 |
| --- | --- | --- |
| spaces/pages/command/contribution/plugin loader | `plugins/qs-workbench/src/qs` | **core** (`core/qs`) |
| workbench 조립, `/api/workbench` | `plugins/qs-workbench/src/qs/workbench.cljs`, `server/qs/main.cljs` | **workbench plugin의 feature** (UI host) |
| UI command/navigation/file command | `qs-workbench/src/qs/commands` | editor/file은 core/domain, view/navigation은 workbench feature로 분리 |
| generic UI engine (Replicant/Zag/design/icons) | `ui-runtime/src/qs/ui` | **`@qs/ui-runtime` library** (plugin 아님) |
| declarative workbench shell/Explorer/editor/palette | `ui-runtime/src/qs/ui/workbench*` | **`@qs/workbench` plugin**의 feature 구현 |
| seed/demo/lab | `ui-runtime/resources/qs/ui/seed`, `demo.edn`, lab entry | **`examples/ui-lab`** (제품 profile 제외) |
| mobile device/drawer/swipe | `plugins/qs-mobile` | **`qs.workbench/mobile` feature** (별도 plugin 제거) |
| objects capture/inbox/model/index | `plugins/qs-objects` | **`@qs/objects` plugin** + features `capture`, `inbox`, `model`, `index` |
| hello | `plugins/hello` | `templates/hello` / example (runtime plugin 아님) |
| legacy Lit client | `client/` | **`legacy` 브랜치**; main에서는 제거 또는 optional `@qs/workbench-lit` |
| UI host static routes/assets | `server/qs/main.cljs` | **`@qs/ui-host` plugin** 또는 workbench plugin의 HTTP contribution |
| `just use`, `.qs-ui-mode`, `ui-mode.mjs` | root | **profile/dev tool** (`tools/ui-profile`) |
| CLI/MCP | `packages/qs` | 그대로 독립 패키지 |

### 제안 디렉토리

```text
core/
  qs/                    # commands, contributions, spaces, pages, loader
server/
  qs/                    # HTTP, config, fs, static edge; UI route 없음
packages/
  qs-ui-runtime/         # Replicant/Zag bridge, catalog, design, icons, scheduler
plugins/
  qs-workbench/          # @qs/workbench: plugin.edn + features/ + ui/
  qs-objects/            # @qs/objects: plugin.edn + features/
examples/
  ui-lab/                # seed/demo/lab; 제품에 포함하지 않음
```

- `plugins/qs-workbench/ui/`는 browser build와 view type adapter를 가진다. EDN views/containers는 migration 기간 동안 유지할 수 있다.
- `@qs/ui-runtime`은 QS workbench를 import하지 않는다. `@qs/workbench`가 engine을 소비한다.
- `@qs/ui-host`는 정적 자산과 `/api/workbench`를 소유한다. core server는 범용 static/HTTP extension point만 제공한다.

## 7. UI type registry

feature가 view를 기여하려면 browser가 type을 알아야 한다.

- **1차:** build-time registry. `@qs/workbench` feature의 `:ui/types`에 `{:type :explorer/tree :module "..."}`를 선언하고, client build가 generated registry를 만든다. 외부 plugin UI는 아직 지원하지 않는다.
- **2차:** server payload의 `:view-types` + runtime ES module loading. 보안·버전·CORS·CSP 문제가 해결된 뒤 검토한다.
- **지금:** `view.cljc`의 하드코딩 case를 유지하되, type 미등록은 placeholder+diagnostic으로 처리한다. feature 모델 도입 전에 계약만 고정한다.

## 8. 단계별 이행

| 단계 | 작업 | 완료 기준 |
| --- | --- | --- |
| 0 | 이 리뷰/초안을 결정 문서로 합의 | plugin/feature/bundle/profile 용어 승인 |
| 1 | core 추출: `core/qs`, `boot.mjs` classpath, server에서 UI require/route 제거 | core smoke; UI 없이 `/api/spaces`와 command 실행 |
| 2 | `ui-runtime` 분리: engine package, workbench plugin, example lab | engine 단위 테스트; workbench는 plugin으로 build |
| 3 | feature manifest/loader: `:features`, default/dependency, enabled set payload | feature on/off 진단 테스트; qs-mobile을 feature로 흡수 |
| 4 | objects feature 분해, plugin dependency/capability 검증 | objects feature별 테스트; 누락 dependency 진단 |
| 5 | legacy client 제거/main default 정리, UI host plugin | main에서 legacy 없이 declarative; `legacy` 브랜치 보존 |

각 단계는 기존 `/api`·command ID·space URL을 유지한다. 한 단계에서 core/UI/plugin을 동시에 재작성하지 않는다.

## 9. 열린 질문

1. `@qs/workbench`를 plugin 하나로 둘지, `@qs/ui-host` + `@qs/workbench`로 나눌지.
2. feature version을 plugin version과 분리할지. 초기에는 plugin version만 두는 안이 단순하다.
3. 외부 plugin의 browser feature를 어디까지 허용할지. build-time registry만으로 충분한지.
4. feature enable 상태를 space별로 허용할지, user/profile 전역만 허용할지.
5. feature가 파일/네트워크 capability를 요구할 때의 승인 UX.
6. legacy UI를 main에서 제거하는 시점과 `@qs/workbench-lit`을 유지할지.
7. `module` 용어를 완전히 폐기할지, “feature implementation”으로만 남길지.

## 10. 참고

- [Cargo features](https://doc.rust-lang.org/cargo/reference/features.html) — additive/default/optional dependency
- [VS Code extension manifest](https://code.visualstudio.com/api/references/extension-manifest) — extension/contribution/activation
- [Emacs Named Features](https://www.gnu.org/software/emacs/manual/html_node/elisp/Named-Features.html) — provide/require/autoload
- [Neovim packages](https://neovim.io/doc/user/pack/) — package/plugin, start/opt
- [Obsidian manifest](https://docs.obsidian.md/Reference/Manifest) — 단일 plugin manifest
- [Backstage feature flags](https://backstage.io/docs/plugins/feature-flags/) — plugin-local flag
- [SilverBullet Plugs](https://silverbullet.md/Plugs) — self-contained plug, load/unload
- DSH bundle/profile 문서(설치된 `dsh`의 `docs/user/develop/basic/publish.md`) — bundle = config layer, profile = ordered bundles
