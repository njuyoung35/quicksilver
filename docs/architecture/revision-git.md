---
title: Git revision store — M0–M5 구현·측정 계약
status: implemented store, API, history UI and managed detection
human_read_pct: null
---
# Git revision store — M0–M5 구현·측정 계약

**구현됨:** Markdown Space의 bare shadow Git 저장소, exact-bytes snapshot, `status`/`log`/`show`/`changes`/commit·range·`WORKING` diff, path별 log, manual snapshot과 operation receipt, v1 HTTP API·CLI·MCP 노출(M2), RHS revision history(M3), 그리고 managed polling/`fs.watch` 보조·quiet/max debounce·author attribution(M4). **M5 측정 완료:** monospace 사본에서 managed/manual 동작과 비용을 측정했다. **아직 없음:** 원격 sync, retention/GC, `Unmanaged`/Git Sync.

## 저장 위치와 경계

```text
<space>/.qs/revisions/
  store.edn                 ; mode, object-format, tracked/limits
  git/                      ; bare shadow repository
    objects/…  refs/heads/main  HEAD
  receipts/<operation-id>.edn
  tmp/                      ; per-snapshot index, 제거됨
```

- Space 루트에 `.git`을 만들지 않는다. Git은 **중앙 서버만** 소유하고, 클라이언트는 이후 v1 API로만 읽는다.
- 추적 대상은 `*.md`와 `*.markdown`뿐이다. `.qs`, `.git`, 숨김 디렉터리, symlink, 8 MiB 초과 파일은 제외/거부한다.
- 파일 작업 사본은 기존 `qs.spaces`가 소유한다. Revision snapshot은 파일을 수정하지 않는다.

## Snapshot 알고리즘

```text
lock → head 확인 → expected-head 비교 → scan Markdown
  → hash-object -w --no-filters (changed/all files)
  → temp index + update-index --index-info -z
  → write-tree → (tree == HEAD tree? no-op)
  → commit-tree (author/date/message) → update-ref <new> <old> CAS
  → receipt 기록
```

- `hash-object --no-filters`로 **원본 bytes**를 그대로 blob으로 만든다. CRLF/BOM/Unicode가 보존된다.
- 임시 index는 `GIT_INDEX_FILE`로만 쓰고 제거한다. `write-tree`가 tree를 만들고, `commit-tree`가 commit을 만들며, `update-ref`가 마지막에 ref를 CAS로 갱신한다.
- ref가 마지막이므로 중간 실패는 HEAD를 깨지 않는다. unreachable object/commit은 남을 수 있다.
- no-op은 tree 비교로 판정하고 빈 commit을 만들지 않는다.
- operation-id는 receipt와 `QS-Operation-Id` trailer에 남는다. 같은 operation-id 재시도는 기존 결과를 반환한다.

## 현재 소스

| 위치 | 책임 |
| --- | --- |
| [`packages/qs-revision/src/qs/revision/ids.cljc`](../../packages/qs-revision/src/qs/revision/ids.cljc) | full rev, `HEAD`/`WORKING`, Markdown/space path, mode |
| [`model.cljc`](../../packages/qs-revision/src/qs/revision/model.cljc) | tree diff, change status |
| [`plan.cljc`](../../packages/qs-revision/src/qs/revision/plan.cljc) | snapshot 요청 검증 |
| [`message.cljc`](../../packages/qs-revision/src/qs/revision/message.cljc) | 변경 요약, operation trailer |
| [`git.cljs`](../../packages/qs-host/src/qs/host/revision/git.cljs) | shell-free Git runner, availability, init |
| [`scan.cljs`](../../packages/qs-host/src/qs/host/revision/scan.cljs) | Markdown scan, limits, path 검증 |
| [`store.cljs`](../../packages/qs-host/src/qs/host/revision/store.cljs) | shadow repo, snapshot, log/commit/show/changes/diff/status, receipt, lock |
| [`api.cljs`](../../packages/qs-host/src/qs/host/revision/api.cljs) | allowlisted v1 routes, auth, EDN errors, raw bytes |
| [`service.cljs`](../../packages/qs-host/src/qs/host/revision/service.cljs) | managed polling/fs.watch, debounce, expected-write attribution, server lifecycle |
| [`revision.cljc`](../../apps/qs/src/qs/ui/workbench/revision.cljc) | Workbench context, short rev, diff formatting |
| [`revision-inspector.cljs`](../../apps/qs/src/qs/ui/workbench/revision_inspector.cljs) | same-origin status/log/diff fetch and stale drop |
| [`revision_view.cljc`](../../apps/qs/src/qs/ui/workbench/revision_view.cljc) | existing RHS history section |

`apps/qs/boot.mjs`가 `packages/qs-revision/src`를 source path에 추가하고, `qs.host.revision.api`가 allowlisted Space의 v1 route를 mount한다. CLI는 `qs revision ...`, MCP는 `qs_revision_*` 도구를 사용한다. API/CLI/MCP 통합 검증은 [revision-v1.test.mjs](../../test/contract/revision-v1.test.mjs)에 있다.

## 검증

```sh
node --test test/contract/revision.test.mjs test/contract/revision-managed.test.mjs test/contract/revision-v1.test.mjs
node --test packages/qs/test/revision-v1.mjs
```

`revision.test.mjs`가 synthetic Space에서 다음을 확인한다.

- BOM/CRLF/Unicode Markdown의 exact bytes (`git show` 결과가 원본과 동일)
- nested path, `.hidden`/`.txt` 제외
- 첫 snapshot, no-op, 수정, 삭제, log/changes
- operation-id 재시도, expected-head 409, invalid rev/path
- `.git`이 Space 루트에 생기지 않고 `.qs/revisions/git`만 생성
- 재-init 후 head 유지

`revision-managed.test.mjs`는 managed 초기 commit, external/editor author, manual 전환 시 watcher 중지, 재시작 후 감지를 확인한다. `revision-v1.test.mjs`는 실제 loopback v1 API와 `qs revision` CLI가 같은 store를 읽는지, MCP는 `packages/qs/test/revision-v1.mjs`가 `qs_revision_*` 도구로 확인한다. Workbench history/working diff는 Chromium 테스트가 확인한다. 화면은 기존 RHS Inspector의 `Load history`/`Refresh`/`Show working diff`이며, 자동 polling이나 편집기 draft 변경은 없다. Command palette에는 `revision/load-history`, `revision/show-working-diff`, `revision/enable-manual`, `revision/enable-managed`, `revision/snapshot`이 allowlisted Space에서만 노출된다. Load/diff는 RHS를 열고, enable/snapshot은 명시적 write다.

## Managed 동작

`managed` store는 서버 시작 시 자동 감지를 시작한다. 1초 polling이 기본 감지기이고 `fs.watch`는 보조 트리거다. 변경이 quiet(기본 30초) 동안 멈추면 snapshot하고, 계속 편집 중이면 최대 5분마다 snapshot한다.

- 서버 경유 page/file command는 `record-write!`로 경로를 표시해 commit author를 `Quicksilver`로 기록한다.
- 그 외 디스크 변경은 `External`로 기록한다. account/co-author 귀속은 아직 없다.
- manual로 mode를 바꾸면 감지를 멈춘다. disabled/manual store는 watcher를 만들지 않는다.
- 자동 snapshot도 ref CAS와 operation receipt를 사용한다. 원격 sync가 아니다.

## M5 측정 — monospace 사본

원본 `/var/lib/qs/spaces/monospace`는 **읽기 전용 scan만** 했고, 쓰기 실험은 `.qs`/`.git`을 제외한 사본에서 했다. 원본의 revision store는 켜지 않았다.

| 항목 | 측정 |
| --- | --- |
| 대상 | Markdown 3개 (`Library/PIM.md`, `Library/Objects.md`, `config.md`), 52,289 bytes |
| scan | 약 13–14 ms |
| 첫 manual snapshot | 약 47 ms |
| status (working scan 포함) | 약 25–46 ms |
| log | 약 10–11 ms |
| `show` `Library/PIM.md` | 약 7 ms (40,823 bytes) |
| 첫 store 크기 | 약 200 KB |
| managed quiet 300ms/poll 50ms commit | 약 0.5 s (측정용 단축 설정) |
| manual mode | quiet 대기 후에도 자동 commit 없음, uncommitted 1 유지 |
| 재시작 | managed store 재감지, commit 수 유지 |
| author | external 변경 `External`, editor save `Quicksilver` |

수치는 Node 24·로컬 파일시스템·3개 파일의 단일 표본이며 SLA가 아니다. monospace가 작아 대규모 Space의 비용을 대표하지 않는다. 큰 Space에서는 파일 수/총 바이트와 snapshot p50/p95를 별도로 측정해야 한다.

## 다음 단계

1. **이후:** sync는 Git commit이 아니라 `sync_seq`/파일 상태 계층으로 분리. retention/GC, `Unmanaged`/Git Sync도 별도.
2. 실제 monospace store를 켤지는 사용자 승인 뒤 `revision init --mode manual|managed`로 결정한다.
