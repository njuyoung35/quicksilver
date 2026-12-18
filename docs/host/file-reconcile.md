---
title: 외부 파일 변경, ctx와 diff의 경계
status: pilot evidence and follow-up research
human_read_pct: null
---
# 외부 파일 변경, ctx와 diff의 경계

**관측한 변경 ≠ 보존한 Revision ≠ 충돌을 해결한 쓰기.** QS [첫 P1 슬라이스](../architecture/file-observation.md)는 명시적 범위의 파일을 다시 읽을 수 있는 지점이다. 소프트웨어 바깥에서 바뀌는 Markdown을 소유권 변경·삭제·revision commit으로 자동 처리하지 않는다.

## 실례에서 가져온 것

- [SilverBullet Revisions](https://docs.silverbullet.md/Features/Revisions)는 Space별 Git 기반. `Managed`는 기본값 기준 조용해진 뒤 약 **30초**, 편집이 계속되면 적어도 약 **5분**마다 커밋한다. `Unmanaged`는 기존 Git을 읽기만, `Disabled`는 읽지도 쓰지도 않는다. 마지막 commit 이후 working-tree 변경을 history 위에 별도 **Uncommitted changes**로 표시한다. Git checkpoint이지 서버가 모든 중간 편집을 복원한다는 뜻은 아니다. Restore도 editor에 넣는 undo 가능한 동작이지 외부 파일 정본을 은밀히 덮는 것이 아니다.
- [SilverBullet Git Sync](https://docs.silverbullet.md/Administration/Server/Git%20Sync)는 원격 fetch/merge/push를 별도 선택으로 둔다. 명시한 branch/권한에 묶이고, 모르겠는 상태와 sync 완료를 구별하며, 충돌 난 binary의 선택은 사용자에게 맡긴다. 이번 QS에는 Git init/commit/fetch/push 모두 넣지 않는다.
- [Node `fs.watch` Caveats](https://nodejs.org/download/release/latest-v22.x/docs/api/fs.html#caveats): 파일 이름/이벤트와 rename·inode에 대한 제약, 네트워크 파일시스템과 플랫폼 차이. watcher는 저비용 **재확인 힌트**일 뿐이다. Phase 1은 사용자가 기준을 찍고 다시 확인할 때(또는 포커스 복귀 시) 정확한 bytes를 읽는다. 파일 시스템 이벤트를 로그라고 부르지 않는다.
- [OCFL](https://ocfl.io/1.1/spec/)과 [BagIt RFC](https://www.rfc-editor.org/rfc/rfc8493.html): 독립 inventory/fixity와 일반 도구로 복구하는 구조. QS pilot은 원리만 참고한다. 두 표준의 conformance/전자 서명 또는 임의 파일 archive importer가 아니다.

## 지금의 최소 observation ctx

입력은 권한이 있는 `{space, relative path, include}`. Node는 열기 전후의 파일 식별 힌트·크기와 읽은 바이트를 대조한다. 응답에는 *확인한* locator, observation id/시각, digest와 byte length·format hint만 남긴다. `mtime`을 사용자 작성 시각으로 이름 바꾸지 않고, inode·절대 경로·credential·브라우저 draft를 보내지 않는다. 비교할 때는 **같은 locator의 두 개 관측** 또는 사용자가 명시한 두 묶음만 쓴다. 텍스트 diff는 출력량을 제한한 변경 구간이며 병합 입력이나 승인 가능한 patch가 아니다. 같으면 관측한 바이트가 같다는 뜻이다. 어떤 때 파일이 없었으면 `not-found`; 어떤 사건이 있었다는 뜻은 아니다.

Editor 새로 고침/저장과 비교 창은 분리한다. 현재 일반 `editor/save`는 expected file revision을 검증하지 않는다. 따라서 Inspector 경고는 덮어쓰기 방지 기능이 아니다. 올바른 다음 쓰기 slice는 **사용자가 검토한 base 파일과 draft**를 함께 식별하고 저장 직전 재검증하고, 다른 판/삭제/권한 변경이면 초안을 유지하며 멈추는 별도 계약이다. HTTP digest와 FS publish 경계의 원자성 한계도 명시해야 한다.

## 후속 실험을 연다면

1. **Watch → candidate → reconcile-by-read.** 허용 Space/경로만 구독; 같은 scope/generation으로 coalesce, 디바운스 + 주기 또는 수동 재검증. 구독·Timer의 수명은 host/app 소유. 오프라인·overflow·누락에서 침묵=`unchanged`가 아니다. index invalidation만 지연할 수 있고 사용자 편집은 합치거나 버리지 않는다.
2. **Move 후보.** 명시 anchor, rename pair, stat, digest, 유사도는 분리된 근거. 동일 digest 다중 경로, duplicate anchor, move+edit+offline에선 비교하고 멈춘다. 내용 digest·stat은 identity가 아님. 삭제 관측은 locator unavailable가 기본이고 tombstone/purge는 별도 승인.
3. **Mirror 실험 (현재 미지원).** 정본이 파일이면 새 관측을 곧바로 다른 저장소의 쓰기 승자로 보내지 않는다. *명시적으로 관리되는 mirror만* base `B`, file `F`, head `H`를 비교한다. 모두 같으면 no-op; `F`만 바뀌면 ingest 후보; `H`만 바뀌면 목적으로 지정한 mirror만 재물질화 후보; `F=H≠B`면 관측 기준만 전진; 서로 달라지면 양쪽 보존 및 review. 없어진 `F`의 삭제 의도는 추정 금지. Set diff는 scalar 상태나 concurrent remove를 자동 해결하지 않는다.
4. **History 시범.** 기존 개인 Git은 읽기 전용으로 시험하는 편이 가역적이다. 아직 기록되지 않은 사이의 B를 만들어 A→B→A라고 보고하지 않는다. 별도 관측 스냅샷이 유용할 때만 보존 기간·privileged restore·운영 비용을 비교한다. history provider가 Workbench의 탐색, 외부 editor, 원문 구조를 강제하지 않는다.
