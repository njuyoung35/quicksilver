---
author: deepseek
status: migration contract
human_read_pct: null
---
# Substrate v1 호환 계약

이 문서는 refactor 브랜치의 실행 검증 기준이다. [기준 인벤토리](current-inventory.md)와 [이행 원장](refactor-map.md)을 함께 본다. 엔진을 실제로 도입하기 전의 API 예시는 공개 API가 아니다.

- **전송.** 외부 CLI/MCP는 [v1 EDN 계약](api-v1.md)의 space/page 및 record 범위, token과 scope, query, preview/digest/receipt/revision을 사용한다. UI는 [command ID 및 효과](../runtime/commands.md), JSON `/api`와 EDN `/api/workbench`, 기존 `/s/{space}/…`와 clean URL을 유지한다. 포맷을 통일하지 않는다.
- **소유.** 페이지나 PIM을 읽기 위해 workbench assembly, UI 자산, Java, browser가 필요 없어야 한다. 동일 페이지 결과에서 history·overlay·DOM 관련 동작은 UI 경계에서만 붙인다. Node 파일/HTTP는 호스트의 능력이지 순수 코어의 의존성이 아니다.
- **정본.** 기존 PIM state/commit/receipt, 원문 Markdown, Time Inbox 로그를 바꾸거나 합치지 않는다. 원본 Capture와 파생 Task에는 별도의 ID와 원본 참조가 있다. 요청 취소는 이미 일어난 저장의 롤백이 아니고, transport request ID는 영속 변경 ID가 아니다. 여러 파일을 순차로 쓰는 저장소를 ACID라고 부르지 않는다.
- **Task.** 관리 Task는 v1 preview/commit의 `:task/derive`와 `:task/complete`로만 변경한다. 파생은 원본 Capture를 수정하지 않고 `:derived-from` 링크와 source ref/revision을 남긴다. 완료는 현재 `:open` 상태와 정확한 revision을 요구하며, 관리 Task에 대한 generic patch/link는 `:managed-task`로 거절한다. 성공한 commit만 UI의 완료 근거다. 상태 write와 영수증 사이가 불확실하면 `:transaction-reconciliation-required`를 반환하며 자동 재전송하지 않는다.
- **등록.** 기존 plugin/module/view/command ID 및 config provenance를 보존한다. 정의·실행 인스턴스·배포 아티팩트는 별개다. 기능 선택은 권한 부여가 아니며, 표시상 숨김과 실행 불능을 각각 검증한다.
- **배포.** DSH 외부 패키지 마운트와 독립 Node 호스트, 공개 CLI tarball을 구분한다. `profile=headless`는 브라우저 없이 `/api/health`와 v1 EDN을 제공한다. `profile=web`는 단일 제품 UI를 켠다. `server`/`workbench`는 호환 alias다. 개발 엔트리는 checkout의 `spaces.edn`을 기본으로 사용하고 `QS_SPACES`로 덮어쓸 수 있다. DSH 어댑터는 설치 패키지의 manifest를 `spacesFile`로 넘긴다. 로컬 dev 빌드 통과는 clean pack/install 또는 설치된 프로필의 검증을 대신하지 않는다.
- **UI.** [승인 UX](../approved/ux.md), open/save/dirty guard/history/palette/mobile/layout, lab의 Zag controlled/uncontrolled 및 dispose 동작을 보존한다. 아직 없는 작동 경로를 지원한다고 표기하지 않는다.
