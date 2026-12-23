# ADR-0006 | 2026-12-21 | 4계층 Babashka CLI 클라이언트 계층과 출력 계약

- **상태:** `Active`
- **관련 TX:** [TX-016](../tx/2026-12.md), [TX-017](../tx/2026-12.md), [TX-018](../tx/2026-12.md), [TX-019](../tx/2026-12.md#tx-019--2026-12-22--cli를-polylithbasescli--projectscli로-이관)
- **관련 결정:** [ADR-0002](ADR-0002-code-quality-guardrails.md), [ADR-0004](ADR-0004-server-base-and-http-gateway.md), [ADR-0005](ADR-0005-dev-workbench-datafy-and-daemon-ops.md), [ADR-0007](ADR-0007-bearer-token-auth-and-capabilities.md)

## 맥락

M1의 HTTP/EDN 관문은 JVM 안에서 테스트됐지만, 일상 기록을 터미널에서 즉시 호출할 얇은 클라이언트가 필요하다. 이 클라이언트를 JVM에서 실행하면 매 호출마다 JVM·Malli 해석 비용을 치르고, `components/*`나 `bases/server`의 네임스페이스를 직접 참조하면 HTTP 계약이 아니라 서버 내부에 결합된다. 반면 Babashka 내장 라이브러리만 사용하면 외부 의존성과 JVM 기동 비용을 늘리지 않고 `qs`를 독립 실행 파일처럼 제공할 수 있다.

## 결정

### 1. CLI를 Polylith 구조 안에서 무의존 Babashka로 실행한다

TX-016의 런타임 분리 결정은 유지하고, TX-019에서 물리적 배치만 `bases/cli`(소스·테스트)와 `projects/cli`(실행 설정)로 옮긴다. CLI 프로젝트는 `bases/cli`만 참조한다. `development`는 Polylith 분석에 CLI 소스를 포함하지만, `qs`의 런타임은 서버나 컴포넌트와 클래스패스를 공유하지 않고 HTTP(`application/edn`) 계약만 소비한다.

`projects/cli/bb.edn`은 `:paths ["../../bases/cli/src"]`, `:deps {}`와 테스트 태스크를 둔다. 사용 라이브러리는 Babashka 내장 `babashka.cli`, `babashka.http-client`, `babashka.process`, `babashka.fs`, `clojure.edn`, `java.time.*`뿐이다. `scripts/qs`는 스크립트 위치로 저장소 루트를 구한 뒤 `exec bb --config <root>/projects/cli/bb.edn -m quicksilver.cli.main "$@"`로 실행한다. `just qs`는 이 래퍼에 그대로 위임한다.

### 2. HTTP/EDN 계약과 정규화 결과 맵을 고정한다

유효 URL은 설정 우선순위(섹션 4)에 따라 결정되며(내장 기본값 `http://127.0.0.1:18081`), 모든 요청은 `Accept: application/edn`과 `Content-Type: application/edn`을 사용한다. [`routes.clj`](../../bases/server/src/quicksilver/server/routes.clj)의 엔드포인트 중 CLI가 소비하는 `/sys/health`, `/sys/whoami`, `/sys/stats`, `/sys/export`, `/q/today`, `/q/day/:day`, `/q/logs`, `/q/props`, `/cmd/log`, `/cmd/day-focus` 계약을 그대로 따른다. `qs export`는 출력 포맷 설정과 무관하게 EDN을 요청하고 봉투의 `:data`만 백업한다([CLI 경계 계약](../contracts.md#5-cli-경계-계약-basescli)).

`quicksilver.cli.http/request`는 `babashka.http-client` 호출 결과를 다음으로 정규화한다.

- 성공: `{:ok true :status ... :data ... :meta ... :envelope ...}`
- HTTP 401/403: `{:ok false :kind :unauthorized|:forbidden :status ... :error ... :envelope ...}` ([ADR-0007](ADR-0007-bearer-token-auth-and-capabilities.md))
- 그 외 HTTP 비-2xx 또는 기대하지 않은 응답: `{:ok false :kind :http :status ... :error ...}`
- 연결 실패·타임아웃: `{:ok false :kind :connection :error ...}`

호출자는 `:data`만 출력하고, 오류는 스택트레이스 없이 원인과 서버 기동 안내를 `stderr`에 표시한다. 종료 코드는 성공 `0`, 서버/연결/인증·권한 오류 `1`, CLI 인자·문법 오류 `2`다. `401`/`403`은 토큰 누락·불일치 또는 권한 부족 원인과 `QS_TOKEN`·`config.edn` 점검 안내를 출력한다. 오프라인 스풀용 확장 종료 코드는 후속 TX에서 다룬다.

`qs add`는 유효 타임존(`--tz` > `QS_TZ` > 설정 파일 > 시스템 기본값)으로 `HH:MM`, `YYYY-MM-DDTHH:MM`, ISO-8601, 날짜만(`YYYY-MM-DD`) 입력을 해석하고, `:log/tz`와 필요 시 `:log/at`(날짜는 `#inst`)을 EDN 요청 본문에 포함한다. 태그는 반복 `-t`/`--tag`와 쉼표 구분을 모두 키워드 집합으로 정규화한다. `--props`는 키워드 키를 가진 EDN 맵만 허용한다. 본문은 위치 인자, `-`, 또는 위치 인자가 없을 때의 파이프 `stdin`으로 받는다.

### 3. `pretty`·`edn`·`tsv` 출력 계약을 고정한다

`--format`은 설정 우선순위에 따른 유효 포맷을 사용하며 내장 기본값은 `pretty`다. 출력 함수는 `bases/cli/src/quicksilver/cli/format.clj`의 순수 함수로 두고, 서버 `:data`만 받는다.

- **`pretty`:** `whoami`는 `auth: enabled, token id: <id>, role: <role>` 또는 disabled의 `nil` 신원을 표시한다. 하루 뷰는 `Day`·`Focus`와 `Entries`/`Checkpoints` 타임라인을 `[HH:MM] body #tags` 형식으로 표시한다. 다른 타임존 항목은 `(tz)`를, 사건 날짜와 적재 날짜가 다른 항목은 `(recorded YYYY-MM-DD)`를 붙인다. `:retroactive-recorded`는 별도 `Retroactive recorded` 섹션으로 구분한다. `add`/`checkpoint`는 `inserted N, skipped M`과 새 항목의 `id`를 보여주고, `health`·`stats`·`props`·`focus`는 요약을 출력한다.
- **`edn`:** 서버 응답 `:data`를 `pr-str`로 그대로 출력한다. 후속 스크립트가 봉투를 재조립하지 않고 데이터만 소비하게 한다.
- **`tsv`:** 로그 레코드 1건을 1줄로 출력한다. 필드 순서는 `<day>\t<local-time>\t<kind>\t<tags>\t<body-single-line>\t<id>`로 고정한다. `<local-time>`은 각 항목의 `:log/tz` 기준 `HH:MM`이고, `<tags>`는 정렬된 키워드 이름의 쉼표 구분이며, 본문의 개행·탭은 공백으로 치환한다. 로그가 없는 로그 응답은 빈 출력, 로그 레코드가 아닌 응답의 `tsv` 요청은 사용법 오류(종료 코드 `2`)로 처리한다.

`today`/`day`는 기본적으로 `include-retroactive=true`를 요청해 소급 적재 항목을 보여주고, `--no-retroactive`로 `false`를 요청한다. 이 CLI 기본값은 서버의 `include-retroactive` 기본값(`false`)과 별개이며, HTTP 계약의 허용 파라미터를 그대로 사용한다.

### 4. XDG 설정 우선순위와 파일 위생

설정 파일 경로는 `QS_CONFIG`, `${XDG_CONFIG_HOME:-$HOME/.config}/quicksilver/config.edn` 순으로 결정한다. 허용 키는 `:url`, `:tz`, `:format`, `:limit`, `:token`뿐이며, 알 수 없는 키·잘못된 타입·손상된 EDN·잘못된 IANA 타임존은 친절한 오류와 함께 종료 코드 `2`로 처리한다. `:url`·`:token`은 비어 있지 않은 문자열, `:format`은 `:pretty`/`:edn`/`:tsv` 또는 동등 문자열, `:limit`은 양의 정수다.

우선순위는 **CLI 플래그 > 환경변수(`QS_URL`, `QS_TZ`, `QS_FORMAT`) > `config.edn` > 내장 기본값(`http://127.0.0.1:18081`, 시스템 기본 타임존, `pretty`, 제한 없음)**이다. `:token`은 `QS_TOKEN` > `config.edn` > `nil` 순이며 `--token` 플래그를 제공하지 않는다. 각 항목은 값과 출처(`flag`/`env`/`file`/`default`)를 함께 추적해 `qs config`/`qs config show`가 출력한다. `:limit`은 `logs`·`grep`·`browse`의 기본 조회 상한이며 해당 명령의 `--limit` 플래그가 파일 값을 덮어쓴다. `qs config`는 토큰 원문을 절대 출력하지 않고, 길이 12 이상이면 앞 4자 + `...` + 뒤 4자, 미만이면 `***`, 미설정이면 `nil`로 마스킹한다.

`qs config init`은 주석이 달린 유효한 EDN 템플릿을 쓰고, M3 토큰 보관을 고려해 생성 전후 모두 파일 권한을 `600`으로 적용한다. 파일이 이미 있으면 `--force` 없이는 덮어쓰지 않고 종료 코드 `2`를 반환한다.

### 5. rg/fzf는 TSV 스트림과 ID 재복원으로 통합한다

외부 프로세스 실행은 `babashka.process/process`의 입력·출력·오류를 파이프로 캡처하는 주입 가능한 러너로 분리하고, 테스트와 `just check`에서는 절대 TTY를 상속하지 않는다. `qs grep`은 `/q/logs` 응답을 TX-016의 TSV로 직렬화해 `rg --no-line-number --no-heading --color=never` 표준 입력으로 전달한다. `-i`/`--ignore-case`와 `-F`/`--fixed-strings`는 각각 `rg` 옵션으로 전달한다. `rg` exit 0이면 6번째 컬럼 ID로 원본 `StoredLogEntry`를 복원해 `--format`으로 출력하고, exit 1은 정상적인 빈 결과(종료 `0`)로 처리한다. `rg`가 PATH에 없으면 설치 안내 후 종료 코드 `1`로 끝낸다.

`qs browse`는 같은 TSV를 `fzf --delimiter=<TAB> --with-nth=1..5`에 전달하고 `-m`/`--multi`, `--query <str>`를 지원한다. 선택된 줄의 ID로 원본 엔트리를 복원해 `--format`으로 출력한다. 사용자 취소(`fzf` exit 130)나 빈 선택은 출력 없이 종료 코드 `0`으로 끝내고, `fzf`가 PATH에 없으면 설치 안내 후 `1`로 끝낸다. 로그가 없으면 TSV가 비어 있으므로 fzf를 기동하지 않는다.

검색·선택 결과는 순서를 보존한 엔트리 벡터로 복원하고 기존 `pretty`/`edn`/`tsv` 포맷터에 넘겨 단건·다건 모두 같은 규칙으로 렌더링한다.

### 6. 전역 설치는 심볼릭 링크로 수행한다

`scripts/qs`는 `readlink -f`로 호출 경로를 실제 저장소 스크립트 경로로 해소해, `~/.local/bin/qs -> <repo>/scripts/qs` 같은 심볼릭 링크나 저장소 밖 디렉터리(`/tmp`)에서 실행해도 `projects/cli/bb.edn`을 정확히 찾는다. `just install-cli`는 `${XDG_BIN_HOME:-$HOME/.local/bin}`에 디렉터리를 만들고 `scripts/qs` 심볼릭 링크를 설치한다. 대상이 이미 일반 파일이면 덮어쓰지 않고 중단하며, 설치 후 PATH 안내를 출력한다.

### 7. Bearer 토큰은 헤더로만 전송하고 셸 노출을 피한다

CLI는 `QS_TOKEN`·`config.edn`에서 해석한 토큰을 모든 HTTP 요청의 `Authorization: Bearer <token>` 헤더로 전송한다. 토큰이 없으면 헤더를 생략하고, `401`/`403` 응답은 ADR-0007의 원인·역할 안내와 종료 코드 `1`로 처리한다. `qs whoami`는 `/sys/whoami`를 소비해 토큰 ID와 역할을 표시한다. 프로세스 목록·셸 히스토리 노출을 막기 위해 CLI 플래그 `--token`은 의도적으로 제공하지 않으며, 설정 파일 권한은 `config init`의 `600` 규율을 따른다.

## 결과

- 클라이언트는 JVM·Malli·서버 내부 네임스페이스에 대한 의존 없이 Babashka에서 실행된다. 기동 비용을 늘리지 않으며, 서버 계약 변경은 `docs/contracts.md`와 `routes.clj`를 기준으로 클라이언트에도 반영해야 한다.
- `tsv`의 필드 순서와 1건 1줄 규약은 `qs grep`·`qs browse`와 TX-017의 `fzf`/`rg`/`awk` 파이프 입력의 기반이 된다.
- 루트 `bb.edn`의 품질 게이트가 `bases/cli`의 `clj-kondo`·`cljfmt`·`splint` 및 계층 검사와 `bb test-cli`를 함께 실행한다. CLI 테스트는 `projects/cli/bb.edn`에서 `bases/cli/test`를 추가해 Babashka로 실행한다.
