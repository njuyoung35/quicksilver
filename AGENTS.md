# 작업 규약

- 호스트 도구는 `git`과 `mise`입니다. 프로젝트 도구는 먼저 `mise trust && mise install`로 준비하고, 실행할 때는 항상 `mise x --`를 사용합니다.
- 변경 전에 [트랜잭션 로그](docs/tx/)에서 해당 TX의 범위와 제약을 확인합니다. 그 범위를 벗어나는 변경은 별도 TX 없이는 하지 않습니다.
- 정본은 [docs/](docs/)에 있습니다. [notes/](notes/README.md)의 보류 항목은 사양이 아니며, 재검토 조건이 맞아도 승인된 TX 없이 구현하지 않습니다.
- 종료 전 `mise x -- bb doctor`로 도구와 `poly check`를 검증하고, `mise x -- clojure -M:poly info`로 워크스페이스 구성을 확인합니다. 변경 파일과 검증 결과를 보고하고, 실패는 성공으로 처리하지 않습니다.

## 커밋과 버저닝

- 로컬·전역 `git config`의 `user.name`과 `user.email`은 변경하지 않습니다. 에이전트 커밋에는 모델명을 넣지 않고 `--author="DeepSeek Harness <deepseek-harness@noreply.deepseek.com>"`를 사용합니다.
- 커밋 메시지는 Conventional Commits 형식인 `<type>(<scope>): <요약> [TX-xxx]`를 따릅니다.
- SemVer는 본격적인 코어 또는 앱 코드를 작성하기 시작할 때까지 보류합니다.
- 현재 작업 중인 `docs/tx/*.md` 파일은 `범위(Scope)`에 별도 기재가 없어도 모든 TX의 커밋에 기본으로 포함합니다. 그 외 파일은 명시된 TX 범위만 포함합니다.
- 커밋 직전 에이전트가 해당 TX의 `결과(Outcome)`를 직접 채웁니다. 상태를 `[완료]`, `[보류]`, `[실패]` 중 하나로 표시하고 검증 결과를 1~2줄로 요약합니다. 커밋 해시는 적지 않습니다.
- 작업 변경분과 결과를 갱신한 TX 문서를 항상 하나의 커밋으로 묶습니다.
- 명시적 지시 없이 `git push`를 실행하지 않습니다.
