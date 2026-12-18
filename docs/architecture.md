# 아키텍처

- 승인된 TX에 근거한 경계와 의존성 방향만 기록합니다.
- Polylith의 `components/`는 기능 경계, `bases/`는 진입점과 조립, `projects/`는 배포 단위로 구분합니다.
- 컴포넌트의 공개 계약은 `quicksilver.<component>.api`이며, 다른 컴포넌트는 내부 구현을 직접 참조하지 않습니다.
- 경계를 바꾸는 결정은 해당 TX와 ADR을 연결해 기록합니다.
- 향후 웹 타깃은 배포 프로젝트에서 런타임 진입점과 필요한 컴포넌트를 번들로 조립합니다.
- GitHub Actions는 현재 검증 게이트 뒤에 웹 번들 빌드와 정적 호스팅 배포를 추가하는 방향으로 확장합니다. 빌드와 배포는 아직 실행하지 않습니다.

## 공간·데이터 경계

세부 데이터 및 HTTP 규약은 [핵심 계약](contracts.md)을 따른다.

- 시스템 공간은 `/q/*`(순수 조회, `GET`), `/cmd/*`(상태 전이, `POST`), `/sys/*`(관측·진단, `GET`)로 나눈다. 사용자 공간은 `DEFAULT_USER = "user"`로 고정한 `/home/user/*`에 격리하고 M5에서 활성화한다.
- `:log/at`은 사건 발생 시각(Valid Time), `:log/sys-at`은 시스템 적재 시각(System Time)이다. `:log/day`는 `:log/at`의 로컬 일자(`YYYY-MM-DD`)다.
- `:log/id`는 `:db.type/uuid` 단일 타입이다. 실시간·오프라인 기록은 UUIDv7, 과거 마이그레이션은 결정론적 UUIDv5를 사용하고 `:log/props`에 `:import/key`를 보존한다.

## 도구 채택 매트릭스

도구의 투입 시점과 완료 조건은 [마일스톤 상태판](milestones.md)을 따른다. 예정 항목은 현재 설치 또는 구현을 뜻하지 않는다.

| 단계 | 도구 | 투입 범위 |
|---|---|---|
| 기판(적용됨) | `mise`, Polylith, Babashka, `clj-kondo`, `actionlint`, `just` | 선언적 도구 환경과 `bb doctor`·`bb check` 검증 게이트. `just`는 사람용 위임 진입점이며 게이트 로직을 복제하지 않는다. |
| M0 | Malli | `components/log`의 순수 도메인 계약과 입력 검증. 저장소나 HTTP 처리는 포함하지 않는다. |
| M1 | Datalevin | 이중 시간 Log의 단일 정본 저장소와 EDN 무손실 복원. |
| M1 | Integrant, Reitit, Muuntaja | `bases/server`의 조립과 HTTP 라우팅·직렬화. 상주 실행은 컨테이너, 리눅스 실행 스크립트 또는 일반 `systemd` 유닛으로 검증한다. |
| M1 | nREPL, `integrant.repl`, Portal, `clojure.datafy/nav` | 상주 서버와 도메인 데이터를 개발 환경에서 왕복 검증하고 탐색한다. |
| M2 | Babashka, `babashka/cli`, `fzf`/`rg`, Muuntaja | `projects/cli`의 얇은 `qs` CLI와 파이프 연동. `transit+json`을 포함한 HTTP 응답 협상은 Muuntaja에 위임한다. |
| M3 | Tailscale, 환경변수/로컬 시크릿, Aero(선택) | 기기 간 연결과 `read`/`write` 토큰 주입. Aero는 설정 분기가 필요할 때만 도입한다. |
| M3 | Babashka 이관 스크립트, 초경량 PWA 또는 안드로이드 HTTP 단축어 | 오프라인 스풀과 과거 기록의 멱등 배치 합류 및 경량 모바일 캡처. |

## 조기 도입 방지 및 보류

| 항목 | 보류 조건·재검토 시점 |
|---|---|
| NixOS 선언적 배포 모듈과 `sops-nix` | M1–M3 안정화까지 보류한다. 이후 영구 배포·시크릿 자동화가 필요해지면 별도 TX로 검토한다. |
| Radicale, `vdirsyncer`, DAVx5 | M4 캘린더 브리지 단계에 `/cal/*`를 활성화할 때 검토한다. |
| tldraw, `nextjournal/beholder`, `latacora/mcp-sdk`(대안 `plumcp`), 세밀한 OCap | M5 사용자 공간·시각 워크벤치 및 `/mcp` 연동 단계에서 검토한다. M3에서는 두 등급 토큰만 사용한다. |
| 단일 EDN 계약 레지스트리 | 연산이 10개를 초과하거나 M5에서 MCP 서버를 연결할 때까지 보류한다. |
| 커스텀 경로 AST 파서 | M0–M3에 포함하지 않는다. 시스템·사용자 공간 경계는 기존 경로 계약으로 표현한다. |
| Pathom 3 | 데이터 백엔드가 3개 이상으로 분화될 때 경계 쿼리 도입을 검토한다. |
| SCI, Cognitect Transit 직접 도입, Missionary | 필요성이 확인될 때 별도 검토한다. M2의 Muuntaja 콘텐츠 협상은 별도 Transit 계층 도입을 뜻하지 않는다. |
