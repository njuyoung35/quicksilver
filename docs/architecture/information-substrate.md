---
title: Information Substrate v0.4 — 인수 원장과 저장소 감사
status: observed baseline and pilot decisions
human_read_pct: null
---
# Information Substrate v0.4 — 인수 원장과 저장소 감사

고정한 기준은 로컬 `main` commit `1228c2408d4a28c47c265e9025f7ff24f4e88175`, Git tree `5fe7d69aea7b1906c99d2a030da10d34c0526076`와 이 위에 있던 문서 작업이다. 0.4가 `tree`로 표기한 `3d87452c…`는 이 checkout에서 `git cat-file -t`로 확인한 **commit**(로컬 `origin/main` 참조); 그 commit의 실제 tree는 `56f0ff89…`다. 0.2의 `97be4df…`도 별도 옛 기준이다. 승인 UX, web/headless, plugin/bundle/runtime/host의 위치를 바꾸지 않았다. 원본 ZIP(`sha256:6a2a262e625ccf11b605bfec0b47ded35e526faecad0a70787573e27878fe4d6`)과 내부 체크섬(바깥 24개/legacy 4개)을 검증했다. 원문과 57쪽으로 표기된 Gemini 연구 자료는 출처이고 공개 저장소에 반입하지 않는다.

## 이전 기록과 최신 판단

| 출처 | 이어갈 것 / 이어가지 않을 것 |
| --- | --- |
| **0.1, architecture handoff** | 해방·복구 가능성, 작은 core, host를 통한 교체 지점, 표현·일시 상태·정본의 분리. re-frame2 bridge/가변 UI 원문은 설계 자료이며 작동 증거가 아니다. |
| **0.2, refactoring handoff** | 승인 UX/커맨드/CLI/MCP·정본 보존, 순서·실패 테스트. 당시 경로·브랜치·CI 계획은 재실행하지 않는다. 실제 Workbench는 단일 앱의 Nexus이며 엔진 교체 API가 없다. |
| **0.3, continuity handoff** | §6–8의 기록/관측/독립 이력, §10의 **MRR / 사용자 표현 MRP**, §12–17의 fast/review/governed. 읽을 수 있는 Markdown이 최소 바닥이며 source/manifest/byte 복구는 소프트웨어의 생명과 분리한다. MRP라는 별도 포맷이 결정된 적은 없다. |
| **0.4 및 Gemini 원문** | 정보에 대한 read/write owner, 바이트·역할·revision·주소·복구의 명확한 차이를 반영. 원문의 CAS/EAVT 단일 정본, hash 일치=100% 이동, 자동 fork·YAML merge·비트 재현 주장은 현행 계약이나 최신 합의가 아니다. 실험의 가설로도 권한·누락·상충/복구를 먼저 확인한다. |

| 판정 | 인수할 내용 |
| --- | --- |
| **합의 (D01, D02, D04, D08, D10, D12)** | 표현 타입/도메인 타입/Logic/Constraint 네 층을 문서화; 전역 meet/join은 선결 아님; history/연산 책임 분리; 별도 Experience 엔진보다 공통 연산; Blob/Representation 우선; 원본 보존·Markdown-first·세 위험 경로. [Foundations](../foundations/theory/information-and-recovery.md) |
| **방향 (D03, D06, D07, D09, D11, D13)** | 가상 EAV와 물리 저장을 분리. ACE는 위치/진입점, 독점 partition 아님. 링크로 표현할 수 있는 lifecycle에는 머신 불필요. provenance가 필요한 결과만 기록. 안정 ID/주소·소속을 분리할 방향. |
| **구현 제안 / 실험 (D14, D16, D17)** | SQLite, EDN, DataScript, CAS, Git 등은 선택 실험. 권한과 snapshot/coverage, 두 번째 실제 provider에서 필요한 작은 projection port를 검증한다. 같은 mutable 속성에 경쟁 정본을 두지 않는다. P1에서 우선 파일 정본 유지. |
| **이론·미결정 (D05, D15)** | Context의 소유 범위, Virtual Space, FCA/LCA/타입 대수는 연구. Timebox(계획), Session(실제), Task(책임)의 향후 구분은 유지하되 별도 전이 엔진/Calendar 재설계 미착수. |

## 현행 저장 책임과 차이

| 정본 또는 책임 | 위치·연산·부하 | 이력·복구의 실제 경계 |
| --- | --- | --- |
| **Workspace/Space locator** | [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L11-L94), manifest와 `<root>/spaces.json`. 이름으로 읽고 부팅 때 합침. | 이름은 등록 주소이지 artifact identity가 아니다. “Space는 관리 경계”라는 설계 방향이 현재 사용자별 ACL을 뜻하지 않는다. |
| **파일 원문/표현** | [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L192-L260)가 경로로 Markdown 읽고 저장. 파일 CRUD/휴지통. 외부 편집은 실제 파일 정본을 바꾼다. | 파일 단위 temp/rename. revision history/expected disk revision/변경 감지 없음(기존 save). [Workbench save](../../apps/qs/src/qs/commands/builtin.cljs#L108-L137) 재조립 frontmatter나 EDN page read는 원본 바이트 복구 출처가 아니다. |
| **어휘/선언** | `Library/PIM.md`의 첫 EDN 블록 + `Library/Objects.md` + 코드 manifest. 파일 변경은 낮은 빈도·읽기 위주. | 파일 블록 digest / app definition snapshot / 실제 파일 바이트는 별개다. 범용 어휘 버전 전환·이전 해석/철회 ledger는 없다. |
| **관리 facts/links** | [`qs.pim`](../../packages/qs-pim/src/qs/pim.cljs#L126-L147)의 `.qs/pim/state.edn`, stable `[space-id record-id]`. 링크는 source record의 `[from relation to]`, 전이를 일부 guard. | PIM `rev:<uuid>` 및 `head-seq`는 PIM의 것. 유효 기간/출처가 독립된 temporal link store는 없다. `/v1/query`는 현 상태의 값들을 훑고, `at-seq`는 보존된 feed 범위의 읽기다. |
| **PIM transaction/receipt** | `.qs/pim/previews`, `.qs/pim/commits.edn`, `.qs/pim/transactions`. [계획/commit](../../packages/qs-pim/src/qs/pim.cljs#L576-L672). | state rename(미확정 receipt 표시) → feed append → receipt rename: 여러 파일 **ACID 아님**, 전원 장애/동시 다중 writer의 내구성 보장 없음. pending/receipt mismatch면 reconcile, 자동 재작성 금지. feed가 모든 중간 상태/의도를 담는 것은 아니다. |
| **PIM blob** | `.qs/pim/blobs` Space별 SHA-256 put/get; [코드](../../packages/qs-pim/src/qs/pim.cljs#L194-L218). | body 전체 buffering; range/stream 및 get rehash 없음, 동일 크기 기존 대응물 put에서 재검증하지 않음. 일반 파일 바이트와 새 P1 읽기는 이 저장소를 경유하지 않는다. |
| **Raw capture / 조회** | Time Inbox [`qs.objects/capture!`](../../plugins/qs-objects/src/qs/objects.cljs#L152-L199)는 `.qs/entries.edn`에 별도 append. `qs journal capture`는 PIM `:pim/capture`/receipt 별도 경로. | `.qs` 전체는 캐시가 아니다. `qs journal export`는 조건에 맞는 기록을 EDN으로 읽는 것, 자체 import나 전체 Space 백업이 아니다. 동시에 쓰도록 연결하지 않는다. |
| **파생 인덱스** | [Objects Inbox](../../plugins/qs-objects/src/qs/objects.cljs#L362-L422)는 페이지·타임엔트리 등으로 동기 투영. v1 `/objects`는 다른 PIM active record + page-name 표면. | 일부 “읽기”가 PIM 저장 디렉터리나 Objects 모델을 초기화한다. `:source/read` 후보에서 이를 호출해 빈 상태와 오류를 숨기면 안 된다. 지금 증분 엔진·cross-store snapshot 없음. |
| **UI/runtime** | 브라우저 atom의 draft 및 일부 local preference, 앱 소유 command token/trace. | unsaved draft를 파일 원문/커밋으로 취급하지 않는다. 디스크가 바뀌어도 pilot은 draft를 바꾸지 않는다. effect receipt/outbox/전역 replay 없음. |

**읽기 통합의 목표:** 여러 owner를 하나의 `[ref attr value]` 읽기 표면으로 다루되, 각 source의 version, 적용된 권한/coverage와 모호함을 남긴다. 예를 들어 `file/size`는 blob byte 사실, `file/path`는 locator, `review/status`는 해당 관리 record가 제공한다. 코덱의 heading처럼 파생되는 값의 provenance에는 원문·코덱 버전·선택 입력이 필요하다. 동일한 제목이 다른 owner에서 나왔다고 임의 덮어쓰지 않는다. 각 저장소의 writes/retention/백업·스냅샷 토큰은 독립이다. 한 물리 DB 공유도 별도 DB도 지금은 미선택이다.

## 이번 저장소에서의 방향 (2026-12-13)

v0.4의 D17은 여전히 PROPOSED지만, 이 저장소의 다음 실험 방향은 사용자가 정했다.

- **Git-backed revision**: 중앙 허브의 bare shadow Git(`.qs/revisions/git`)에 Markdown 스냅샷을 커밋한다. Markdown의 내용·내재적 속성은 파일/Git이, EAV는 외재적 속성이 맡는다. [Blob/representation](blob-and-representation.md#리비전동기화-방향-2026-12-13) · [구현](revision-git.md)
- **record는 PIM의 구현체 중 하나이고, EAV는 더 범용적인 읽기/쓰기 기판이다.** `rel`/`kind`를 최소 진입점으로 두고 연산 공간을 사례에 따라 펼친다. [EAV와 ref](../core/eav-and-refs.md)
- **EAV를 먼저 안정화하고 introspection을 만든다.** lifecycle/API reference 화면은 그 뒤에 EAV history와 함께 조회하는 방향으로 미룬다. [EAV와 ref](../core/eav-and-refs.md)
- **`qs-objects`의 EAV projection/index 기능은 코어 패키지 통합을 검토한다.** extractor는 plugin contribution으로 남기고, 아직 이동하지 않는다. [Package boundaries](packages.md#direction-2026-12-13)
- **ACE는 물리 partition이어도 된다.** 코어는 그 경계를 규정하지 않고 ACE 프레임워크는 plugin 수준에서 조작적으로 지원될 수 있다. [Context/ACE](../foundations/theory/context-and-navigation.md#ace와-lhs)
- **LHS는 전역 탐색, RHS는 현재 맥락**으로 두고 RHS를 최소화한다. [디자인 원칙](../foundations/theory/architecture-principles.md#탐색-표면--lhs는-전역-rhs는-현재-맥락)
- 실험은 **monospace**에서 한다. `docs/`는 개발 중 계속 변하므로 fixture로 쓰지 않는다. [연구 백로그](../research/open-questions.md)

## 실행 순서와 남은 결정

1. **P0** — 합성 fixture로 계약 11/11, 서버 smoke 80, CLI 24, 실제 Journal capture/restart/native backup copy 테스트 확인. 기존 브라우저 CI에 남아 있던 이전 앱 경로는 `apps/qs`로 맞췄다. 이 결과로 전원 장애·운영 백업을 보장하지 않는다. 판정 기준은 [저장소 토폴로지](store-topology.md)다.
2. **P1 첫 슬라이스** — [file observation + MRR](file-observation.md), [Blob/Representation 경계](blob-and-representation.md). 명시적 선택, bounded file read, 기존 RHS/CLI/MCP, offline verify/diff/복구. 기존 Space에 저장하거나 앱을 재배포하지 않는다. 읽기 설정 제거로 끌 수 있다.
3. **Git revision** — monospace에서 bare shadow repo, Markdown snapshot, log/show/changes, receipt를 검증한다. 그 다음 managed 감지와 author 귀속을 붙인다. 기존 파일 정본과 `/v1` 계약을 유지한다. [외부 파일 변경](../host/file-reconcile.md) · [구현 순서](store-topology.md#구현-순서--s1s12를-동시에-만들지-않는다)
4. **EAV projection과 introspection** — `rel`/`kind` 최소 진입점, rebuild 가능한 datom projection, 그 다음 EAV history·API reference를 LHS 탐색 영역에서 조회한다. 안정 artifact ref와 명시적 rebind, A→B→A의 보존 revision은 이 단계의 별도 gate다. [EAV와 ref](../core/eav-and-refs.md)
5. **그 이후** — 로컬 EAV가 안정된 뒤 Tier 0/2 동기화, [Context/ACE](../foundations/theory/context-and-navigation.md), [Timebox](../features/timebox.md), lifecycle/외부 효과. 엄밀한 lattice/ontology, CRDT/원격 merge, 전역 MRR/retention, 생산 데이터 변환은 보류. 미해결 질문은 [연구 백로그](../research/open-questions.md)에 있다.
