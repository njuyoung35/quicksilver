---
title: Host — compatibility reader와 syscall 후보
status: proposal with current boundary
human_read_pct: null
---
# Host — compatibility reader와 syscall 후보

## 지금: 이전 선언을 읽는 호환 계층

**Compatibility manifest reader는 OS/언어 호환 계층이 아니라 manifest 문법 호환층이다.** [`qs.modules`](../../packages/qs-host/src/qs/modules.cljs#L190-L260)는 옛 top-level `:views`, `:view-containers`, `:modules` 및 `.mod.cljc` 참조와 현행 `:features`를 같은 뷰·컨테이너·코드 참조로 읽는다. [`qs.workbench.legacy-plan`](../../apps/qs/src/qs/workbench/legacy_plan.cljs#L31-L72)이 provenance와 참조를 붙여 core 스냅샷으로 검증한다. 이름에 *legacy*가 붙었지만 **현재 `web`에서도 쓰는 경로**이고 별도 legacy 화면이 아니다. 새 선언은 [feature 형식](../features/plugin-features.md)을 쓴다.

**읽기와 실행은 다르다.** [`boot.mjs`](../../apps/qs/boot.mjs#L33-L89)는 선택된 선언의 코드 경로가 bundle의 신뢰 목록과 정확히 일치할 때만 shipped 소스에서 평가한다. `headless`는 browser plan을 로드하지 않는다. 신뢰된 코드가 같은 Node/nbb에서 수행되므로 manifest allowlist 자체는 샌드박스가 아니다. [`qs.auth`](../../packages/qs-host/src/qs/auth.cljs#L15-L64)의 `/v1` scope도 **요청자에게 주는 API 권한**이지, plugin별 권한이 아니다. [`qs.api`](../../packages/qs-host/src/qs/api.cljs#L1-L10)는 아직 `qs.pim`을 직접 import한다.

## 제안: 좁은 service port를 host가 구현

- **Runtime**은 어느 실행 인스턴스가 어떤 version의 operation을 호출했는지, 취소/stop/late result를 어디까지 책임지는지 정의한다. **호스트**가 실제 I/O와 policy를 집행한다. **기능**은 `page.snapshot/read` 같은 의미 단위 operation을 사용한다. 이 이름은 예일 뿐 공개 API가 아니다.
- 첫 계약은 `page locator → 원문 + source revision` read-only 하나. `unsupported`, `denied`, `not-found`, `stale/cancelled`를 구별한다. 어떤 Space의 어떤 자원을 읽을지와 제공 가능한 버전은 host가 caller/instance별로 결정한다. 절대 경로, raw HTTP request, Bearer token, ambient Node `:cfg`는 계약 밖이다. 이미 완료한 영속 변경은 취소로 롤백되지 않는다.
- app/profile과 feature **선택**은 권한 부여가 아니다. 협상은 명시된 요구 capability와 host가 실제로 줄 수 있는 범위의 교집합으로 제한한다. 호출마다 scope/자원·수명 확인, 제한된 응답 크기/timeout, debug에는 이유 코드와 owner만. 미지원은 시작 때 진단하거나 기능을 명시적으로 끈다.
- 초기에는 Node 구현과 fake in-memory 구현을 같은 테스트에서 대조한다. 단순히 `ctx.services`를 전달한다고 같은 프로세스의 JS/CLJS에 대한 강제 권한 격리가 생기지 않는다. 외부 코드를 받는다면 ambient FS/network를 차단할 수 있는 **독립 실행 경계**와 host 중개가 별도로 필요하다.

### Plugin과 독립 extension을 구분

플러그인은 QS composition의 identity/feature를 기술하는 단위다. 여기서 말하는 **외부 extension/service**는 별도 JS 패키지나 다른 언어 프로세스가 좁은 versioned 요청/응답 경계 뒤에서 기능을 제공하는 **구현 상대**다. 내장 기능이 같은 port에 로컬로 묶일 수도 있고, 한 plugin이 외부 service의 결과를 받아 view를 제공할 수도 있다. service가 plugin manifest나 bundle이 되어야 하는 것은 아니다. 브라우저 렌더러를 raw executable/RPC 응답으로 받지 않는다.

[SilverBullet Plugs](https://docs.silverbullet.md/Reference/Internals/Plugs)는 브라우저 Worker와 [명명된 syscall, hook, 필요한 권한 선언](https://docs.silverbullet.md/Reference/Internals/Plugs/Plug%20Reference)을 분리한다. 참고할 점은 “문법이나 JS 모듈을 공유한다”가 아니라 **권한이 드러난 좁은 호출 표면으로 통신한다**는 점이다. QS에서는 다른 언어 transport를 고르기 전에 요청/응답 값·버전·격리·취소에 대한 작은 conformance fixture를 먼저 만든다. [PIM route 분리](../features/pim-split.md)는 같은 경계에서 진행하되 기존 `/v1` 경로·인증·payload는 유지한다.
