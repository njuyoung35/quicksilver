---
title: 미결정 질문과 연구 백로그
status: open questions
human_read_pct: null
---
# 미결정 질문과 연구 백로그

증거 없이 실행 코어를 확장하지 않는다. 우선순위는 v0.4의 제안이며 약속된 일정이 아니다. 결정이 나면 [ADR](../adr.md)로 옮기고, 여기서는 질문과 실험만 남긴다.

## 2026-12-13 결정 — Git-backed revision store

- **정본 방향은 Git 기반 revision store다.** Markdown 페이지는 중앙 허브의 bare shadow Git(`.qs/revisions/git`)에 스냅샷으로 커밋한다. Git 객체는 content-addressed이지만, working copy·PIM·EAV를 하나의 DB로 합치지 않는다.
- **Markdown의 내용과 내재적 속성**(바이트에서 확인되는 것)은 **파일 및 Git revision 계층**이 관리한다. **EAV는 외재적 속성**을 다룬다. Markdown 본문을 EAV 값으로 이중 보존하지 않는다.
- Git은 중앙 허브만 소유한다. 클라이언트는 Git을 모르고, 이후 기기 동기화는 Git commit이 아니라 `sync_seq`/파일 상태 계층으로 분리한다.
- 비문서·대용량은 filter로 제외하고, LFS-like 정책은 실제 수요가 생길 때 store별로 검토한다. “모든 바이트를 Git에”가 아니다.
- 파일 변경은 **배치/transaction 단위 snapshot**으로 추가한다. 자동 병합·CRDT·원격 sync는 이 단계 뒤다.
- 실험 대상은 **monospace**다. `docs/`는 개발 중 계속 변하므로 fixture로 쓰지 않는다.
- 아직 정하지 않은 것: managed debounce/sweep 값, retention/GC, filter 문법, 대용량 파일 경계, author attribution, 복원 시 파일과 EAV의 순서.

## 질문

| 우선 | 질문 | 실험 / 결정 |
| --- | --- | --- |
| P0 | 현재 file/record/page/link/revision의 실제 authority는? | 저장소 inventory + crash/restart, path→ref mapping |
| P0 | **Git snapshot**의 범위·필터·보존 정책은? | monospace에서 빈도/용량/diff/restore 측정; `.gitignore`/LFS-like 경계 |
| P0 | content revision·vocabulary·relation·operation history의 저장 단위/retention은? | store별 workload와 failpoint, metadata atomic unit ADR |
| P0 | blob의 범위, MIME/codec, external identity, backup은? | [P1 경계](../architecture/blob-and-representation.md) test, original/derived/mirror lifecycle |
| P1 | Context는 무엇을 소유하며 Space/Virtual Space와 어떻게 연결되는가? | [saved context](../foundations/theory/context-and-navigation.md), ACL/creation default |
| P1 | 실제 EAV query adapter와 물리 DB 선택은? | EDN vs indexed DataScript vs SQLite read/write 측정 |
| P1 | Timebox의 계획/실행/시간 자원 의미는? | [Calendar UX 후보](../features/timebox.md), 기존 어휘 호환, interval 정책 |
| P1 | 링크/표현식으로 lifecycle을 얼마나 압축할 수 있나? | [pinned/live reference](../foundations/theory/links-lifecycle-effects.md), review validity |
| P1 | 외부 효과 ctx와 receipt의 최소 보존 범위는? | pure scaffold + effect outbox, unknown outcome/replay |
| P2 | Experience 조합의 공통 계약은 실제로 무엇인가? | 두 실제 기능 조합, conflict matrix, adoption/upgrade |
| P2 | meet/join REPL/연구 plugin이 필요한가? | 내장 set/query vs 선택적 FCA/LCA 비교 |
| P2 | Vocabulary fold/unfold bridge는 언제 유익한가? | legacy tag/cite 예, residual과 snapshot 비교 |
| P2 | revision/alias retention과 privacy purge는? | MRR + pin GC + tombstone, 삭제 정책 |
| P3 | 건강도/지식 지도 분석이 재분류 판단을 돕는가? | synthetic data의 static/temporal 지표, 사용자 opt-in |
| P3 | multi-tenant replication/CRDT/federation은? | 실제 협업 요구와 실패·충돌 정책 |

관련 ADR 후보: Store topology & authority, Blob/representation, Stable Page identity, Vocabulary evolution, Context & navigation, Temporal links, Operation/effects, Timebox, Experience composition, Query backend, Recovery & retention. **한꺼번에 확정하지 않는다.**

## 참고 연구의 방향

ANSI-SPARC와 데이터 독립성, Semantic File Systems, Ferré/Ridoux의 LIS/LCA, Ganter/Wille FCA, conexp-clj, Datomic/DataScript, Git/CAS, OCFL/PREMIS, W3C PROV, IFLA LRM, BFO, bidirectional lens, Lamport clock, event sourcing/outbox, iCalendar/interval algebra. 각각은 **비교 근거이며 기술 선택이 아니다.**

Gemini 원문의 LogFun 타입명, ‘완비성’과 Clojure 구현 부재 주장, PKM 내부 구현 정보, 외부 편집 자동 판정의 확실성은 독립 검증이 필요하다. 0.1–0.3의 출처 원장도 참고하되, 새로 연구할 때는 공식 문서/논문/정확한 버전을 확인해 ADR에 연결한다. 개인 원문과 57쪽 연구 자료는 저장소에 반입하지 않는다.

## 현재 답이 정해진 것

- [D01/D02](../architecture/information-substrate.md#이전-기록과-최신-판단): 네 층을 문서화하고, meet/join은 runtime 선결이 아니다.
- [D03/D04](../architecture/store-topology.md): 가상 EAV와 물리 저장을 분리하고, store별 이력/불변식을 따로 본다.
- [D10/D12](../architecture/blob-and-representation.md): Blob/representation을 먼저, Markdown-first MRR/MRP와 원본 보존.
- [D08](../foundations/theory/links-lifecycle-effects.md): Experience는 새 타입 우주가 아니라 기존 조합으로 시험한다.
