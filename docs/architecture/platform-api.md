---
author: deepseek
status: substrate inventory
human_read_pct: null
---
# Platform API — what the substrate has today

**기판은 내장 기능을 조립하고 실행할 수 있다.** 임의 제3자 plugin/host, 일반 renderer/effect 등록, 교체 가능한 store, job scheduler까지 제공하는 플랫폼은 아니다. 이 페이지의 namespace는 현재 소스에서 읽을 수 있는 표면이지, 공개 API 보장 목록이 아니다. [문서 지도](../index.md) · [ADR 상태](../adr.md)

| 경계 | Namespace / 대표 함수 | 구현과 빈 곳 |
| --- | --- | --- |
| **Contribution / core** | [`qs.core.registry`](../../packages/qs-core/src/qs/core/registry.cljc) — `snapshot`, `definitions-at` | 순수 정의 값·ref 검증. 등록 서비스/범용 저장소 없음. [레지스트리 비교](../core/registry.md) |
| **Base** | [`qs.command.catalog`](../../packages/qs-base/src/qs/command/catalog.cljc) — `index`, `metadata`, `namespaces`; [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs) — `find-space`, `list-spaces`, `tree`, `read-page`; [`qs.page`](../../packages/qs-base/src/qs/page.cljc) — `read-one`, `parse-frontmatter` | Command 어휘, Space 등록, 원문 I/O. `qs.page`는 reader를 받지만 `qs.spaces`는 Node 파일에 연결. [Base](../base/pages.md) |
| **Plugin / definition binding** | [`qs.modules`](../../packages/qs-host/src/qs/modules.cljs) — `load-selected`, `valid-views`, `valid-containers`, `valid-modules`, `diagnostics`; [`qs.workbench.legacy-plan`](../../apps/qs/src/qs/workbench/legacy_plan.cljs) — `read-plan`, `with-trusted-contributions`; [`boot.mjs`](../../apps/qs/boot.mjs#L33-L89) — `bindFeatures` (private) | legacy 입력과 `:features`를 읽고, 승인된 shipped 코드만 부팅에서 바인딩. runtime load/unload, capabilities 없음. [포맷](../features/plugin-features.md) |
| **Bundle / profile** | [`qs.runtime.composition`](../../packages/qs-runtime/src/qs/runtime/composition.cljc) — `resolve-profile` | `web`/`headless`가 provider·plugin·선택 feature를 결정. 현재 resolver는 dependency-first 순회, 중복 방문 제거 및 누락/순환 진단. space별 bundle 합성·bundle defaults/overrides는 미구현. 기존 Workbench view별 config merge는 별도 호환 정책. [대상 모델](composition-model.md) |
| **Command / runtime** | [`qs.commands`](../../packages/qs-runtime/src/qs/commands.cljc) — `create!`, `invoke!`, `execute!`, `cancel-request!`; [`qs.cancellation`](../../packages/qs-runtime/src/qs/cancellation.cljc) — `source`, `token` | app-owned handler와 active 요청, cooperative 취소/trace. queue, 강제 abort/rollback이나 공통 effect registry 없음. [동작 방식](../runtime/commands.md) |
| **Sys / host** | [`qs.runtime.application`](../../packages/qs-runtime/src/qs/runtime/application.cljs) — `compose!`, `own!`, `stop!`, `inspect`; [`qs.config`](../../packages/qs-host/src/qs/config.cljs) — `normalize`; [`qs.http`](../../packages/qs-host/src/qs/http.cljs) — `create-server`, `read-body`, `edn`; [`qs.auth`](../../packages/qs-host/src/qs/auth.cljs) — `authorize`; [`qs.fs`](../../packages/qs-host/src/qs/fs.cljs) — `read-edn`, `write-json!` | 내부 helper와 Node adapter. 동일한 `sys` wire protocol, plugin별 scope/격리는 미구현. [호스트 경계](../host/capabilities.md) |
| **UI / Workbench** | [`qs.workbench`](../../apps/qs/src/qs/workbench.cljs) — `assemble`, `payload`; [`qs.ui.design`](../../packages/qs-ui/src/qs/ui/design.cljc) — `compile-design`, `slot-class`; [`qs.ui.scheduler`](../../packages/qs-ui/src/qs/ui/scheduler.cljs) — `create`; [`qs.runtime.nexus`](../../packages/qs-runtime/src/qs/runtime/nexus.cljs) — `create`, `dispatch!` | EDN 뷰/배치와 고정 제품 renderer, PWA, render coalescing. Nexus는 브라우저에서 사용 중, re-frame2는 비활성 후보. [엔진](../runtime/engines.md), [UI 주소](../ui/ux/components.md) |
| **UI / Lab** | [`qs.ui.catalog`](../../packages/qs-ui/src/qs/ui/catalog.cljc) — `assemble`, `validate-editor-layout!`; [`qs.ui.semantic`](../../packages/qs-ui/src/qs/ui/semantic.cljc) — `views-at`, `plan`, `observe`; [`qs.ui.hiccup`](../../packages/qs-ui/src/qs/ui/hiccup.cljs) — `bind-view`; [`qs.ui.zag`](../../packages/qs-ui/src/qs/ui/zag.cljs) — `runtime`, `start!`, `dispose!`, `binding-for` | 선언 문서→계획→live widget의 실험 경로. 제품 renderer/registry가 이를 사용하지 않는다. |
| **Domain** | [`qs.pim`](../../packages/qs-pim/src/qs/pim.cljs) — `space-id`, `vocabulary`, `create-preview`, `commit-preview`, `query`, `changes`; [`qs.pim.task`](../../packages/qs-pim/src/qs/pim/task.cljc) — `plan`; [`qs.objects`](../../plugins/qs-objects/src/qs/objects.cljs) — `inbox`, `capture!`, `refresh!` | v1 record authority와 별도 Time Inbox MVP가 존재한다. host의 PIM import, record/task 패키지, 동기 object projection은 남아 있다. [PIM split](../features/pim-split.md), [인덱스 제안](../features/markdown-objects.md) |

## 실제 흐름 / 호환 표면

```text
web profile → runtime resolve-profile → legacy-plan/read-plan
  → core snapshot + trusted binding → command catalog + Workbench projection

Replicant DOM action → Nexus → local handler (필요시 HTTP command)
  → POST /api/commands → qs.commands/invoke! → handler + token
  → JSON response → Workbench의 고정 apply-effects!
```

- 선언 예시는 [Workbench feature manifest](../../plugins/qs-workbench/plugin.edn)와 [palette feature](../../plugins/qs-workbench/features/palette.cljc). View `:type`을 선언하는 것과 렌더러를 지원하는 것은 별개다. unsupported type을 선언한다고 새 editor/pane가 그려지지 않는다.
- `GET /api/workbench?space=…` EDN은 resolved view/container, metadata, config provenance/diagnostic을 보여준다. JSON command는 `{id,args,context,requestId}`; `POST /api/commands/cancel`은 `{requestId}`. 응답 effect(`store/patch`, `overlay/open`, `history/push` 등)는 앱 내부 어휘다.
- `/v1` EDN은 별도 [외부 데이터 계약](api-v1.md)이다. CLI/MCP와 PIM 상태·revision을 이 경계에서 보존한다. `headless`가 browser plan을 건너뛰어도 v1을 제공한다.
- [파일 관측 pilot](file-observation.md)은 허용된 Space의 한 파일과 범위가 분명한 복구 묶음만 제공한다. 읽기용 EAV/PIM 통합과 물리 저장소 이동은 별도다.
- [발견용 목록](../../packages/qs-host/src/qs/discovery.cljs)은 실행 권한이나 설치 레지스트리가 아니다. 현재 host는 예전 `/api/discovery` 링크에도 discovery route를 mount하지 않는다.

## 다음 검증 — 두 트랙

1. **Outline 기능 + contribution/UI API**: 하나의 읽기 전용 뷰를 선택·비선택하고 renderer lookup과 `Inspect → owner/source`를 검증한다. 주소/배치를 바꿔도 definition identity는 유지한다.
2. **페이지/Backlinks 기능 + sys/runtime API**: read-only page capability(Node와 fake), parser LoD, page 단위 invalidate/publish/diagnostics를 검증한다. [cold/warm/hot 제안](../runtime/execution-paths.md).
3. **Markdown checkbox·table/관리 Task + command/index API**: source 변환, view preview와 PIM 거래 경계를 확인한다. 일반 statechart·모든 데이터용 fact store를 선행 도입하지 않는다.

구현 확인: [현행 인벤토리 및 테스트](current-inventory.md) · [데이터/UX 호환 계약](contracts.md). 위 1–3은 검토 순서이며 실행 완료나 ADR 승인을 뜻하지 않는다.
