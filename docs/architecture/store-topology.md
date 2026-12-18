---
title: 저장소 토폴로지와 권위
status: observed baseline and design boundary
human_read_pct: null
---
# 저장소 토폴로지와 권위

**“정본은 하나”를 Space 전체에 적용하지 않는다.** `authority(key)`가 정한다. 예: `(space, artifact, representation-role, content)`는 파일 provider, `(space, artifact, review-status)`는 PIM, `(space, attr, definition)`은 어휘다. 복제본·질의 인덱스·캐시는 자동으로 정본이 되지 않는다. 같은 mutable 속성에 쓰기 가능한 mirror가 둘이면 하나의 논리 소유권과 명시적 reconcile 규칙이 필요하다.

이 문서는 v0.4 `architecture/01-store-topology.md`의 **설계 경계**를 현행 코드와 구별해 적는다. 실제 위치·실패는 [v0.4 인수 원장](information-substrate.md#현행-저장-책임과-차이)에 있다.

## 후보 store와 최소 계약

v0.4의 S1–S12는 *구현된 모듈 목록*이 아니라 책임 후보와 그 불변식이다. 지금 일부만 존재하고, 하나의 registry·job scheduler·plugin syscall로 통합되어 있지 않다.

| 후보 | 최소 연산 후보 | 반드시 확인할 불변식 / 실패 |
| --- | --- | --- |
| S1 정의/어휘 | resolve, define, relabel, deprecate, validate, evolve, diff | 안정 attr ID, 정의의 owner, 이름 충돌/타입 호환, 이전 definition 해석 |
| S2 관리 facts | get, scan, assert/retract 또는 create/patch/tombstone, query, commit | 권한, schema, cardinality, revision compare-and-set, atomic 범위, stable ref |
| S3 링크/관계 | assert-link, end/revoke, resolve, inverse, valid-at, support | source/target 의미, interval 정책, ambiguous refs, support 철회가 다른 support를 지우지 않음 |
| S4 raw capture | capture, append, correct, range, aggregate | raw capture 손상 금지, recorded/occurred 구별, 중복 import 명시 |
| S5 revision | create-revision, diff, set-head, fork, merge | **revision ≠ digest**, parent 존재/권한, head CAS, conflict head 보존 |
| S6 blob | put, get(range), stat, verify, pin/unpin, gc | digest 확인, 부분 기록 object 비노출, active root/lease, corrupt/missing 명시 |
| S7 locator | locate, observe, match, detach, reconcile, materialize | locator ≠ identity, 관측 vs 확정 mapping, base token, 파괴적 추정 match 금지 |
| S8 operation/effect | prepare, commit-receipt, enqueue, claim, ack, retry, inspect | op-id/idempotency, stale 거절, 중복 local commit 금지, 외부 결과 unknown 가능 |
| S9 파생 projection | project, query, subscribe, rebuild, invalidate | 파생 결과의 출처/coverage, 권한 상승 금지, rebuild가 정본 변경 금지 |
| S10 개인 view 상태 | pin, unpin, save, restore, reset | view-local, hide ≠ delete, 복구 범위 명시 |
| S11 실행 자원 | start, stop, dispatch, cancel, dispose | 자원 소유권, 늦은 응답/정리, 휘발성이 정본 아님 |
| S12 보존/복구 | freeze, export, verify, restore | scope + manifest, checksum, 누락, restore 시험, 보편 replay 주장 금지 |

현재 구현과의 대응: 파일 원문은 [qs.spaces](../../packages/qs-base/src/qs/spaces.cljs#L192-L260), 관리 record는 [qs.pim](../../packages/qs-pim/src/qs/pim.cljs#L126-L147), capture는 Objects Time Inbox와 PIM Journal 두 경로, projection은 [Objects index](../../plugins/qs-objects/src/qs/objects.cljs#L362-L422), 읽기 pilot은 [file observation](file-observation.md)이다. S3의 독립 temporal link store와 S5의 보존 revision graph, S8의 durable outbox는 **없다**.

## 정본 정책 방향 (2026-12-13)

- **Markdown은 중앙 허브의 Git shadow repo로 리비전을 관리한다.** Git 저장소는 `<space>/.qs/revisions/git`의 bare repo이며, Space 루트에 `.git`을 만들지 않는다. Git 객체는 content-addressed이지만, working copy·PIM·EAV를 하나의 DB로 합치지 않는다.
- **Markdown의 내용·내재적 속성**은 파일 작업 사본과 Git revision이 관리하고, **EAV는 외재적 속성**을 다룬다. 같은 Markdown 본문을 EAV에 이중 보존하지 않는다.
- 첫 단계는 `*.md`/`*.markdown`만 추적한다. 비문서·대용량은 filter로 제외하고, LFS-like 정책은 실제 수요가 생길 때 store별로 검토한다.
- 파일 변경은 감지 후 **배치/transaction 단위 snapshot**으로 추가한다. watcher 이벤트 자체를 domain commit으로 취급하지 않는다.
- `manual` → `managed` 순으로 연다. `Unmanaged`, 원격 Git sync, CRDT는 후속이다. **Git은 중앙 허브만 소유**하며 클라이언트는 Git을 모른다. 세부는 [Blob/representation](blob-and-representation.md#리비전동기화-방향-2026-12-13)와 [Git revision 구현](revision-git.md)에 있다.

## 구현 순서 — S1–S12를 동시에 만들지 않는다

각 단계는 이전 단계의 정본을 바꾸지 않고, synthetic fixture와 **monospace**에서 검증한 뒤 다음으로 간다. `docs/`는 개발 중 계속 변하므로 fixture로 쓰지 않는다.

| 단계 | 범위 | 종료 조건 |
| --- | --- | --- |
| **0. 관측/복구** (S7/S6 read, S12) | 파일 1건 digest·locator·bytes, offline export/verify/restore | [P1 pilot](file-observation.md) 통과. 쓰기·이력 없음 |
| **1. Git revision 기층** (S5/S6) | Markdown snapshot, bare shadow repo, manual snapshot, log/show/changes | monospace에서 snapshot·복원·용량 측정; 기존 파일 정본 유지 |
| **2. 변경→op** (S7/S8/S4) | 변경 감지·디바운스·배치, expected-write/author 귀속, idempotent op, receipt | 재시작·중복·누락에서 op가 한 번만 반영; watcher 누락 fallback |
| **3. EAV projection** (S1/S2/S9) | `rel`/`kind` 최소 진입점, datom, extractor version, rebuild | projection 삭제 후 재구축이 같은 질의 결과; 원본 불변 |
| **4. introspection** (S9/S10) | EAV history·API reference를 LHS 탐색 영역에서 조회; RHS 최소화 | 같은 ref가 여러 view에 보여도 정본·권한 불변 |
| **5. 동기화** (S8/S12) | 로컬 우선, 그 뒤 Tier 0/2 후보. 원격 merge/CRDT는 보류 | offline 복귀·충돌에서 데이터 유실 없음 |
| **6. lifecycle/API** (S3/S11) | 링크 유효기간, 외부 효과, managed Task 확장 | 실제 사례 두 개가 공통 seam을 보일 때만 |

**게이트:** 각 단계는 (a) 기존 `/v1`·파일·PIM 계약 유지, (b) 실패 시 이전 단계로 되돌릴 수 있음, (c) 데이터 전면 migration 없이 시작, (d) [관측·복구](../foundations/theory/information-and-recovery.md)의 바닥을 깨지 않음을 확인한다. S3/S10/S11은 **S1–S9보다 뒤**다.

## 가상 EAV와 물리 저장은 별개

```text
Space / Context selection
  → resolve authority + authorization
  → pin available source revisions
Provider A (PIM) ─┐
Provider B (files) ├─ projection / normalize refs → query/index → views
Provider C (links) ┤
Provider D (vocab) ┘
  ↑ mutation request → plan → owner-specific commit
```

- 조회 결과는 값만이 아니라 필요한 경우 `source-revisions`, `coverage`, `staleness`, `diagnostics`를 포함한다. `unloaded`, `forbidden`, `unknown`, `unsupported`, `not-found`를 구별하고, forbidden의 존재 자체를 숨겨야 하는 caller도 고려한다.
- 모든 결과를 메모리로 모으지 않는다. source filter/pagination pushdown, 필요한 대상만 지연 로드, 큰 bytes는 Blob handle로 읽는다.
- 서로 다른 store의 revision token은 비교 가능한 timestamp가 아니다. **coherent cut을 실제로 고정할 수 있을 때만** snapshot이라 부르고, 아니면 best-effort observation이라고 표시한다.
- 한 논리 행으로 PIM record와 Markdown heading을 함께 볼 수 있어도, heading의 정본은 파일이고 Task 상태 전이는 PIM의 것이다.

## 다중 저장소 변경과 실패

공통 operation이 여러 책임을 건드려도 하나의 트랜잭션 DB로 합칠 필요는 없다. 같은 owner의 핵심 불변식을 먼저 한 atomic unit에 두고, 나머지는 단계와 receipt로 처리한다.

1. Blob put을 검증·내구화하고 아직 head를 바꾸지 않는다.
2. owner에서 expected revision을 확인한 뒤 head와 receipt를 가능한 한 같은 atomic unit으로 확정한다.
3. query/index에 committed change를 발행한다. 실패하면 rebuild/outbox retry. 정본은 남는다.
4. filesystem mirror materialize는 독립 효과다. 실패해도 새 head를 몰래 되돌리지 않고 상태/진단을 표시한다.

Blob put 직후 crash는 orphan을 만들 수 있으므로 grace/pin/GC 정책이 필요하다. metadata 없는 blob을 즉시 삭제하지 않고, head가 missing blob을 가리키면 degraded/repair로 표시한다. 외부 효과는 rollback 불가이며, **결과가 알려지지 않은 상태**도 관리 대상이다. 현행 PIM의 state → feed → receipt는 [여러 파일에 걸친 ACID가 아니다](information-substrate.md#현행-저장-책임과-차이).

## 채택하지 않은 것

- **Git/CAS를 모든 store의 단일 정본/전역 DB로 합치는 것**, 전역 mutable registry, 범용 job 큐, 분산 2PC/CRDT/Saga의 선제 도입. Git revision 방향은 Markdown history의 기층을 뜻하며, 파일 작업 사본·PIM record·권한 store를 하나의 저장소로 합치는 결정이 아니다.
- 모든 store에 공통 clock·snapshot·replay를 가정하는 것.
- `.qs/` 전체를 cache로 분류하는 것. 일부는 사용자 데이터이고 일부만 재구축 가능하다.

물리 backend 비교(기존 Markdown+EDN, SQLite 단일/분리, 별도 파일 store)는 [인수 원장](information-substrate.md)의 P1 관측과 위 Phase 1–2 증거 이후로 미룬다. adoption 조건과 측정 항목은 v0.4의 표에 있으며, 아직 측정값이 없다.
