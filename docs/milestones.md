# Quicksilver Milestones (M0–M5)

목표·완료 기준·트랜잭션(`TX-xxx`)을 추적하는 상태판이다. 현재 구현은 [핵심 계약](contracts.md), 도구 투입·보류 기준은 [아키텍처](architecture.md), 실행 범위와 결과는 [트랜잭션 로그](tx/)를 따른다. M4–M5 커널과 공통 브릭의 목표는 [ADR-0008](adr/ADR-0008-five-element-kernel-and-shared-bricks.md)에 근거하며, 아래의 예정 항목은 활성 계약이 아니다.

## 1. 총괄 로드맵

| 단계 | 핵심 목표 | 구조 대상 | 투입 도구 | 완료 기준 (Exit Criteria) | 상태 |
|---|---|---|---|---|---|
| **M0** | 규약 문서화 및 이중 시간 Log 도메인 계약 고정 | `docs/`, `components/log` | Polylith, Malli, `clj-kondo`, `mise`, `just` | `just check` 무경고 + UUIDv7/v5·소급·마이그레이션 케이스 포함 단위 테스트 통과 | 완료 |
| **M1** | Datalevin Log SSoT 및 상주 서버 기동 | `components/log`, `components/store`, `bases/server`, `projects/server` | Datalevin, Integrant, Reitit + Muuntaja, nREPL, Portal | 상주 프로세스 재기동 생존 + `curl`/nREPL 왕복 검증 + `.edn` 덤프 100% 무손실 복원 확인 | 완료 |
| **M2** | 4계층 Babashka CLI (`qs`) 및 파이프 연동 | `bases/server`, `bases/cli`, `projects/cli` | Babashka (`bb`), `babashka.cli`, `babashka.http-client`, `babashka.process`, `babashka.fs`, `fzf`/`rg` | `qs add`/`today`/`logs` 즉각 응답, `fzf`/`rg` 파이프 연동 및 실제 일상 기록 개시 | 완료 |
| **M3** | 다중 기기 운영, 무손실 복원, 데스크톱 오프라인 합류 | 서버·CLI, `components/id` | Tailscale, Bearer 토큰, `components/id`, EDN Lines 스풀, Datalevin EDN 백업, Babashka, SecureRandom, systemd | 백업→빈 DB 복원 드릴, 재전송 시 중복 없는 `qs sync`, 상주 운영·토큰 위생 절차 확인 | 완료 |
| **M4** | 정체성·지칭, 확정 전이와 시야 분리, Primary/Aux/Derived 복구 경계 | `components/proto`·`components/entity`·`components/ttt`·`components/horizon`·`components/evt`(활성) | Malli, Datalevin AVET 큐, 정책 EDN, 분리 `.edn.zst` 아카이브 | 지칭 역추적, 확정 전이와 읽기 투영 분리, Aux GC 참조·핀 보호 및 Primary 복원 유지 | 완료 |
| **M5** | 사용자 문서 핸들, 파생 검색 캐시, 후속 인터페이스 | `/home/user/*`, `:doc/*`, 벡터 캐시, 모바일·`/mcp`·`/cal/*` 진입점(예정) | `.md`, CAS, Datalevin HNSW, PWA/Android, MCP, 캘린더 어댑터 후보 | 외부 파일 저장 충돌 확인, 정본과 독립된 캐시 재구축, 후속 인터페이스 경계 연동 | 예정 |

등록된 M0–M3 경로는 `/q/*`, `/cmd/*`, `/sys/*`다. `DEFAULT_USER = "user"`인 `/home/user/*`와 후속 어댑터 경로는 예약 상태이며 활성화는 각각의 후속 TX에서 결정한다.

> **운영 전환점 (M2 → M3):** M2 완료 직후 최소 2주간 신규 추상화를 멈추고 `qs add`, `qs focus`, `qs today`로 일상 데이터를 축적한다. 속성 승격은 실제 반복 조회가 입증될 때 별도 TX에서 검토한다.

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

### M3 — 다중 기기 운영·무손실 복원·오프라인 합류

- [x] **`TX-018`**: `bases/server` 3등급 Bearer 토큰(`:read`/`:append`/`:admin`) 인증 관문·Fail-Closed 설정·`whoami`/`:auth/mode`, CLI `QS_TOKEN`·마스킹·`whoami`·401/403 안내, 계약·운영 런북·Tailscale HTTPS 절차
- [x] **`TX-019`**: CLI 소스·테스트를 `bases/cli`로, 무의존 Babashka 구성을 `projects/cli`로 이관. `qs` 동작·계약과 서버 경계 유지
- [x] **`TX-020`**: [현행 계약](contracts.md)을 5장 경계 기판으로 재편하고, 설계·운영 세칙을 이관. [ADR-0008](adr/ADR-0008-five-element-kernel-and-shared-bricks.md) 고정(코드 무변경).
- [x] **`TX-021`**: 관리자용 `GET /sys/export`·`qs export`·SHA-256 사이드카와 빈 DB 복원·재추출 동치 드릴. 변조·비빈 DB 거부와 실제 재기동 후 로그·일일 실체 보존 검증.
- [x] **`TX-022`**: 데스크톱 오프라인 스풀(`~/.local/state/quicksilver/spool.ednl`)과 `qs sync`. 기존 배치 적재의 멱등성을 이용해 최초 UUIDv7을 재사용하고, 외부 의존성 0 순수 `.cljc` `components/id`(UUIDv7/v5)를 추출. Babashka `:deps {}` 유지.
- [x] **`TX-023`**: 상주 운영·토큰 위생. 루프백과 Tailscale HTTPS, 파일 권한·교체·회수, Fail-Closed 및 운영 장애 대응을 검증.

### M4 착수 전 — 커널 설계 개정

- [x] **`TX-024`**: [ADR-0008](adr/ADR-0008-five-element-kernel-and-shared-bricks.md)의 Primary/Aux/Derived 복구 경계, 비인간 `:evt/*` 원장, `:ttt/*`와 `horizon` 분리를 확정하고 M4–M5 번호를 재정렬(문서만 변경, [TX 원장](tx/2026-12.md#tx-024)).

### M4 — 정체성·지칭·전이와 보조 원장 (완료)

- [x] **`TX-025`**: 두 번째 도메인 `components/entity`(`:anchor/*`·`:desig/*`)와 저장소 연동. `components/proto`(Malli만 의존)로 공통 봉투·시간·스키마·`props`를 추출하고 유일성·병합·구버전 스냅샷 복원까지 검증([TX 원장](tx/2026-12.md#tx-025)).
- [x] **`TX-026`**: HTTP·CLI 지칭 해석과 언급 역추적. `GET /q/resolve`·`/q/refs`, `qs anchor`·`qs ref`, Derived `:log/mention-keys`와 병합·핸들 재할당 기간 필터를 구현하고 HTTP 12경로 권한을 검증([TX 원장](tx/2026-12.md#tx-026)).
- [x] **`TX-027`**: `components/ttt`·`:ttt/due-at` AVET 글로벌 큐, 최근 언급을 보호하는 Janitor, `components/horizon` 순수 시야 투영. `:ttts` Primary 정본과 파생 큐의 복원 경계를 검증([TX 원장](tx/2026-12.md#tx-027)).
- [x] **`TX-028`**: TTT·시야·Janitor HTTP 8경로와 `qs horizon`·`qs ttt`, `bases/cli` 서브커맨드 모듈 분할. Babashka `:deps {}` 경계를 유지하고 Polylith Warning 207을 해소([TX 원장](tx/2026-12.md#tx-028)).
- [x] **`TX-029`**: `components/evt`의 단일 비인간 `:evt/*` 원장, 종류별 `retain-days` 정책표, Primary 참조·핀 GC 보호, `zstd-jni` `.edn.zst` 분리 아카이브, Primary 스냅샷 격리와 Janitor `:ops/ttt-tick` 기록([TX 원장](tx/2026-12.md#tx-029)).
- [x] **`TX-030`**: 비인간 `:evt/*` 원장을 HTTP 6경로·CLI(`qs evt`)·오프라인 `just evt-*` 래퍼로 노출하고 `qs horizon` TSV `%.2f`·CLI 테스트 정식 등록을 마감해 M4를 완료([TX 원장](tx/2026-12.md#tx-030)).

### M5 — 물리 문서·파생 검색·후속 인터페이스

- [ ] **`TX-031`**: 사용자 공간의 외부 `.md` 파일을 `:doc/*` 핸들로 연결. 에디터 undo/redo, `:doc/rev` CAS, Git 이력을 분리.
- [ ] **`TX-032`**: Datalevin HNSW 벡터 인덱스를 Derived 검색 캐시로 도입. 정본 백업과 분리해 재구축을 검증하고, 실제 소비자가 있을 때만 `:cue/*` 결합 탐색을 검토.
- [ ] **`TX-033+`**: PWA(IndexedDB 스풀) 또는 Android HTTP 캡처, `/mcp` 및 `/cal/*` 연동을 후속 TX로 검토. 모바일은 멱등 배치 적재와 결합하고, `/mcp`는 Malli 기반 Tool/Resource 후보(`latacora/mcp-sdk`, 대안 `plumcp`)를 검토한다.

---

## 3. 번호 미배정·보류 항목

- **과거 기록 가져오기·속성 승격:** `qs import` 파이프라인(결정론적 UUIDv5, `:import/key` 보존, 재적재 시 `:inserted 0 :skipped N`)과 `inspect-props` 기반 상위 키 1~3개의 일회성 백필은 별도 TX에서 검토한다.
- **캘린더 브리지:** `/cal/*`는 예약 상태다. Radicale(`.ics`), `vdirsyncer`(Google Calendar), DAVx5 컬렉션(`personal` / `shared-bridge` / `external-sub`) 및 `components/cal`을 통한 공통 시간축·`GET /q/today` 합류의 구체 번호는 `TX-033+`에서 별도 배정한다.
- **시각 워크벤치:** 사용자 공간의 노트·프로젝트 작업대·아티팩트, 폴더 단위 tldraw 캔버스 및 `nextjournal/beholder` 워처는 후속 검토 대상이다.
- **인프라와 도구:** [아키텍처의 보류·승격 기준](architecture.md#메타-속성-채택과-점진적-형식화)을 따른다. 데이터 백엔드가 3개 이상일 때 Pathom 3(EQL)을 검토한다. SCI·Missionary·Cognitect Transit 직접 도입은 필요 시 검토하며 현재 Muuntaja 협상과는 별개다.
