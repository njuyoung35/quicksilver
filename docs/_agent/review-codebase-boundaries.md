---
author: deepseek
date: 2026-12-07
status: review
---
# 코드베이스 경계 리뷰 — core, UI, plugin

## 결론

1. **QS core와 UI가 서버 경계에서 섞여 있다.** `server/qs/main.cljs`가 UI command를 require하고 `/api/workbench`, `/assets`, `/lab.css`, `/workbench.css`, `/js/*`, `client-index`를 직접 소유한다. core server가 브라우저 셸의 존재를 아는 상태다.
2. **`ui-runtime/`이 generic engine, QS workbench, demo seed, hosting tool을 한꺼번에 흡수했다.** 약 2,000줄 중 workbench/HTTP/view가 QS 도메인에 붙어 있고, 수백 줄은 example seed와 lab이다.
3. **plugin / module / bundle / view가 서로 다른 층인데 문서와 코드에서 섞인다.** module은 설치·활성화 단위가 아니고, plugin은 DSH bundle과 1:1로 고정되어 있지 않다. 이 상태로는 “기능을 켜고 끈다”는 요구를 module에 붙이기 어렵다.

이 문서는 **현행 구조와 동작을 고정하는 리뷰**다. 제안 모델과 배분 계획은 [extension taxonomy draft](draft-extension-taxonomy.md)에 분리했다.

## 1. 현재 구조

| 층 | 현재 위치 | 성격 |
| --- | --- | --- |
| spaces/pages/command/contribution | [`plugins/qs-workbench/src/qs/`](../../plugins/qs-workbench/src/qs/) | nbb에서 도는 core source. `boot.mjs`가 classpath에 먼저 추가한다 |
| HTTP/config/fs/static/discovery | [`server/qs/`](../../server/qs/) | Node/nbb edge |
| plugin loader | [`server/qs/modules.cljs`](../../server/qs/modules.cljs), [`boot.mjs`](../../boot.mjs) | `plugins/*/plugin.edn`과 `.clj*` module을 읽는다 |
| legacy UI | [`client/`](../../client/) | Lit + CodeMirror + Zag. 자체 store/라우팅/명령 실행 |
| declarative UI | [`ui-runtime/`](../../ui-runtime/) | shadow-cljs + Replicant + Zag. workbench와 lab이 같은 진입점을 공유 |
| extensions | [`plugins/qs-workbench`](../../plugins/qs-workbench/), [`qs-mobile`](../../plugins/qs-mobile/), [`qs-objects`](../../plugins/qs-objects/) | view/container/module/command 기여 |
| distribution | root DSH bundle, [`packages/qs`](../../packages/qs/) | 설치/CLI/MCP |

### 실제 부팅 경로

두 UI 모두 **space 목록 조회 → `navigation/switch-space` 명령 → `store/patch` 효과 적용**을 쓴다.

- legacy: [`client/src/workbench.js:216`](../../client/src/workbench.js#L216)에서 boot하고, 서버의 [`switch-space`](../../plugins/qs-workbench/src/qs/commands/builtin.cljs#L64)가 `workbench` payload를 `store/patch.value`로 돌려준다.
- declarative: [`http.cljs:21`](../../ui-runtime/src/qs/ui/workbench/http.cljs#L21)에서 `/api/spaces`, [`workbench.cljs:207`](../../ui-runtime/src/qs/ui/workbench.cljs#L207)에서 `navigation/switch-space`를 호출한다.
- workbench 조립은 [`plugins/qs-workbench/src/qs/workbench.cljs:187`](../../plugins/qs-workbench/src/qs/workbench.cljs#L187)가 한다. `/api/workbench` EDN은 legacy/외부용으로 남아 있고, declarative는 그 경로를 직접 읽지 않는다.
- UI 자산 선택은 [`ui-mode.mjs`](../../ui-mode.mjs)가 하며, 기본값은 아직 `legacy`다.

즉 **데이터 계약은 이미 공유**되어 있다. 문제는 데이터 계약이 아니라, 그 계약을 누가 소유하고 어떤 배포 단위로 나누는가다.

## 2. 관찰된 경계 문제

### F1. core server가 UI를 안다

[`server/qs/main.cljs:7`](../../server/qs/main.cljs#L7)는 `qs.commands.builtin`, `qs.commands.file`, `qs.commands.ui`, `qs.workbench`를 require한다. 같은 파일의 [`client-index`](../../server/qs/main.cljs#L34), [`/api/workbench`](../../server/qs/main.cljs#L120), [`/assets/*`](../../server/qs/main.cljs#L184), [`/lab.css`·`/workbench.css`·`/js/*`](../../server/qs/main.cljs#L192)가 UI 셸과 자산을 직접 서빙한다.

core의 정체성이 “space를 호스팅하고 event/command를 제공하는 것”이라면, workbench payload 조립과 브라우저 자산 경로는 UI host extension의 책임이어야 한다. 지금은 UI를 끄거나 다른 UI를 붙이려면 server route와 require를 고쳐야 한다.

### F2. `qs-workbench`가 core와 UI를 동시에 담는다

[`boot.mjs:91`](../../boot.mjs#L91)는 `plugins/qs-workbench/src`를 core classpath로 추가한다. 그 디렉토리에는 command registry, contributions, spaces, pages 같은 core와 workbench 조립, UI용 command가 함께 있다. `plugins/README.md`도 이 디렉토리를 “core plugin”이라고 부른다.

이 구조에서는 `qs-workbench` plugin을 끄면 core가 죽고, core를 다른 UI로 교체하려면 plugin 이름과 classpath를 바꿔야 한다. **plugin 이름이 core identity를 대신하고 있다.**

### F3. plugin / module / bundle의 책임이 겹친다

- [`plugin.edn`](../../plugins/qs-workbench/plugin.edn)은 `:modules`, `:views`, `:view-containers`를 나열한다. code module은 다시 자기 안에 `:qs/module` manifest와 `:views`/`:commands` 등록을 가진다.
- [`server/qs/modules.cljs:157`](../../server/qs/modules.cljs#L157)의 `valid-modules`는 payload 조립에 쓰이지 않는다. view/container만 `valid-views`/`valid-containers`로 조립된다.
- [`boot.mjs:58`](../../boot.mjs#L58)는 `plugin.edn :modules`의 `.clj*`만 로드한다. [`hello`의 `:host`](../../plugins/hello/modules/hello.edn#L7)는 이 경로로 로드되지 않는다. EDN module의 host 선언은 현재 dead data다.
- `:plugin-id`는 module manifest에 선택적으로 있지만 loader가 검증하지 않는다. module의 `:api`/`:version`도 plugin과 독립적으로 검증되지 않는다.
- `qs-mobile`은 20줄짜리 device 선언 하나를 위해 **plugin 전체**다. `qs-objects`는 159줄 module 하나를 위해 plugin 전체이며, domain 기능은 여러 feature로 나눌 수 있다.

“module”은 사용자가 켜고 끄는 단위가 아니고, “plugin”은 설치 단위이며, “bundle”은 DSH 배포 단위다. 세 단어가 같은 경계에서 쓰이면서 기능 토글의 자리가 비어 있다.

### F4. `ui-runtime`의 흡수 범위가 너무 넓다

`ui-runtime/src`는 약 2,000줄이다. 성격은 세 덩어리로 나뉜다.

| 덩어리 | 예 | 성격 |
| --- | --- | --- |
| generic engine | [`catalog.cljc`](../../ui-runtime/src/qs/ui/catalog.cljc), [`design/`](../../ui-runtime/src/qs/ui/design/), [`scheduler.cljs`](../../ui-runtime/src/qs/ui/scheduler.cljs), [`zag.cljs`](../../ui-runtime/src/qs/ui/zag.cljs), [`props.cljs`](../../ui-runtime/src/qs/ui/props.cljs), [`icons.cljs`](../../ui-runtime/src/qs/ui/icons.cljs) | QS 도메인과 분리 가능한 UI runtime |
| QS workbench | [`workbench.cljs`](../../ui-runtime/src/qs/ui/workbench.cljs), [`workbench/http.cljs`](../../ui-runtime/src/qs/ui/workbench/http.cljs), [`workbench/view.cljc`](../../ui-runtime/src/qs/ui/workbench/view.cljc) | `/api/spaces`, `navigation/*`, `editor/save`, workbench topology에 직접 결합 |
| example/lab | [`seed.cljs`](../../ui-runtime/src/qs/ui/seed.cljs), `resources/qs/ui/seed`, [`demo.edn`](../../ui-runtime/resources/qs/ui/demo.edn), `browser.cljs`의 lab surface | 시연·검증용. 제품 런타임과 분리해야 함 |

특히 `browser.cljs`는 `?surface=lab`와 workbench를 같은 entry에서 분기하고, seed/demo/theme를 정적 자원으로 포함한다. generic engine을 다른 UI에 재사용하려면 이 결합을 끊어야 한다.

### F5. UI view type registry가 없다

legacy client는 `main.js`에서 각 custom element를 등록하고 `tagFor(type)`로 찾는다. declarative 쪽은 [`workbench/view.cljc`](../../ui-runtime/src/qs/ui/workbench/view.cljc)의 `case`/고정 함수가 type을 해석한다. 서버는 임의의 `:type`을 보낼 수 있지만, 새 UI plugin이 자기 view renderer를 제공할 경로가 없다.

이 상태에서는 plugin이 view를 추가해도 declarative UI가 placeholder만 그린다. plugin/feature 모델을 만들려면 **view type contribution + client registry**(또는 server-provided descriptor)가 먼저 필요하다.

### F6. legacy client가 main에 남아 있다

`main`은 declarative가 공식이지만 `client/`와 `ui-mode`의 legacy profile이 함께 있다. `docs/runtime/index.md`는 `just use legacy`를 안내한다. `legacy` 브랜치가 이미 스냅샷을 보존하므로, main의 legacy client는 **비교/롤백용 임시 자산**인지 **계속 배포할 제품 profile**인지 결정해야 한다.

### F7. 검증 경계가 분리되어 있다

- root CI: legacy client/server smoke
- `.github/workflows/ui-runtime.yml`: ui-runtime unit/browser
- core/plugin contract용 테스트는 없다.

UI를 plugin/feature로 쪼개면 “feature를 켰을 때만 기여가 보인다”, “plugin dependency가 빠지면 진단된다” 같은 계약 테스트가 필요하다.

## 3. 현재 plugin 인벤토리

| 현재 | 크기/역할 | 문제 |
| --- | --- | --- |
| `plugins/qs-workbench` | core source 1,000+줄 + views/containers + 4 modules | core와 UI가 혼합. UI feature를 켜고 끌 자리가 없음 |
| `plugins/qs-mobile` | 20줄 device 선언 | plugin 단위로는 과소. workbench feature가 자연스러움 |
| `plugins/qs-objects` | 159줄 module + 421줄 domain source | domain plugin으로 타당. capture/inbox/model/index를 feature로 분리 가능 |
| `plugins/hello` | EDN module + host source | template/example. runtime plugin 아님 |

## 4. 다음 결정에 필요한 질문

1. `qs-workbench`를 **하나의 plugin**으로 유지할지, `core` + `workbench` + `ui-runtime`으로 나눌지.
2. `qs-mobile`을 별도 plugin으로 유지할지, `workbench`의 feature로 흡수할지.
3. `module`을 폐기하고 **feature**로 대체할지, module을 feature의 구현 파일로만 남길지.
4. legacy client를 main에서 제거하고 `legacy` 브랜치로만 둘지.
5. UI host static route와 `/api/workbench`를 core server에서 언제 분리할지.
6. UI plugin이 browser view type을 제공하는 방식을 build-time registry로 시작할지, runtime module loading까지 허용할지.

구체적인 2계층 모델과 배분안은 [extension taxonomy draft](draft-extension-taxonomy.md)에서 이어간다.
