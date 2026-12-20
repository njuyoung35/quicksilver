# ADR-0004 | 2026-12-20 | server 베이스와 HTTP 관문 구성

- **상태:** `Active`
- **관련 TX:** [TX-013](../tx/2026-12.md)
- **관련 설계:** [4계층 구조와 호스트 경계](../architecture.md#4계층-구조와-호스트-경계), [HTTP 관문 계약](../contracts.md#7-http-관문-계약-basesserver)

## 맥락

Datalevin 저장소와 로그 계약은 `components/store`·`components/log`에 있지만, 외부 클라이언트가 소비할 HTTP 표면과 프로세스 생명주기는 아직 없다. `components/store`에 HTTP나 Integrant를 직접 넣으면 순수 컴포넌트의 의존성과 실행 경계가 오염된다. 반면 별도 베이스 없이 main 함수에서만 모든 것을 조립하면 저장소 커넥션과 HTTP 서버의 종료 순서, 실제 바인딩 포트, 테스트 가능한 기동·종료 경로를 보장하기 어렵다.

## 결정

### 1. 조립 책임은 `bases/server`에 둔다

`bases/server`는 JVM 전용 `.clj` 베이스이며 `quicksilver.store.api`와 `quicksilver.log.api` 공개 인터페이스만 참조한다. Integrant는 `bases/server/system.clj`에서만 사용하고, `components/store`는 Datalevin 커넥션 오픈/클로즈만 공개한다. 이로써 저장소와 도메인 컴포넌트는 HTTP 서버·레이팅 라이브러리 없이도 테스트될 수 있다.

### 2. Integrant 3키 그래프로 생명주기를 분리한다

- `:qs.server/store`: `ig/init-key`에서 `store/open-conn`, `ig/halt-key!`에서 `store/close-conn`을 호출한다.
- `:qs.server/handler`: `store` 커넥션을 참조해 `routes/ring-handler`로 Ring 핸들러를 만든다.
- `:qs.server/http`: `:qs.server/handler`를 참조해 http-kit 서버를 기동하고 실제 바인딩 포트를 반환한다. 종료 시 `http/server-stop!`로 우아하게 정지한다.

`system.clj`는 `build-config`, `start!`, `stop!`, `bound-port`를 공개한다. `main.clj`는 환경변수 `QS_DB_PATH`(기본 `data/dev`), `QS_HOST`(기본 `127.0.0.1`), `QS_PORT`(기본 `8080`)로 설정을 만들고 JVM shutdown hook에서 `system/stop!`을 한 번만 호출한다.

### 3. HTTP 서버는 http-kit을 사용한다

경량 임베디드 서버이고 포트 `0`으로 OS 자동 할당을 지원하며 JDK 21의 가상 스레드와 호환된다. `:legacy-return-value? false`로 기동하면 `HttpServer` 핸들을 받아 `server-port`와 `server-stop!`을 사용할 수 있어 실제 바인딩 포트 확인과 graceful shutdown을 구현하기 쉽다. 통합 테스트의 HTTP 클라이언트는 JDK 내장 `java.net.http.HttpClient`를 사용해 별도 클라이언트 라이브러리를 추가하지 않는다.

### 4. Reitit 라우팅과 Muuntaja 콘텐츠 협상을 조합한다

경로는 `/sys/*`(관측), `/q/*`(순수 조회), `/cmd/*`(상태 전이) 세 공간으로 나눈다. Muuntaja는 기본 `application/edn`을 사용하고 `application/json`·`application/transit+json`을 함께 지원한다. JSON 인코더는 키워드의 네임스페이스를 보존하고(`"log/body"` 등), `java.util.Date`를 UTC ISO-8601 밀리초 형식으로 직렬화한다. JSON 요청의 ISO 시점·UUID·키워드·태그 문자열은 서버 경계에서 도메인 타입으로 복원한다. 요청 디코드 단계의 오류는 오류 미들웨어가 `400 :qs/invalid-input`으로 변환한다.

### 5. 표준 상태 코드와 응답 봉투를 사용한다

성공은 `{:ok true :data ... :meta {:tx-id ...}}`, 실패는 `{:ok false :error {:code ... :message ... :details {...}}}`다. 잘못된 파라미터·본문·도메인 검증 실패는 `400 :qs/invalid-input`, 미등록 경로·메서드는 `404 :qs/not-found`, 예기치 못한 내부 예외는 `500 :qs/internal-error`(스택트레이스 비노출)다. `POST /cmd/log`·`POST /cmd/logs`는 새로 적재한 항목이 있으면 `201`, 모두 멱등 스킵이면 `200`이며 `POST /cmd/day-focus`는 `200`이다. 서버 스키마는 `quicksilver.server.schema`의 구체 Malli 스키마와 사전 컴파일된 validator·explainer로 검증하며, 응답 봉투도 반환 전에 검증한다.

### 6. 이번 단계에서 제외한 것

nREPL, `integrant.repl`, Portal, Aero, 인증 토큰, systemd/컨테이너 배포 설정은 이 결정에 포함하지 않는다. 이들은 후속 TX에서 다루며, 현재 베이스는 로컬 루프백과 통합 테스트로 검증 가능한 최소 HTTP 관문에 집중한다.

## 영향과 검증 범위

- 실제 Integrant 시스템을 임시 Datalevin 디렉터리와 포트 `0`으로 기동하고 JDK `HttpClient` 루프백 호출로 EDN/JSON/Transit, 멱등 적재, 보조회, 포커스 갱신·철회, 오류 경계를 검증한다. 테스트 시작 시점에만 store/server 공개 계약에 대한 Malli 계측을 켜고 종료 시 해제한다.
- 상주 서버의 재기동 생존, `curl`/nREPL 운영 검증, 프로세스 관리자 배포는 아직 검증하지 않는다. 이는 M1의 후속 TX 범위다.
