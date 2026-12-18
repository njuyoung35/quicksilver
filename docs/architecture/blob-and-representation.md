---
title: Blob, Artifact, Revision, Representation, Locator
status: PILOT boundary
human_read_pct: null
---
# Blob, Artifact, Revision, Representation, Locator

**P1의 중심 문서.** [파일 관측 슬라이스](file-observation.md)가 실제로 구현한 경계와, 아직 구현하지 않은 경계를 나눈다. v0.4는 Blob/물리 표현을 높은 우선순위로 두되(D10), CAS(내용 주소 저장소)를 이론적 의무로 만들지 않는다. 파일 정본을 유지한 채 fixture에서 비교한다.

| 용어 | 질문 | 이번 pilot의 답 | 아닌 것 |
| --- | --- | --- | --- |
| **Blob** | 어떤 정확한 바이트열인가? | 관측한 원본 바이트, `sha256:…`와 길이. 서버 blob store에 복사하지 않음 | 문서 identity, 파일 경로, revision |
| **Artifact** | 어느 논리 문서/대상인가? | 일반 파일에는 안정 ref가 없어 `nil` | digest, 현재 경로, 관측 ID |
| **Revision** | 그 대상의 어느 판인가? | 보존된 revision graph 없음 → `nil`. 관측마다 별도 `observation-id` | digest, transaction seq, 파일 mtime |
| **Representation** | 어떤 역할·형식으로 읽는가? | 파일 정본의 `:original` 하나. format은 확장자 힌트(`text/markdown`, `application/pdf`, `application/octet-stream`) | 파생 thumbnail/PDF, 원본 자체 |
| **Locator** | 어디서 관측했는가? | 등록된 Space 이름 + 상대 경로 | 안정 ID, 소속, 진위 |

핵심 불변식: **동일 digest ≠ 동일 Artifact**, **revision ≠ digest**, **locator 변경 ≠ identity 변경**, **관측 ≠ 보존 revision**. `A → B → A`를 모두 읽으면 세 관측과 두 digest가 남지만, B를 읽지 못했다면 B를 복원하지 못하고 세 revision이 있었다고 주장하지 않는다.

## 예: PID.md가 편집되었을 때 (v0.4의 목표 모델)

```text
Artifact E42 (논리 문서)
  Revision R1 → Representation original → Blob H1
  Revision R2 (parent R1) → original → Blob H2
  Revision R3 (parent R2) → original → Blob H1
Locator /Atlas/PID.md → current working copy (R3)
Derived PDF → 별도 representation/Blob H3, source R3
```

이 그림은 *관리되는 artifact*의 목표다. 현재 일반 Markdown은 file-authoritative이므로 R1–R3가 저장되어 있지 않다. 1차 슬라이스는 H1/H2/H1을 **관측**하고, R3 같은 revision은 실제 저장 provider가 생길 때만 만든다. PDF 파생본은 원본과 수정 가능성이 다르며, 외부 PDF에 ID를 심으려고 바이트를 바꾸지 않는다.

## 정본 정책은 representation별로

| 정책 | 흐름 | 적합한 용도 | 현재 QS |
| --- | --- | --- | --- |
| **File-authoritative** | 파일이 현재 원문, QS는 관측/digest/파생 index | 기존 Markdown, 외부 편집기 | 일반 페이지·이번 pilot |
| **Managed/CAS-authoritative** | immutable blob + revision head가 정본, 파일은 mirror/import | 관리되는 바이너리·배포물 | 미구현 (PIM blob은 제한적) |
| **External-authoritative** | Git/원격이 정본, QS는 pinned locator/관측 bytes | 협업 repo, 외부 문헌 | 미구현 |

한 Space 안에서 정책이 혼재할 수 있지만, **같은 representation의 현재 mutable head에는 하나의 authority만** 둔다. 전환은 fixture 비교 후 explicit migrate/validate/commit + rollback이 있어야 한다. pilot은 파일 정본을 바꾸지 않으므로 전환도 rollback도 필요 없다.

## Codec과 속성의 소유

| 연산 | 입력 → 결과 | 주의 |
| --- | --- | --- |
| sniff | byte prefix/파일명 힌트 → MIME 후보 + confidence | 확장자/MIME/flavor 구별, untrusted bytes |
| decode | bytes + format/version → 구조 | encoding, BOM, line ending, parse error, size |
| extract | 구조 + rule version + inputs → provenance 있는 facts | 입력을 모두 pin할 때만 결정론 |
| encode | 구조 → bytes | decode의 역함수라고 가정 금지 |
| patch | 원본 + semantic delta → 새 bytes | formatting/comment 보존, read-only fallback |
| derive | source ref/revision + recipe/version → output blob | OCR/thumbnail, 비용·외부 효과, source pin |

내재적 속성은 bytes와 codec/config/input에, 외재적 속성은 entity/revision/representation/actor/view에 귀속한다. 예: 파일 크기 = blob, Markdown heading = extraction, 승인 = revision, 즐겨찾기 = actor/entity, path = locator. 같은 `title`이라도 owner가 다를 수 있으므로 representation role과 출처 없이 union하지 않는다. 파생 사실은 `(source blob/revision, extractor version, config digest, input refs)`로 추적하고 source가 바뀌면 stale로 표시한다.

## 지금 구현된 것 — 단일 파일 관측과 MRR

- **읽기:** `GET /v1/spaces/{space}/file-observation?path=…`가 정확한 바이트의 digest/길이와 locator를 EDN으로 돌려준다. `include=preview`는 유효 UTF-8 Markdown ≤32 KiB, `include=bytes`는 base64를 **같은 read**에 붙인다. 기본/MCP는 메타데이터만 읽는다.
- **경계:** 허용 Space에 한정, 1건 2 MiB, visible 상대 경로만, symlink/hard link/특수 파일 거절, 읽는 중 변경은 `409 :file-changing`. `.qs`나 blob store를 만들지 않는다.
- **복구:** `qs artifact export`가 `README.md` + `manifest.json` + `SHA256SUMS` + 원본 `data`를 새 디렉터리에 쓴다. `verify`/`diff`/`restore`는 서버 없이 동작하고 restore는 검증 후 새 경로에만 쓴다. [MRR/MRP 구현](../../packages/qs/lib/mrr.js)은 [README·manifest 규약](../../packages/qs/lib/mrr.js#L110-L127)을 따른다.
- **Workbench:** 기존 RHS Inspector의 opt-in `File observation`. 기준 관측 대비 바뀐 줄 범위나 digest 차이를 보여 주며 draft/save/history를 건드리지 않는다.

MRP는 0.3에서 사용자가 MRR과 같은 개념을 가리킨 표현이다. 이 묶음은 **파일 한 건**의 복구본이지 Space, PIM, ACL, revision history의 백업이 아니다. 체크섬은 우발 변경 검출이지 작성자 인증이 아니다.

## 아직 없는 것 (P1의 남은 부분)

v0.4 P1의 종료 조건 중 **안정 Artifact ref와 보존 Revision**은 아직 없다. 다음 순서가 안전하다.

1. **저장 충돌 방지:** 사용자가 본 base(관측 digest)와 저장 직전 파일을 비교해, 다르면 초안을 유지하고 멈춘다. 현재 `editor/save`에는 expected file revision이 없다. 이 slice는 [외부 변경 설계](../host/file-reconcile.md)의 후속이다.
2. **명시적 rebind:** 이동을 추정하지 않고, 사용자가 이전 locator의 artifact를 새 locator로 연결한다. digest 일치·rename pair·stat은 *근거*일 뿐 자동 identity가 아니다.
3. **보존이 필요할 때:** Git revision 방향에서는 중앙 허브의 shadow Git이 revision을 보존한다. 기존 개인 Git은 unmanaged read-only 비교 대상이다. A→B→A의 중간 B가 실제로 보존된 경우에만 세 revision이라고 부른다.
4. **그 다음:** thumbnail/PDF 파생, range/streaming, CAS/managed 정책은 실제 수요와 fixture 측정이 있을 때. `get(range)`는 모든 provider에 의무가 아니다.

GC를 도입한다면 roots는 활성 revision, 보존 이력, export snapshot, 동기화 base, 충돌, 실행 중 lease다. dry-run/승인/grace/concurrent write guard 없이 삭제하지 않는다. 공유 tenant의 global dedup은 존재 유출/ACL 문제를 검토하기 전 켜지 않는다.

## 리비전·동기화 방향 (2026-12-13)

**Markdown은 중앙 허브의 Git shadow repo로 리비전을 관리하고, EAV는 외재적 속성만 다룬다.**

- Space의 Markdown 파일은 작업 사본으로 남고, 중앙 서버가 `<space>/.qs/revisions/git`의 bare shadow Git에 스냅샷을 커밋한다. Space 루트에는 `.git`을 만들지 않는다.
- **Git은 중앙 허브만 소유**한다. 클라이언트는 `.git`을 받지 않고 `/v1` API로만 history를 읽는다. 따라서 기기마다 Git 커밋을 만들거나 `.git`을 동기화하지 않는다.
- 원본 bytes 보존을 위해 `git hash-object --no-filters`로 blob을 만들고, 임시 index의 `update-index --index-info` → `write-tree` → `commit-tree` → `update-ref` 순서로 커밋한다. worktree/index를 Space에 남기지 않는다.
- 1차는 `manual` 모드와 로컬 조회·복원이다. `managed`(watcher/debounce/sweep), `Unmanaged`, 원격 Git sync는 후속이다.
- 동기화는 Git 커밋을 단위로 하지 않는다. 이후 `sync_seq`와 파일 상태 계층으로 분리하고, Git revision은 서버 뒤에서 사후 스냅샷만 담당한다. CRDT/OT·원격 merge는 이번 범위가 아니다.
- 실험은 **monospace**에서 한다. `docs/`는 개발 중 계속 변하므로 fixture로 쓰지 않는다.

## 참고

- 현재 locator·digest·transaction ID의 차이: [식별자, 리비전, locator](../core/identity.md)
- 외부 변경의 3-way(B/F/H) 사례와 self-write loop: [외부 파일 변경, ctx와 diff](../host/file-reconcile.md)
- 관측 API·Workbench·CLI/MCP·검증 결과: [P1 파일 관측과 MRR/MRP](file-observation.md)
- 저장 책임과 실패 경계: [저장소 토폴로지](store-topology.md) · [v0.4 인수 원장](information-substrate.md)
