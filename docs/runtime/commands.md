---
title: Runtime — command invocation과 취소
status: current inventory
human_read_pct: null
---
# Runtime — command invocation과 취소

**지금의 런타임은 앱 수명주기, 즉시 실행되는 command, 협력적 취소까지다. 범용 `Task` 실행기·작업 큐·mini OS는 아니다.** [사람이 작성한 command 명명 노트](../architecture/commands.md)와 달리 이 문서는 현재 호출 경로를 설명한다.

## 실제 연산

| Namespace | 함수 | 역할 |
| --- | --- | --- |
| [`qs.command.catalog`](../../packages/qs-base/src/qs/command/catalog.cljc) (base) | `index`, `metadata`, `namespaces` | namespaced 문자열 ID 검증·중복 방지, 팔레트/전송용 메타데이터 |
| [`qs.commands`](../../packages/qs-runtime/src/qs/commands.cljc) | `create!`, `invoke!`, `execute!`, `cancel-request!`, `metadata`, `namespaces` | app당 catalog/active map. endpoint에서 직접 lookup/실행; nested `execute!`는 같은 context/token 공유 |
| [`qs.cancellation`](../../packages/qs-runtime/src/qs/cancellation.cljc#L12-L54) | `source`, `token`, `cancel!`, `cancelled?`, `on-cancel!`, `throw-if-cancelled!` | `CancellationToken` / `CancellationTokenSource` 프로토콜. Registry 프로토콜이 아니다. |
| [`qs.runtime.application`](../../packages/qs-runtime/src/qs/runtime/application.cljs) | `create`, `compose!`, `own!`, `record!`, `inspect`, `stop!` | 획득 자원 disposer, 역순 cleanup, 실행 중 최근 trace 최대 64개 (stop 시 비움) |

1. `invoke!`가 app이 살아 있고 동명 request가 진행 중이 아닌지 검사한다. request ID가 없으면 만든다. 새 token source를 `:active`에 넣고 `:running` trace 후 handler를 **즉시** 호출한다. 동기 값 또는 thenable을 받는다.
2. `cancel-request!`는 진행 중 ID를 찾아 이유 `:requested`를 설정한다. app을 정지하면 활성 source를 `:application-stop`으로 취소한다. 첫 이유가 유지된다. 등록된 `on-cancel!` 콜백은 등록 순서로 그 호출에서 동기 호출된다(동기 예외는 삼킨다). disposer는 취소가 콜백 목록을 캡처하기 전에만 등록을 해제한다. 이미 취소된 token에 새로 구독하면 즉시 이유를 받는다.
3. handler는 안전한 지점에서 token을 확인하거나 직접 abort 가능한 I/O와 연결해야 한다. 런타임은 진입 전과 **정상 결과** 고정 직전에 취소를 확인한다. 예외/Promise reject는 `ex-data`의 `:cancelled` 플래그로 별도 분류하므로 취소와 일반 에러가 경합하면 실패로 끝날 수 있다. settle 후 active에서 빼고 `:succeeded`/`:cancelled`/`:failed`를 기록한다. 취소 응답은 handler가 끝났다는 확인이 아니다.
4. 이미 한 저장은 되돌리지 않는다. 동기 Node I/O/CPU 작업은 중간에 인터럽트되지 않고, 스스로 settle하지 않는 Promise는 취소만으로 끝나지 않는다. `:cancelable`은 현재 catalog 메타데이터이지 런타임 강제 여부가 아니다.

[Workbench HTTP adapter](../../apps/qs/src/qs/workbench/host.cljs#L123-L151)는 `POST /api/commands`와 `POST /api/commands/cancel`을 연다. [제품 클라이언트](../../apps/qs/src/qs/ui/workbench/http.cljs#L16-L29)는 request ID를 보내지만 일반 command의 cancel 호출/`AbortController` 연결은 아직 없다. [반환 effect 처리](../../apps/qs/src/qs/ui/workbench.cljs#L151-L251)는 `store/patch`, `history/push`, `overlay/open` 같은 앱 내부 문자열을 해석한다. 서버가 이미 수행한 I/O의 undo나 새로운 plugin effect 등록은 제공하지 않는다.

## ‘큐’와 ‘Task’는 별개다

- Node 이벤트 루프/Promise 순서가 있다고 QS job queue가 있는 것은 아니다. 우선순위, backpressure, 재시도, 타임아웃, durable job, worker pool이 없다.
- [`qs.ui.scheduler/create`](../../packages/qs-ui/src/qs/ui/scheduler.cljs)에는 root당 `requestAnimationFrame` 하나를 예약하는 **렌더 합치기**가 있다. command 스케줄러나 PIM 큐가 아니다.
- [`qs.pim.task/plan`](../../packages/qs-pim/src/qs/pim/task.cljc#L37-L101)은 Capture→관리 Task 파생과 `open → done` 전이 규칙이다. 사용자 업무 상태를 다루며 `/v1` preview/commit이 권위를 가진다. 실행 중 job의 성공과 `Task done`은 서로 말해 주지 않는다.

먼저 [페이지별 투영 무효화](execution-paths.md)에서 필요한 coalescing, stale 결과 폐기, dispose를 관찰한 뒤, 두 번째 실제 소비처가 생기면 좁은 **job** 추상화를 논의한다. `enqueue/latest`, `cancel`, `inspect`는 후보 이름일 뿐이다. 데이터 Task, 작업 큐, UI dispatch를 합치거나 re-frame2 전부를 재구현할 이유는 없다.
