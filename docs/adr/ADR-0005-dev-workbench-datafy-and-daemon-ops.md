# ADR-0005 | 2026-12-20 | 개발 워크벤치, datafy 탐색과 프로덕션 서버 배포 단위

- **상태:** `Active`
- **관련 TX:** [TX-014](../tx/2026-12.md), [TX-015](../tx/2026-12.md)
- **관련 결정:** [ADR-0002](ADR-0002-code-quality-guardrails.md), [ADR-0004](ADR-0004-server-base-and-http-gateway.md)

## 맥락

M1의 마지막 단계에서는 상주 서버의 도메인 데이터를 개발 환경에서 왕복 탐색하고, 실제 프로세스로 기동·종료·재기동되는 배포 단위를 확정해야 한다. `nREPL`·`integrant.repl`·Portal 같은 개발 도구를 컴포넌트나 배포 프로젝트에 넣으면 프로덕션 의존성과 런타임 표면이 오염된다. 반면 데이터 탐색을 Portal 전용 코드로만 만들면 REPL·에디터·다른 도구가 같은 탐색 계약을 재사용하지 못한다.

## 결정

### 1. `clojure.datafy/nav` 탐색은 `components/store`의 무의존 계층에 둔다

`quicksilver.store.nav/navigable`은 Clojure 코어의 `clojure.core.protocols/nav`만 사용해 도메인 결과 맵의 메타데이터에 탐색 함수를 붙인다. 반환값은 원본과 `=`이 같고 EDN 직렬화와 Malli 검증에 영향을 주지 않는다. `store.api/navigable`은 공개 계약으로 노출한다.

- `Stats`: `:logs` 탐색 시 `query-logs` 결과를 반환하며 각 항목이 다시 탐색 가능하다.
- `StoredLogEntry`: `:log/day`는 해당 날짜 `get-day-view`, `:log/tags`는 태그별 로그 목록으로 드릴다운한다.
- `DayView`: `:entries`·`:checkpoints`·`:retroactive-recorded` 내부 로그를 탐색 가능한 상태로 유지한다.
- `PropSummary`: 속성 키 탐색 시 해당 `:log/props` 키를 보유한 로그 목록을 반환한다.

Portal은 이 계약의 소비자일 뿐이며, 탐색 방식은 REPL·에디터·향후 UI가 동일하게 재사용한다. 외부 탐색 라이브러리는 추가하지 않는다.

### 2. 개발 도구는 루트의 개발 전용 alias에만 둔다

`nrepl/nrepl`, `integrant/repl`, `djblue/portal`은 루트 `deps.edn`의 `:nrepl`·`:dev` alias에만 고정한다. `components/*`, `bases/server`, `projects/server`는 세 라이브러리를 명시적으로 참조하지 않는다. 테스트 도구(`matcher-combinators`, `test.check`)도 개발·테스트 클래스패스에만 둔다.

`development/src/dev.clj`는 `integrant.repl/set-prep!`으로 `system/build-config`와 `system/integrant-config`를 조합해 서버 설정을 Integrant 그래프로 바꾼다. `build-config`는 서버 설정 맵을 돌려주므로 Integrant가 요구하는 컴포넌트 그래프와는 모양이 다르다. 이 차이를 메우기 위해 `bases/server`의 기존 private `integrant-config`를 공개 계약이 있는 함수로 최소 승격했다. 개발 워크벤치는 `go`, `halt`, `reset`, `reset-all`, `system-status`를 제공한다. Portal은 `portal-open!`/`portal-close!`와 `inspect-*!` 호출 시에만 동작하며, 네임스페이스 로드만으로 창을 열거나 tap 구독을 하지 않는다.

### 3. 테스트·검증은 개발 프로젝트 문맥에서 실행한다

`projects/server`는 배포용 프로덕션 프로젝트로, `org.clojure/clojure`와 `components/log`·`components/store`·`bases/server` 로컬 루트만 선언한다. 개발·테스트 라이브러리는 넣지 않는다. 따라서 Polylith 테스트는 모든 프로젝트가 아니라 개발 프로젝트를 선택해 실행한다(`poly test project:development`). 프로덕션 프로젝트가 테스트 클래스패스 때문에 개발 의존성을 끌어들이는 일을 막는다.

Splint의 `naming/single-segment-namespace` 규칙은 표준 REPL 네임스페이스 `dev`를 경고하므로, `development/src`는 `clj-kondo`와 `cljfmt`로 검사하고 Splint 검사 대상은 기존 `components`·`bases` 범위로 유지한다. lint 규칙을 끄거나 예외 설정을 추가하지 않는다.

### 4. 상주 실행 자산은 스크립트와 일반 `systemd --user`에 둔다

`scripts/qs-server.sh`는 `QS_DB_PATH`(`${XDG_DATA_HOME:-$HOME/.local/share}/quicksilver/db`), `QS_HOST`(`127.0.0.1`), `QS_PORT`(`18081`)의 기본값을 설정하고 DB 부모 디렉터리를 만든 뒤, `LC_ALL=C.UTF-8`과 `exec`로 JVM을 대체 실행한다. 이로써 `SIGTERM`/`SIGINT`가 셸 래퍼에 삼켜지지 않고 JVM shutdown hook으로 전달되어 LMDB 커넥션을 닫는다.

`ops/systemd/quicksilver.service`는 `systemd --user`용 템플릿으로 `Type=simple`, `WorkingDirectory`, `Environment`, `ExecStart`, `Restart=on-failure`, `RestartSec=3`, `TimeoutStopSec=15`, `KillSignal=SIGTERM`을 포함한다. `just server`는 이 스크립트를 사용하고, `just nrepl`은 `:dev:nrepl` 클래스패스로 nREPL을 기동한다. NixOS 선언적 모듈과 `sops-nix`, Aero, 인증 토큰은 이번 단계에서 여전히 보류한다.

### 5. 앱 HTTP 관문과 개발 전용 포트의 신뢰 경계를 분리한다

앱의 단일 HTTP 관문은 기본 `18081`이다. 향후 웹 UI·MCP·캘린더 브리지도 이 HTTP 관문 뒤에 붙이며, 외부 노출과 인증의 경계는 이 포트 하나를 기준으로 설계한다. 반면 개발 전용 포트는 nREPL `8001`(`QS_NREPL_HOST`/`QS_NREPL_PORT`)과 헤드리스 Portal `8002`(`QS_PORTAL_HOST`/`QS_PORTAL_PORT`)다. nREPL은 HTTP가 아닌 Raw TCP bencode 프로토콜이고 무인증 코드 실행 통로이므로 앱 HTTP 관문과 물리적으로 분리한다. 두 개발 포트는 SSH `-L` 터널 전용이며 Tailscale 등 외부 접근 대역에 포함하지 않는다.

`just nrepl`과 `portal-headless!`의 호스트 기본값은 `127.0.0.1`이며, `just dev`만 컨테이너 포트 포워딩을 위해 호스트 기본값을 `0.0.0.0`으로 사용한다. 헤드리스 컨테이너에서는 `just dev`가 `clojure -X:dev:nrepl dev/start-dev-stack!`로 HTTP(`18081`), nREPL(`8001`), Portal(`8002`)을 단일 JVM에서 함께 기동한다. `dev/start-dev-stack!`은 Integrant 서버(`go`) → nREPL 서버 시작과 `.nrepl-port` 기록 → Portal 시작 순서로 올리고, JVM shutdown hook에서 Portal 종료 → nREPL 종료 → `.nrepl-port` 삭제 → `halt` 순서로 정리한다. 접속 안내에는 `0.0.0.0`을 `127.0.0.1`로 치환한 `:local-url`을 출력한다.

Portal을 별도 JVM으로 띄우면 원격 전송 시 `clojure.core.protocols/nav` 메타데이터가 유실되므로, 개발 시에는 같은 JVM 안에서 `store/navigable`의 실시간 Datalevin 드릴다운을 유지한다. Portal은 `:launcher false`로 기동해 브라우저 자동 실행을 막고, `add-tap`으로 `tap>`를 구독한다. 네임스페이스 로드만으로는 서버·브라우저·tap 구독 같은 부수효과를 만들지 않는다.

## 영향과 검증 범위

- 임시 DB와 비점유 포트로 `scripts/qs-server.sh`를 기동해 `POST /cmd/log` 후 `SIGTERM`으로 종료하고, 같은 DB로 재기동해 `/sys/stats`와 `/q/day/:day`에서 데이터가 보존됨을 확인한다. `dev/go` → `dev/halt`는 임시 DB·포트 `0`에서 예외 없이 왕복한다.
- 임시 DB와 비점유 임시 포트 3종으로 `just dev`를 기동해 HTTP `/sys/health` 200, `.nrepl-port`와 nREPL TCP 리슨, Portal URL HTTP 200을 확인한 뒤 `SIGTERM`으로 종료해 `.nrepl-port` 삭제와 세 포트 해제를 확인한다.
- 장기 상주 운영에서의 컨테이너 이미지·NixOS 모듈·시크릿 주입은 후속 TX 범위다.
