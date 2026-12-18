---
author: deepseek
status: current engine inventory
human_read_pct: null
---
# Runtime engines and UI dispatch

**Nexus는 현재 제품 브라우저의 실제 의존성이고, re-frame2는 비활성 비교 후보다.** 두 엔진이 profile에서 교환 가능한 옵션인 것은 아니다.

| 대상 | 증거 | 범위 |
| --- | --- | --- |
| **Nexus `2026.08.1`** | [Shadow 설정](../../apps/qs/shadow-cljs.edn#L1-L19)에서 Maven 의존성과 browser init을 지정. [Workbench init](../../apps/qs/src/qs/ui/workbench.cljs#L752-L815)이 [`qs.runtime.nexus/create`, `dispatch!`](../../packages/qs-runtime/src/qs/runtime/nexus.cljs#L6-L16)를 직접 호출. [EDN 표기](../../bundles/qs-runtime-nexus/bundle.edn)는 현행 adapter 메타데이터. | Replicant에서 온 `:wb/*` UI action을 기존 handler에 넘긴다. Workbench state는 app atom에 있고, 서버 command 처리·PIM commit을 Nexus가 맡지 않는다. |
| **re-frame2 `0.0.1.alpha`** | [후보 manifest](../../bundles/qs-runtime-reframe2/bundle.edn)의 pinned source `a76a8945…`, `:active false`. [해당 소스의 README](https://github.com/day8/re-frame2/blob/a76a8945390131f82093c926c37f70f356d59feb/README.md)는 pre-alpha라고 명시한다. | QS browser build와 nbb 서버에 re-frame2 adapter나 의존성은 없다. release/Replicant·host 호환, 실제 두 인스턴스·late reply·cleanup 테스트 전에는 채택하지 않는다. |

[현재 server composition catalog](../../apps/qs/server.bundle.edn)는 엔진 manifest를 읽어 browser build를 바꾸지 않는다. [`resolve-profile`](../../packages/qs-runtime/src/qs/runtime/composition.cljc#L53-L70)은 provider, plugin, trusted feature 선택을 반환한다. `web`과 `headless`는 **호스트 종류**이며 엔진 토글이 아니다. ADR-0024의 application/action/effect port는 **방향**이다. 현재 검증된 표면은 [`qs.runtime.application`](../../packages/qs-runtime/src/qs/runtime/application.cljs)의 수명주기와 Nexus adapter의 두 함수이지, 범용 `:runtime/start`/`:runtime/dispatch`/`:runtime/snapshot`/`:runtime/stop` 인터페이스가 아니다.

## Mini OS라는 비유의 한계

고정된 `frame` 안에서 등록된 이벤트를 같은 pipeline/epoch로 처리하고, managed effects의 수명과 trace를 공통으로 관찰한다는 re-frame2의 설명은 **작은 VM**에 가깝다. QS의 [명령 호출·취소](commands.md)는 그중 소유권/취소/작은 trace의 일부에 닿는다. 통합 큐, 재시도/abort 정책, 이벤트 replay, 상태머신 엔진은 현재 없다. App/space 격리와 effect 증거를 좁은 계약으로 먼저 검증한다. 동일한 UI 상태를 두 엔진이 동시에 정본으로 삼거나, UI 엔진에게 PIM 데이터 권위를 넘기지 않는다.
