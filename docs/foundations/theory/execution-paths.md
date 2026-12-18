---
title: Cold / warm / hot — 실행과 파생 데이터의 수명
status: foundation and research
human_read_pct: null
---
# Cold / warm / hot — 실행과 파생 데이터의 수명

**Foundations의 비용/수명 모델이다.** 상태와 전이를 설명하는 그림이지 상태머신 라이브러리나 새 런타임을 도입하자는 문서가 아니다. *Cold / warm / hot*은 패키지의 이름이 아니라 **어떤 입력이 무엇을 얼마나 자주 다시 계산시키는가**에 대한 비용·수명 구분이다. 같은 `qs-ui`에도 cold compile과 hot DOM commit이 공존할 수 있다.

[상태 전이 그림 (SVG, 저장소에서 열기)](../../runtime/diagrams/substrate-paths.svg) · [현행 API](../../architecture/platform-api.md) · [Markdown LoD와 index](../../features/markdown-objects.md)

## 어디서 비용을 내는가

| 경로 | 트리거와 산출물 | 누가 소유하나 | 다시 만드는 단위 |
| --- | --- | --- | --- |
| **Cold: composition compile** | 부팅, 선택/권한/문법 변화 → 검증된 선언, binding, `generation g`, lookup·dependency table | **core**는 값/참조를 검증. **runtime**은 generation 채택·자원 소유. **host**는 읽기/권한/구현 연결. **UI**는 renderer plan을 컴파일 | 영향받는 조합. cursor·키 입력에는 호출하지 않는다. grammar fingerprint가 같으면 텍스트 parse cache를 보존할 수 있다. |
| **Warm: projection build** | space 열기, save/외부 파일 변경, config 변화 → 적용 가능한 UI 배치 및 page summary·edges·index shard | **base**의 page 모델과 기능별 extractor/projector; **runtime**은 무효화/작업 수명; **host**는 저장·watch 및 선택한 cache backend; **UI**는 plan 소비 | UI는 같은 scope/config의 결과 재사용; index는 우선 page/projector 단위. schema/dialect 변화는 영향을 받는 범위만 별도 backfill. |
| **Hot: interact / paint** | 키, cursor, focus, scroll, 토글 → 현재 doc의 syntax delta, selection, visible preview, UI frame | **UI/Workbench** + editor adapter. **runtime**은 필요한 명령만 호출 | 열린 document/range/frame; 탭의 draft는 document version 소유. 전체 Space scan, manifest 재검사, 원격 callback은 넣지 않는다. |

현재 코드가 이미 세 경로를 완성한 것은 아니다. [P1 관측](../../architecture/file-observation.md)은 한 경로 재확인과 작은 diff일 뿐, warm 색인이나 epoch를 도입하지 않는다. 이 모델은 [fast/review/governed와 구분](information-and-recovery.md)된다. `legacy-plan/read-plan`은 boot에서 한 번이지만 [`qs.workbench/payload`](../../../apps/qs/src/qs/workbench.cljs#L187-L200)는 config와 enabled view를 요청마다 다시 조립한다. [`qs.objects/inbox`](../../../plugins/qs-objects/src/qs/objects.cljs#L362-L417)는 페이지를 매번 읽는다. [`qs.ui.scheduler`](../../../packages/qs-ui/src/qs/ui/scheduler.cljs)는 이미 frame 예약을 합치지만, 이것은 warm 문서/index cache가 아니다.

## 상태 전이 세 개

세 경로는 하나의 전역 `status`가 아니다. **`g`(composition generation)**, **`d`(편집기 draft version)**, **`r`(저장 원문 revision)**, **index watermark**가 각각 있다. `d`는 edit session 안에서만 유효하다. composition의 변경과 새 파일의 저장은 서로 다른 무효화 원인이다.

| 대상 | 현재 → 사건 → 다음 | 조건/실패 처리 |
| --- | --- | --- |
| Cold: composition | `unbound` 또는 `ready(g)` → 시작/선택 변경 → `validating(g′)` | definition·scope·필수 binding을 실패 없이 모두 확인한 후보만 한 번에 `ready(g′)`로 전환. 부팅 실패는 `unbound` + 진단; 이미 동작 중이면 아직 권한 있는 이전 조합만 유지. 새 `g` 남기고 이전 instance dispose. |
| Hot: editor | `ready(d)` → input → `dirty(d+1)` → incremental parse/visible render → `preview(d+1)` | 그 순간의 `d,g,instance`만 사용. 어긋나거나 예산 초과면 원문 fallback; partial parse는 “아직 준비 안 됨”이지 내용 삭제가 아니다. 다음 입력은 최신 draft를 즉시 갱신한다. |
| Save 경계 | `dirty/preview(d)` → save 성공 → `saved(r)` | 저장 성공 또는 확인된 외부 파일 변경만 warm index 입력. save 실패는 draft를 유지한다. 저장 응답 뒤에 새 draft가 이미 있으면 dirty 상태는 유지된다. |
| Warm: projection | `absent/current` → 새 `r` 또는 영향 있는 `g` → `pending` → `building` | 같은 source/projector에 대기 중인 것은 최신 입력으로 합친다. `current`가 있다면 같은 scope/호환 스키마일 때만 **stale** 표기를 붙여 읽기 가능. |
| Warm: publish | `building(r,g)` → 결과 → `current(r,g)` **또는** `discarded`/`failed` | publish 직전 source revision, projector 버전, generation/권한이 여전히 맞는지 확인한다. 오래된 작업은 결과를 버리고 최신 것만 실행; 실패는 원문을 건드리지 않고 오류/갱신 시점을 관찰 가능하게 한다. |
| Retire | plugin off, scope 교체/권한 철회, close/stop → `retired` | UI mount/구독·작업 소유권을 정리. 플러그인이 제공한 기능과 권한 없는 projection은 즉시 숨기고, 늦게 온 결과의 표시/commit을 받아들이지 않는다. 기존 파일·PIM 레코드는 삭제하지 않는다. |

## 캐시의 경계와 교체

정확성 기준은 **같은 원문·버전·권한에서 증분 결과가 전체 재계산과 일치한다**는 것이다. 합쳐도 되는 것은 재생성 가능한 invalidation이지, 저장 요청/사용자 편집 자체가 아니다. 직전 스냅샷의 stale 표시는 성능 정책이고, 권한 판정은 여전히 현재 기준이다.

- **정의/renderer:** plan lookup은 `generation, point, id`로. `view/type`과 그 구현을 bind하는 것은 cold, `type`으로 실제 renderer 찾기는 hot. 실제 요청에 필요한 props만 넘긴다. `:views` 선언, cache, live view instance는 같은 레지스트리가 아니다.
- **UI 배치:** `(profile/plan generation, space, viewer/policy scope, relevant config revision, device class)`를 키 후보로 둔다. focus/cursor/viewport는 local state여서 서버 배치를 다시 만들지 않는다. 권한이 다른 두 사용자에게 같은 materialization을 재사용하지 않는다.
- **Object Index:** `(space, source locator, projector-id, input revision, parser/projector versions)`와 활성 조합/권한 연결. source+projector의 이전 row/edge를 **원자적으로 교체하는 단위**를 먼저 정의한다(삭제의 결과는 빈 shard). 초기 구현은 in-memory로 충분하다. 재시작/대용량 필요가 생기면 같은 `replace/read/watermark` 계약 뒤에서 persistent cache(예: Node SQLite 또는 브라우저 IndexedDB)를 비교한다. 이 선택은 페이지/PIM 정본을 옮기는 결정이 아니다. plugin off는 예전 cache를 삭제할 때까지 기다려 기능을 숨기는 것이 아니다.
- **성능 확인:** 이전 값 재사용과 revocation은 다른 문제다. 비활성/권한 철회 때는 stale read도 금지한다. 한 페이지 편집이 다른 페이지를 다시 읽는 수, preview 갱신 시간(p95), save→index lag, superseded 결과 폐기 수를 synthetic space 두 크기에서 측정한다. 숫자 SLA와 공용 job 큐는 그 전에는 정하지 않는다.

## 두 트랙의 첫 검증

| 기능 트랙 | 함께 발전시키는 API | 완료 증거 |
| --- | --- | --- |
| **Outline** (Markdown heading → 읽기 전용 pane) | 선언 owner, 기존 shell에서 renderer 하나를 bind/lookup, version이 있는 페이지 read port, 범위 inspector | 선택 해제하면 pane/handler가 없고 원문은 유지. new renderer 때문에 Workbench의 중앙 `case`를 추가할 필요가 없다. |
| **Backlinks** (같은 parser의 참조 사용) | page별 projection replace/invalidate, read-query + watermark, bounded background 작업 | 한 파일 save/delete만 영향. 늦은 결과와 다른 Space 결과는 적용 안 됨. cold rebuild와 incremental 결과가 일치. |
| **Markdown checkbox / table** | 타입별 extraction·검증·preview 및 명시 command; 공용 port 재사용 | checkbox가 원문 1회 undo 가능한 편집으로 바뀜; 관리 PIM Task는 계속 `/v1` 전이. table widget 없이도 순수 Markdown 유지. |

이후 [호스트의 PIM direct import 분리](../../features/pim-split.md)는 기존 계약을 보존하는 별도 slice로 진행한다. 영속 timeline, domain statechart 엔진, 일반 third-party lifecycle은 이 세 검증의 선행 조건이 아니다.
