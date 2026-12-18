# 작업 규약

- 호스트 도구는 `git`과 `mise`입니다. 프로젝트 도구는 먼저 `mise trust && mise install`로 준비하고, 실행할 때는 항상 `mise x --`를 사용합니다.
- 변경 전에 [트랜잭션 로그](docs/tx/)에서 해당 TX의 범위와 제약을 확인합니다. 그 범위를 벗어나는 변경은 별도 TX 없이는 하지 않습니다.
- 정본은 [docs/](docs/)에 있습니다. [notes/](notes/README.md)의 보류 항목은 사양이 아니며, 재검토 조건이 맞아도 승인된 TX 없이 구현하지 않습니다.
- 종료 전 `mise x -- bb doctor`로 도구와 `poly check`를 검증하고, `mise x -- clojure -M:poly info`로 워크스페이스 구성을 확인합니다. 변경 파일과 검증 결과를 보고하고, 실패는 성공으로 처리하지 않습니다.
