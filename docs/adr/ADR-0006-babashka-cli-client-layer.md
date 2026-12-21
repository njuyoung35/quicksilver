# ADR-0006 | 2026-12-21 | 4계층 Babashka CLI 클라이언트 계층과 출력 계약

- **상태:** `Active`
- **관련 TX:** [TX-016](../tx/2026-12.md)
- **관련 결정:** [ADR-0002](ADR-0002-code-quality-guardrails.md), [ADR-0004](ADR-0004-server-base-and-http-gateway.md), [ADR-0005](ADR-0005-dev-workbench-datafy-and-daemon-ops.md)

## 맥락

M1의 HTTP/EDN 관문은 JVM 안에서 테스트됐지만, 일상 기록을 터미널에서 즉시 호출할 얇은 클라이언트가 필요하다. 이 클라이언트를 Polylith의 `projects/cli`처럼 JVM에서 실행하면 매 호출마다 JVM·Malli 해석 비용을 치르고, `components/*`나 `bases/server`의 네임스페이스를 직접 참조하면 HTTP 계약이 아니라 서버 내부에 결합된다. 반면 Babashka 내장 라이브러리만 사용하면 외부 의존성과 JVM 기동 비용을 늘리지 않고 `qs`를 독립 실행 파일처럼 제공할 수 있다.

## 결정

### 1. 클라이언트는 Polylith JVM 프로젝트와 별도의 `clients/cli` 실행 단위로 둔다

`clients/cli`는 `components/*`, `bases/server`, `projects/server`와 클래스패스를 공유하지 않는 Babashka 실행 단위다. 서버·저장소 네임스페이스를 참조하지 않고 오직 HTTP(`application/edn`) 계약만 소비한다. 빌드·배포 단위가 아니라 4계층 호스트 클라이언트이므로 Polylith `bases/`·`projects/`에 넣지 않는다.

`clients/cli/bb.edn`은 `:paths ["src"]`와 테스트 태스크만 두고 외부 `:deps`를 추가하지 않는다. 사용 라이브러리는 Babashka 내장 `babashka.cli`, `babashka.http-client`, `clojure.edn`, `java.time.*`뿐이다. `scripts/qs`는 스크립트 위치로 저장소 루트를 구한 뒤 `exec bb --config <root>/clients/cli/bb.edn -m quicksilver.cli.main "$@"`로 실행한다. `just qs`는 이 래퍼를 그대로 위임한다.

### 2. HTTP/EDN 계약과 정규화 결과 맵을 고정한다

기본 URL은 `QS_URL` 또는 `http://127.0.0.1:18081`이며, 모든 요청은 `Accept: application/edn`과 `Content-Type: application/edn`을 사용한다. `bases/server/src/quicksilver/server/routes.clj`의 9개 엔드포인트 중 CLI가 소비하는 `/sys/health`, `/sys/stats`, `/q/today`, `/q/day/:day`, `/q/logs`, `/q/props`, `/cmd/log`, `/cmd/day-focus` 계약을 그대로 따른다.

`quicksilver.cli.http/request`는 `babashka.http-client` 호출 결과를 다음으로 정규화한다.

- 성공: `{:ok true :status ... :data ... :meta ... :envelope ...}`
- HTTP 비-2xx 또는 기대하지 않은 응답: `{:ok false :kind :http :status ... :error ...}`
- 연결 실패·타임아웃: `{:ok false :kind :connection :error ...}`

호출자는 `:data`만 출력하고, 오류는 스택트레이스 없이 원인과 서버 기동 안내를 `stderr`에 표시한다. 종료 코드는 TX-016에 따라 성공 `0`, 서버/연결 오류 `1`, CLI 인자·문법 오류 `2`다. 인증 토큰과 오프라인 스풀용 확장 종료 코드는 후속 TX에서 다룬다.

`qs add`는 `--tz`(기본 `QS_TZ` 또는 시스템 기본 타임존)로 `HH:MM`, `YYYY-MM-DDTHH:MM`, ISO-8601, 날짜만(`YYYY-MM-DD`) 입력을 해석하고, `:log/tz`와 필요 시 `:log/at`(날짜는 `#inst`)을 EDN 요청 본문에 포함한다. 태그는 반복 `-t`/`--tag`와 쉼표 구분을 모두 키워드 집합으로 정규화한다. `--props`는 키워드 키를 가진 EDN 맵만 허용한다. 본문은 위치 인자, `-`, 또는 위치 인자가 없을 때의 파이프 `stdin`으로 받는다.

### 3. `pretty`·`edn`·`tsv` 출력 계약을 고정한다

`--format` 기본값은 `pretty`다. 출력 함수는 `clients/cli/src/quicksilver/cli/format.clj`의 순수 함수로 두고, 서버 `:data`만 받는다.

- **`pretty`:** 하루 뷰는 `Day`·`Focus`와 `Entries`/`Checkpoints` 타임라인을 `[HH:MM] body #tags` 형식으로 표시한다. 다른 타임존 항목은 `(tz)`를, 사건 날짜와 적재 날짜가 다른 항목은 `(recorded YYYY-MM-DD)`를 붙인다. `:retroactive-recorded`는 별도 `Retroactive recorded` 섹션으로 구분한다. `add`/`checkpoint`는 `inserted N, skipped M`과 새 항목의 `id`를 보여주고, `health`·`stats`·`props`·`focus`는 요약을 출력한다.
- **`edn`:** 서버 응답 `:data`를 `pr-str`로 그대로 출력한다. 후속 스크립트가 봉투를 재조립하지 않고 데이터만 소비하게 한다.
- **`tsv`:** 로그 레코드 1건을 1줄로 출력한다. 필드 순서는 `<day>\t<local-time>\t<kind>\t<tags>\t<body-single-line>\t<id>`로 고정한다. `<local-time>`은 각 항목의 `:log/tz` 기준 `HH:MM`이고, `<tags>`는 정렬된 키워드 이름의 쉼표 구분이며, 본문의 개행·탭은 공백으로 치환한다. 로그가 없는 로그 응답은 빈 출력, 로그 레코드가 아닌 응답의 `tsv` 요청은 사용법 오류(종료 코드 `2`)로 처리한다.

`today`/`day`는 기본적으로 `include-retroactive=true`를 요청해 소급 적재 항목을 보여주고, `--no-retroactive`로 `false`를 요청한다. 이 CLI 기본값은 서버의 `include-retroactive` 기본값(`false`)과 별개이며, HTTP 계약의 허용 파라미터를 그대로 사용한다.

## 결과

- 클라이언트는 JVM·Malli·서버 내부 네임스페이스에 대한 의존 없이 Babashka에서 실행된다. 기동 비용을 늘리지 않으며, 서버 계약 변경은 `docs/contracts.md`와 `routes.clj`를 기준으로 클라이언트에도 반영해야 한다.
- `tsv`의 필드 순서와 1건 1줄 규약은 TX-017의 `fzf`/`rg`/`awk` 파이프 입력으로 재사용한다. 인터랙티브 래퍼와 사용자 설정 파일은 이 결정에 포함하지 않는다.
- 루트 `bb.edn`의 품질 게이트가 `clients/cli/src`·`clients/cli/test`의 `clj-kondo`·`cljfmt`·`splint`와 `bb test-cli`를 함께 실행한다.
