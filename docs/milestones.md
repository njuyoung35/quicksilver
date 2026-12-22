# Quicksilver Milestones (M0–M3)

본 문서는 Quicksilver 핵심 척추(M0–M3)의 목표, 완료 기준과 트랜잭션(`TX-xxx`)을 추적하는 상태판이다. 데이터·HTTP 규약은 [핵심 계약](contracts.md), 도구 투입·보류 기준은 [아키텍처](architecture.md), 실행 범위와 결과는 [트랜잭션 로그](tx/)를 따른다.

## 1. 총괄 로드맵

| 단계 | 핵심 목표 | 구조 대상 | 투입 도구 | 완료 기준 (Exit Criteria) | 상태 |
|---|---|---|---|---|---|
| **M0** | 규약 문서화 및 이중 시간 Log 도메인 계약 고정 | `docs/`, `components/log` | Polylith, Malli, `clj-kondo`, `mise`, `just` | `just check` 무경고 + UUIDv7/v5·소급·마이그레이션 케이스 포함 단위 테스트 통과 | 완료 |
| **M1** | Datalevin Log SSoT 및 상주 서버 기동 | `components/log`, `components/store`, `bases/server`, `projects/server` | Datalevin, Integrant, Reitit + Muuntaja, nREPL, Portal | 상주 프로세스 재기동 생존 + `curl`/nREPL 왕복 검증 + `.edn` 덤프 100% 무손실 복원 확인 | 완료 |
| **M2** | 4계층 Babashka CLI (`qs`) 및 파이프 연동 | `bases/server`, `bases/cli`, `projects/cli` | Babashka (`bb`), `babashka.cli`, `babashka.http-client`, `babashka.process`, `babashka.fs`, `fzf`/`rg` | `qs add`/`today`/`logs` 즉각 응답, `fzf`/`rg` 파이프 연동 및 실제 일상 기록 개시 | 완료 |
| **M3** | 다중 기기 통신, 오프라인 스풀·과거 마이그레이션 및 1차 승격 | `bases/server`, `bases/cli`, `projects/cli`, 모바일 진입점 | Tailscale, Opaque Bearer 토큰, 환경변수/로컬 시크릿, Aero(선택), Babashka 이관 스크립트, 초경량 PWA 또는 안드로이드 HTTP 단축어 | 다중 머신 동일 `qs` 동작 + 오프라인·과거 배치 중복 없는 합류 + 1차 `:log/props` 승격 완료 | 진행중 |

M0–M3의 시스템 경계는 `/q/*`, `/cmd/*`, `/sys/*`이며, 사용자 공간은 `DEFAULT_USER = "user"`로 고정한 `/home/user/*`에 격리하고 M5에서 활성화한다.

> **운영 전환점 (M2 → M3):** M2 완료 직후 최소 2주간 신규 추상화를 멈추고 `qs add`, `qs focus`, `qs today`로 실제 일상 데이터를 축적한 뒤 M3의 속성 승격을 판단한다.

---

## 2. 마일스톤별 트랜잭션 매핑

### M0 — 규약 문서화 및 이중 시간 Log 도메인 계약 고정

총괄표의 M0 완료는 기존 도메인 계약의 완료 기준을 뜻한다. M1 진입 전에 추가한 품질 게이트의 검증 상태는 `TX-010`에서 별도로 추적한다.

- [x] **`TX-007`**: `docs/milestones.md`, `docs/contracts.md` 신설 및 `docs/architecture.md` 도구 채택·보류 매트릭스 반영
- [x] **`TX-008`**: `components/log` 순수 도메인 계약(`schema.cljc`, `id.cljc` UUIDv7/UUIDv5, `format.cljc`, `api.cljc`), 소급·마이그레이션 단위 테스트 및 `bb check` / `just check` 테스트 통합 (`smoke-kondo` 정리 포함)
- [x] **`TX-009`**: `justfile`에 UTF-8 개발 REPL 진입점 `just repl` 추가
- [x] **`TX-010`**: M1 진입 전 Fail-fast 품질 게이트(`bb check` / `just check`), JVM 테스트 전용 Malli 계측, `matcher-combinators` 구조 비교 및 `test.check` 속성 테스트 도입 ([ADR-0002](adr/ADR-0002-code-quality-guardrails.md))

### M1 — Datalevin Log SSoT 및 상주 서버 기동
- [x] **`TX-011`**: `components/store` Datalevin Log 스키마(`:log/at` Valid Time, `:log/sys-at` System Time, `:log/day`는 `:log/at` 기준, `:log/id`는 `:db.type/uuid`)와 가변 `:day/*` 실체, 핵심 쿼리 3종(`get-day-view`, `query-logs`, `inspect-props`), 평문/EDN 익스포트 및 빈 DB `import-edn!` 무손실 복원 실증
- [x] **`TX-012`**: `components/store` Malli 공개 계약 강화(`:any`·깡통 `:map` 제거, `store.schema` 직접 참조) 및 `AGENTS.md` 스키마 밀도 규율 명시
- [x] **`TX-013`**: `bases/server` Integrant 3키 조립(`:qs.server/store`, `:qs.server/handler`, `:qs.server/http`), Reitit + Muuntaja EDN/JSON/Transit HTTP 관문(`/sys/*`, `/q/*`, `/cmd/*`) 및 JDK 루프백 통합 테스트
- [x] **`TX-014`**: 개발 워크벤치(nREPL·`integrant.repl`·Portal·`clojure.datafy/nav`)와 무의존 `store/navigable`, 프로덕션 `projects/server`·`scripts/qs-server.sh`·일반 `systemd --user` 유닛, 상주 프로세스 `SIGTERM`·재기동 영속성 스모크 검증
- [x] **`TX-015`**: 헤드리스 단일 JVM 통합 개발 스택(`just dev`)과 포트 체계(`18081` HTTP / `8001` nREPL / `8002` 헤드리스 Portal) 표준화

### M2 — 4계층 Babashka CLI (`qs`) 및 파이프 연동
- [x] **`TX-016`**: 4계층 Babashka 코어 CLI(`qs`)와 `scripts/qs`·`just qs`, `pretty`/`edn`/`tsv` 출력, `bb test-cli` 품질 게이트 통합, 루프백 E2E 검증
- [x] **`TX-017`**: XDG 사용자 설정(`config.edn` 우선순위·출처, `config init` 600 권한·`--force` 보호), `rg` 기반 `qs grep`·`fzf` 기반 `qs browse`와 TSV ID 재복원, 심볼릭 링크 전역 `qs` 설치 및 루프백 E2E 검증

### M3 — 다중 기기 통신, 오프라인 스풀·과거 마이그레이션 및 1차 승격
- [x] **`TX-018`**: `bases/server` 3등급 Bearer 토큰(`:read`/`:append`/`:admin`) 인증 관문·Fail-Closed 설정·`whoami`/`:auth/mode`, CLI `QS_TOKEN`·마스킹·`whoami`·401/403 안내, 계약·운영 런북·Tailscale HTTPS 절차
- [x] **`TX-019`**: CLI 소스·테스트를 `bases/cli`로, 무의존 Babashka 구성을 `projects/cli`로 이관. `qs` 동작·계약과 서버 경계 유지
- [ ] **`TX-020`**: `POST /cmd/log/batch` 공용 멱등 배치 엔드포인트 + 데스크톱 오프라인 스풀(`~/.local/state/quicksilver/spool.edn`). `qs sync` 재시도 시 오프라인에서 부여한 UUIDv7을 재사용
- [ ] **`TX-021`**: `qs import` 과거 기록 마이그레이션 파이프라인(결정론적 UUIDv5 및 `:log/props`에 `:import/key` 보존), 동일 샘플 2회 적재 멱등 검증(`:inserted 0 :skipped N`)
- [ ] **`TX-022`**: 모바일 경량 캡처 진입점(초경량 PWA + IndexedDB 스풀 또는 안드로이드 HTTP 단축어)을 `/cmd/log/batch`에 연결
- [ ] **`TX-023`**: 축적 데이터 대상 `inspect-props` 진단 및 상위 키 1~3개 1급 속성 승격·일회성 백필

---

## 3. 보류 항목 및 M4–M5 확장 접합면

### 인프라 보류 항목
- **NixOS 선언적 배포 모듈과 `sops-nix`:** M1–M3 안정화까지 보류한다. 이후 영구 배포·시크릿 자동화가 필요해지면 별도 TX로 검토한다.

### M4 — 캘린더 주권 및 외부 브리지
- Radicale(`.ics` 파일시스템) + `vdirsyncer`(Google Calendar 브리지) + DAVx5 3분할 컬렉션(`personal` / `shared-bridge` / `external-sub`).
- `components/cal` 어댑터가 `.ics`를 Datalevin 공통 시간축에 투영해 `/cal/*`와 `GET /q/today`에 합류.

### M5 — 사용자 공간(`/home/user/*`) 활성화, MCP 연동 및 시각 워크벤치
- 사용자 공간에 노트·프로젝트 작업대·아티팩트·폴더 단위 tldraw 캔버스를 배치하고 `nextjournal/beholder` 파일 워처로 인덱싱.
- `/mcp`에 `latacora/mcp-sdk`(대안 `plumcp`)를 마운트하고 Malli 기반 MCP Tool/Resource 노출. 단일 EDN 계약 레지스트리는 연산이 10개를 초과하거나 M5에서 MCP 서버를 연결할 때 도입.
- 데이터 백엔드가 3개 이상으로 분화되면 Pathom 3(EQL) 경계 쿼리 검토. SCI·Missionary·Cognitect Transit 직접 도입은 필요 시에만 검토하며, M2의 Muuntaja 콘텐츠 협상과는 별개다.
