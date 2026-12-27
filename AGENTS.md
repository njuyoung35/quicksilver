# 작업 규약

- 호스트 도구는 `git`과 `mise`입니다. 프로젝트 도구는 먼저 `mise trust && mise install`로 준비하고, 실행할 때는 항상 `mise x --`를 사용합니다.
- 변경 전에 [트랜잭션 로그](docs/tx/)에서 해당 TX의 범위와 제약을 확인합니다. 그 범위를 벗어나는 변경은 별도 TX 없이는 하지 않습니다.
- 정본은 [docs/](docs/)에 있습니다. [notes/](notes/README.md)의 보류 항목은 사양이 아니며, 재검토 조건이 맞아도 승인된 TX 없이 구현하지 않습니다.
- 종료 전 `mise x -- bb doctor`로 도구와 `poly check`를 검증하고, `mise x -- clojure -M:poly info`로 워크스페이스 구성을 확인합니다. 변경 파일과 검증 결과를 보고하고, 실패는 성공으로 처리하지 않습니다.

## 품질 게이트

- 포맷을 적용할 때는 `mise x -- just fmt`를 사용합니다. 이 명령은 `mise x -- bb fmt`에 위임하여 파일을 수정합니다. 수정 없이 포맷을 확인하려면 `mise x -- bb fmt-check`를 사용합니다.
- 전체 검증은 `mise x -- just check`로 실행합니다. 이 명령은 CI와 같은 `mise x -- bb check`에 위임하며, `clj-kondo` → `actionlint` → `cljfmt check` → `splint` → `poly check` → `clj-depend` → `poly test`(JVM 테스트에서 Malli 계측) 순으로 첫 실패에서 중단합니다. 클린 환경의 `clj-kondo` 의존성 설정은 게이트가 자동으로 동기화하며, 필요 시 `mise x -- bb kondo-sync`를 별도로 실행할 수 있습니다.
- 게이트를 통과시키려고 린트·계층·계측 규칙을 임의로 끄거나 무시·예외 설정을 추가하지 않습니다. 위반은 코드를 교정하여 해결하고, 규칙이나 계약을 바꾸려면 별도 TX로 승인받습니다. 결정 근거는 [ADR-0002](docs/adr/ADR-0002-code-quality-guardrails.md)를 따릅니다.
- 공개 API(`quicksilver.<brick>.api`)의 `m/=>` 스키마는 `<brick>.schema`를 직접 참조하고, 반환값·옵션에 `:any`, 깡통 `:map`, `[:vector :map]`을 쓰지 않습니다. `{:ok false :error ...}` 오류 봉투를 반환해야 하는 원시 입력 payload 인자만 `:any`로 두고 주석으로 예외 사유를 명시합니다. 표준은 `components/log/src/quicksilver/log/api.cljc`입니다.

## 커밋과 버저닝

- 로컬·전역 `git config`의 `user.name`과 `user.email`은 변경하지 않습니다. 에이전트 커밋에는 모델명을 넣지 않고 `--author="DeepSeek Harness <deepseek-harness@noreply.deepseek.com>"`를 사용합니다.
- 커밋 메시지는 Conventional Commits 형식인 `<type>(<scope>): <요약> [TX-xxx]`를 따릅니다.
- 개발 버전은 SemVer `0.1.x`를 사용하며, `v0.1.0`은 M4(`TX-001`~`TX-030`) 기준선입니다. Git 태그와 릴리스는 사람이 생성하고 관리합니다.
- 작업 변경분과 함께 해당 TX 문서와 관련 변경 이력·ADR을 하나의 커밋으로 묶습니다.
- 명시적 지시 없이 `git push`를 실행하지 않습니다.

## 유지 문서 (Living Artifacts)

- 현재 작업 중인 `docs/tx/*.md` 파일은 모든 TX의 기본 범위에 포함합니다. 코드나 규약을 변경하는 TX에는 [변경 이력](CHANGELOG.md)과 관련 `docs/adr/*.md`도 `범위(Scope)`에 별도 기재가 없어도 기본으로 포함합니다. 그 외 파일은 명시된 TX 범위만 포함합니다.
- 변경 이력은 [Keep a Changelog 1.1.0](https://keepachangelog.com/ko/1.1.0/)을 따릅니다. 미출시 변경은 `Unreleased`에 기록하고, 버전이 확정되면 버전과 날짜를 붙입니다. 해당하는 변경만 `Added`, `Changed`, `Deprecated`, `Removed`, `Fixed`로 분류합니다.
- 설계 전환이나 주요 결정이 있으면 에이전트가 `docs/adr/ADR-NNNN-<slug>.md`를 생성하거나 갱신합니다. 기존 결정을 대체할 때는 내용을 덮어쓰지 않고 `Superseded by ADR-NNNN` 상태로 새 ADR에 연결합니다. 실사용 피드백을 받기 전에는 필요가 확인되지 않은 추상화를 피합니다.
- [마일스톤](docs/milestones.md) 편성과 [신규 TX 등록](docs/tx/)은 사람이 맡습니다. 에이전트는 완료된 항목에 체크(`[x]`)를 표시하고 TX의 `결과(Outcome)`, 변경 이력, ADR을 자동으로 갱신합니다. 커밋 직전 `결과(Outcome)`를 `[완료]`, `[보류]`, `[실패]` 중 하나로 표시하고 검증 결과를 1~2줄로 요약합니다. 커밋 해시는 적지 않습니다.
