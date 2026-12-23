# ADR-0007 | 2026-12-22 | Opaque Bearer 다중 토큰과 3등급 권한 관문

- **상태:** `Active`
- **관련 TX:** [TX-018](../tx/2026-12.md), [TX-020](../tx/2026-12.md#tx-020), [TX-023](../tx/2026-12.md#tx-023)
- **관련 결정:** [ADR-0001](ADR-0001-epistemology-and-mutability.md), [ADR-0004](ADR-0004-server-base-and-http-gateway.md), [ADR-0006](ADR-0006-babashka-cli-client-layer.md)
- **관련 계약:** [HTTP 인증 헤더 및 권한 등급](../contracts.md#43-인증-헤더-및-권한-등급), [운영 런북](../operations.md)

## 맥락

M3의 첫 단계는 `18081` HTTP 관문을 Tailscale HTTPS로 노출하는 것이다. 기존 서버는 로컬 개발을 위해 무인증이었으므로, 원격 기기에서 접속하기 전에 토큰 인증과 권한 경계를 세워야 한다. 동시에 단일 사용자의 일상 기록을 방해하지 않도록 로컬 개발 흐름은 가볍게 유지해야 한다.

인증 방식은 JWT나 쿠키 세션처럼 키 관리·브라우저 흐름·만료·갱신을 추가하지 않고, 현재 서버가 이미 사용하는 EDN/JSON HTTP 계약과 CLI에 맞는 최소 구조여야 한다. 권한도 세밀한 OCap이 아니라 불변 로그 적재와 가변 일일 실체 변경을 구분하는 수준이면 충분하다.

## 결정

### 1. Opaque 다중 토큰과 3등급 역할을 사용한다

토큰은 발급·검증 가능한 JWT가 아니라 서버가 기억하는 무작위 Opaque 문자열이다. 클라이언트별 토큰을 여러 개 둘 수 있고, 각 토큰은 고유한 `:token/id`와 역할 `:read`, `:append`, `:admin` 중 하나를 가진다. 역할 경계는 ADR-0001의 불변 원장·가변 실체 구분을 따른다.

- `:read`: `/q/*` 조회와 `/sys/stats` 같은 읽기.
- `:append`: `/cmd/log`·`/cmd/logs` 불변 로그 적재.
- `:admin`: `:append`와 `:read`를 포함한다. `/cmd/day-focus` 가변 실체 변경과 `/sys/export` 전체 정본 스냅샷 추출(`TX-021`)은 이 역할에만 허용한다.

`GET /sys/health`는 공개 관측 엔드포인트로 두고, `GET /sys/whoami`는 유효한 토큰의 신원(`:token/id`, `:token/role`)을 반환한다. `whoami`와 건강 상태 모두 `:auth/mode`를 노출하되 토큰 원문·해시는 절대 포함하지 않는다.

JWT, 쿠키 세션, 자동 발급·회전 스케줄러는 이번 결정에 포함하지 않는다. `TX-023`의 `just token-new`는 서버에 넣을 `:token/sha256` 엔트리와 한 번만 표시되는 원문을 생성하는 수동 발급 보조 도구이며, 파일을 쓰지 않는다. 토큰 교체·폐기는 운영자가 `tokens.edn`을 갱신하고 서버를 재기동해 수행한다. 다중 기기 접속에 필요한 최소 검증만 지금 고정한다.

### 2. 설정은 파일 우선이며 잘못된 설정은 Fail-Closed로 기동을 멈춘다

토큰 설정은 `QS_AUTH_TOKENS_FILE`(파일 경로)을 `QS_AUTH_TOKENS_EDN`(인라인 EDN)보다 우선한다. 두 환경변수와 코드 주입 설정이 모두 없을 때만 무인증 개발 모드(`:auth/mode :disabled`)로 기동하고, 서버 기동 로그에 루프백 외 노출 금지 `WARN`을 남긴다.

선택된 설정이 유효하지 않으면 예외를 던져 기동을 중단한다. 하위 우선순위 소스나 무인증 모드로 폴백하지 않아, 설정 오타가 무인증 노출로 이어지지 않는다. 운영자가 입력하는 [토큰 설정 스키마](../operations.md#토큰-설정-스키마)와 [기동 중단 조건](../operations.md#fail-closed와-무인증-개발-모드)은 런북에 둔다.

#### 2.1 `:auth` 주입 불변식

- 신뢰된 코드가 `system/build-config`·`system/start!`의 `:auth`, 또는 Integrant 설정의 `[:qs.server/handler :auth]`에 값을 주입할 수 있다. 주입이 있으면 환경변수보다 우선한다.
- 주입 값은 토큰 벡터, `{:tokens [...]}`, `{:tokens-file "..."}`, `{:tokens-edn "..."}` 중 하나다. 파일·인라인·벡터는 운영 입력과 동일한 검증과 정규화를 거친다.
- 내부에서 이미 해석한 런타임은 `{:auth/mode :enabled :auth/entries [...]}` 형태로만 전달할 수 있다. 엔트리는 유효한 ID·역할과 32바이트 `:token/digest`만 보유한다. `:disabled` 주입은 거부한다. 무인증 모드는 양쪽 환경변수와 주입 값이 모두 없을 때만 도출된다.

### 3. SHA-256 정규화와 상수 시간 전 항목 비교로 통일한다

기동 시 `:token/secret`의 UTF-8 바이트를 SHA-256한 32바이트 다이제스트로 정규화하고, `:token/sha256`은 소문자 hex 64자를 32바이트로 디코드한다. 요청 토큰의 UTF-8 바이트도 SHA-256으로 한 번 정규화한다. 각 저장 엔트리의 고정 길이 다이제스트와 `java.security.MessageDigest/isEqual`로 상수 시간 비교하고, 일치를 찾은 뒤에도 나머지 엔트리를 비교한다. 원문 길이가 아닌 고정 길이 비교이며 일치 위치에 따른 조기 종료가 없다.

운영 서버는 평문 `:token/secret` 대신 `:token/sha256`만 보관할 수 있다. 서버 로그·오류 응답·`whoami` 어디에도 토큰 원문과 SHA-256 해시를 출력하지 않으며, 해시 비교는 JVM 내장 `MessageDigest`만 사용해 외부 의존성을 추가하지 않는다.

### 4. Authorization Bearer 헤더만 인정하고 401/403을 분리한다

인증은 `Authorization: Bearer <token>` 헤더로만 받는다. 스킴은 대소문자를 구분하지 않지만 `?token=...` 쿼리 파라미터는 인정하지 않는다. 토큰 누락·형식 오류·불일치는 `401 Unauthorized`와 `WWW-Authenticate: Bearer realm="quicksilver"`, 유효한 토큰의 권한 부족은 `403 Forbidden`으로 응답한다. 둘 다 기존 오류 봉투 `{:ok false :error {:code :qs/unauthorized :message ... :details ...}}`를 사용하며, 403 `details`에는 `:required-role`과 `:current-role`을 포함한다.

오류는 EDN·JSON·Transit+JSON 모두 같은 상태 코드·봉투·헤더로 내려가며, 인증 미들웨어가 라우트별 요구 등급을 판정한다. 공개·인증·역할 매트릭스는 계약 문서를 정본으로 둔다.

### 5. CLI 토큰은 환경변수 또는 600 파일로만 받고 마스킹한다

CLI 설정의 토큰 우선순위는 `QS_TOKEN` > `config.edn`의 `:token` > 미설정이다. `qs config`는 원문을 출력하지 않고 길이 12 이상이면 앞 4자 + `...` + 뒤 4자, 미만이면 `***`, 미설정이면 `nil`로 마스킹하며 `env`/`file`/`default` 출처를 함께 보여준다. `qs whoami`는 서버의 신원을 `pretty`/`edn`으로 표시한다. `401`/`403`이면 이유(토큰 누락·불일치 또는 권한 부족과 역할)와 `QS_TOKEN`·`config.edn` 점검 안내를 `stderr`에 출력하고 종료 코드 `1`로 끝낸다.

프로세스 목록과 셸 히스토리에 토큰이 남는 `--token` CLI 플래그는 의도적으로 제공하지 않는다. 토큰이 설정되면 CLI는 모든 HTTP 요청에 Bearer 헤더를 붙인다.

### 6. Tailscale HTTPS와 Bearer 인증을 2중 방어로 둔다

서버는 루프백에서 인증을 활성화한 상태로 실행하고, `tailscale serve`가 Tailnet HTTPS 관문을 제공한다. Tailscale ACL로 접근 가능한 기기를 제한하고 Bearer 권한 등급으로 토큰별 작업 범위를 제한한다. 두 계층은 서로 대체하지 않는다. 운영 절차는 [운영 런북](../operations.md)을 따른다.

## 기각한 대안

- **JWT:** 서명 키 배포·회전, 토큰 폐기 목록, 클레임 설계가 추가된다. 현재는 서버가 가진 소수의 Opaque 토큰으로 충분하므로 도입하지 않는다.
- **쿠키 세션:** 브라우저 중심 흐름이며 CLI·모바일 HTTP 단축어와 맞지 않는다. 세션 저장·CSRF·만료 정책도 이번 범위를 넘는다.
- **2등급(`read`/`write`)만 두기:** 불변 로그 적재와 가변 `:day/focus` 변경을 같은 권한으로 묶으면 ADR-0001의 경계가 무너진다. `:append`와 `:admin`을 분리한다.
- **쿼리 파라미터 토큰:** URL이 프록시 로그·브라우저 히스토리에 남을 수 있어 명시적으로 거부한다.
- **평문 secret만 저장:** 유출 시 즉시 원문 토큰이 노출된다. SHA-256 해시 보관 경로를 처음부터 제공한다.
- **CLI `--token` 플래그:** 프로세스 목록·셸 히스토리 노출 위험이 크다. 환경변수와 600 파일만 허용한다.
- **자동 발급·회전 CLI 및 Aero:** 토큰 수가 적고 회전은 파일 교체·재기동으로 충분하다. Aero는 설정 분기가 실제로 필요해질 때 별도 검토한다.

## 영향과 검증 범위

- `bases/server`에 인증 미들웨어와 `whoami`, `health`의 `:auth/mode`가 추가된다. 기존 무인증 로컬 개발은 환경변수·주입 설정이 모두 없을 때만 유지된다.
- 토큰은 서버 기동 시 파일·환경변수에서 한 번 읽는다. 런타임 자동 회전·핫 리로드는 이번 범위가 아니므로 토큰 변경은 서버 재기동으로 반영한다.
- JVM 단위·라우트 테스트와 Babashka CLI 테스트로 파일/인라인/secret/sha256 매칭, 401/403, 역할 매트릭스, 마스킹, 헤더 전송을 검증한다.
- 실제 루프백 E2E로 임시 `tokens.edn`(`chmod 600`) 기동, `:read`/`:append`/`:admin` 허용·거부, `:token/sha256` 매칭, `config` 마스킹, 잘못된 설정의 Fail-Closed를 확인한다.
