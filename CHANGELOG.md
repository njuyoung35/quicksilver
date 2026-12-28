# 변경 이력

Quicksilver의 주요 변경 사항을 이 문서에 기록합니다. 형식은 [Keep a Changelog 1.1.0](https://keepachangelog.com/ko/1.1.0/)을 따르며, 버전은 [Semantic Versioning](https://semver.org/lang/ko/)을 따릅니다.

## [Unreleased]

### Added

- Issue #10 사용자 승인 D1에 따라 Planning 후보·가용 구간·예상 소요·지식 판단을 `?view=lab` 실험 표면(명시적 titlebar `실험` 진입)으로 분리했습니다. Today는 후보 카드 없이 한 날짜의 기록에 집중하고, 기존 Capture의 명시적 실행 기록과 Resume은 그대로 유지합니다. 후보 상태는 `규칙상 가능/차단`, 계획 표시는 `세션 후보(저장된 채택 아님)`로 한정하며 지식 로딩 오류 시 판단하지 않습니다.
- Issue #10 리뷰 대응으로 지속 웹 세션 게이트웨이를 추가했습니다(ADR-0014). 같은 HTTPS 공개 포트에서 `/` 웹 PWA, `/web/session` 세션, `/q`·`/cmd`·`/sys` 브라우저 BFF, `/.api` 기존 M4 bearer API를 분리합니다. 세션은 서버 메모리·opaque HttpOnly/Secure/SameSite 쿠키·세션별 CSRF/Origin 검증·유휴 30일/절대 90일·로그아웃으로 관리하고, admin·역할 불일치 토큰은 거부하며 raw bearer를 브라우저 스토리지/URL/로그/SW/상태에 두지 않습니다.
- 단일 공개 포트 preview용 `scripts/preview-web.sh`와 E2E 실행마다 고유 임시 디렉터리·빈 포트를 쓰는 `tool/test-browser.mjs`를 추가했습니다. 빌드는 검증한 release 디렉터리를 만들고 `current`/`dist` 심링크를 원자적으로 전환하며 `version.json`에 build·commit·tools·artifact를 기록합니다.
- PWA 서비스 워커 등록 실패를 사용자에게 알리는 닫기 가능한 알림을 추가했습니다.

- M5 `TX-031`의 M4 기준선 위에 웹 워크벤치 기반을 추가했습니다. `components/ui`가 테마 역할·`vloc`/container/view 명세·Hiccup primitive를, `components/workbench`가 순수 Capture 상태와 Nexus 효과 요청을, `bases/web`가 Replicant 렌더·Nexus effect·메모리 자격 증명·same-origin EDN HTTP를 담당합니다.
- `projects/web`에 shadow-cljs 3.5.15, Node 22, Playwright 1.65.2 기반 빌드·정적 자산·미리보기 리버스 프록시·CLJS Node 테스트·실제 브라우저 테스트를 추가했습니다. `just web-install|web-dev|web-build|web-test-cljs|web-test-browser|web-test`로 실행합니다.
- Capture 화면은 UUIDv7·발생 시각·IANA 시간대를 전송 전에 확정하고, 서버 timeout·401/403 후 같은 UUID payload를 재사용하며, 실패 시 초안을 유지합니다. read/append 토큰은 탭 메모리에만 보관하고 admin 토큰을 웹에 넣지 않습니다.
- `TX-032` Today/Timeline을 추가했습니다. `/q/day/:day`·`/q/today`를 날짜·시간대·소급 조건·요청 ID와 함께 호출하고, `log/day->view-model`로 entry/checkpoint를 투영하며 서버의 소급 적재 그룹·초점·원본 시간대와 적재일을 보존합니다. 401/403/네트워크/빈 날짜/읽기 토큰 없음 상태를 구분하고, Capture ACK 뒤 읽기 자격이 있으면 기록일을 다시 불러옵니다.
- `TX-033` 계획 지식과 순수 판정 API를 추가했습니다. `docs/knowledge/planning.edn` Version 1 초안을 단일 정본으로 두고, `components/planning`의 `evaluate`·`available-windows`·`summarize-windows`·`fit-window`·`estimate-summary`가 결여=`unknown`·명시적 부정=`blocked`·확정 차단과 미확인 근거 보존, 절대 시점 반개구간, 겹침 증거, 단일 연속 구간 적합, 완료·근거 확인 관측만의 추정 요약을 제공합니다. JVM과 CLJS가 같은 fixture를 실행합니다.
- `TX-034` Today 후보와 Resume을 추가했습니다. 작업명·예상 소요·연속 필요·가용 구간·점유 시간·장비·선행 준비를 세션 typed data로 두고 순수 planning API로 차단/미확인/가능 판단과 가용 합계·최장 연속·겹침 근거를 보여줍니다. 19:00–21:00, 55분/최장 30분, 통화 취소 65분/최장 40분 사례는 명시적 가상 예시에서만 제공하고 예시에서 선택·기록을 막습니다. 실제 수행은 기존 Capture로 저장하며 선택적인 `:planning/spent-min`·`:planning/outcome`·`:planning/resume`·`:planning/action-kind`·`:planning/action` props를 만들고, 값이 미상이면 키를 만들지 않습니다. 사전 점검 완료는 본 검사를 완료로 바꾸지 않습니다.
- 웹 앱은 계획 지식 정본을 `/knowledge/planning.edn` 정적 파생 자산으로 로딩합니다. Resume은 저장된 `:planning/*` 로그에서 재개 지점을 파생하고 기록 부재를 미수행으로 단정하지 않습니다. 모바일 하단·데스크톱 활동 막대는 Today·Capture·Resume 3개 목적지를 제공합니다.
- 모바일 하단 Today/Capture/Resume 내비게이션 56px·safe area, 데스크톱 48px 활동 막대·260px 날짜 선택 사이드바, 760px 읽기 폭과 타임라인 8px 행 간격·24px 그룹 간격을 적용했습니다. 요청 응답 순서가 뒤바뀌어도 현재 날짜를 덮지 않습니다.
- `TX-035` 독립 Go TUI `qs-tui`를 추가했습니다. `native/tui` 모듈은 Bubble Tea·Lip Gloss·Bubbles와 `net/http`만으로 기존 `/q/today`·`/q/day`·`/q/horizon`·`/q/refs`·`/q/logs`·`/cmd/log`를 소비합니다. Today/Timeline·Horizon·명시적 `:planning/resume` 기반 Resume·Capture와 역할별 read/append 자격, 201/200·401/403·연결 실패 구분, UUID/at/tz 본문 고정과 재시도, terminal escape 제거, 60×20·80×24·120×32·160×40 레이아웃과 golden transcript를 제공합니다. 계획 판정은 Go에 복제하지 않습니다.
- `TX-036` Pocket Capture PWA를 추가했습니다. `projects/web`에 manifest·Capture 바로가기·192/512/마스크 가능/Apple 아이콘·standalone 설치 메타와 빌드 해시 기반 서비스 워커를 추가하고, 정적 셸(버전 쿼리 CSS/JS·manifest·아이콘·정적 지식)만 precache합니다. `/sys`·`/q`·`/cmd`·`Authorization` 요청·POST는 캐시하지 않습니다.
- Capture 제출은 UUIDv7·`at`·`tz`·본문·선택 props를 고정해 `quicksilver-outbox` IndexedDB에 origin별로 저장하고, IndexedDB 트랜잭션 완료 뒤 **이 기기에 저장됨**을 표시한 다음 정확한 EDN을 `POST /cmd/log`로 보냅니다. 201 inserted 또는 200 skipped(빈 entries 허용) 서버 확인 후 제거하고, 로컬 저장 실패 시 원문을 유지합니다. 네트워크·타임아웃·5xx는 자동 3회와 수동 재시도, 401/403은 재인증 뒤 재시도, 다른 4xx는 원문·오류 보존입니다.
- 대기열은 Capture 화면·기록 nav 배지·서버 저장 확인에 표시하고, 대기 건수와 기기 데이터 삭제 시 유실 위험을 안내합니다. Web Locks와 BroadcastChannel로 멀티탭 ACK를 조정하고 서비스 워커 갱신·앱 재시작에도 큐를 보존합니다. 실제 스마트폰 설치·홈 화면 바로가기·IME·safe area는 미검증이며 Playwright 에뮬레이션으로 검증한 범위입니다.
- `TX-037` Calendar·Effort·Horizon 읽기 탐색을 추가했습니다. Calendar는 기존 `/q/day` day view로 Day/Week를 조회하고 현지 월요일–일요일 경계·요청 ID 경쟁·일부 날짜 실패·빈 날짜를 구분합니다. Effort는 `/q/anchors`·`/q/anchors/:id`·`/q/resolve`·`/q/refs`로 앵커 상세·관련 기록을 읽고 모호한 지칭 후보를 자동 선택하지 않으며 병합·퇴역 출처를 표시합니다. Horizon은 `/q/horizon?lens=`과 `/q/ttt/queue`를 읽기 전용으로 보여줍니다. 기록 선택에서 Effort로 갔다가 원래 날짜·선택·스크롤·포커스로 돌아오는 세션 복귀와 읽기 토큰 없음 상태를 추가했습니다.
- Calendar·Effort·Horizon은 서버·DB·M4 API·인증·CLI·TUI 계약을 바꾸지 않습니다. 웹은 admin 토큰을 받지 않으며 브라우저 테스트 fixture 준비에만 disposable admin 토큰을 사용합니다. 모바일 상단 탐색 3모드와 데스크톱 활동 막대 6목적지, 260px 보조 사이드바, 760px 읽기 폭을 적용하고 Atlas와 외부 캘린더는 M5에서 제외했습니다.
- `TX-031`~`TX-038`을 M5 생활 접점 워크벤치로 재배정하고 이전 Doc/HNSW 예약을 번호 없는 보류 항목으로 이동했습니다.
- `TX-038` M5 최종 검증·패키징을 완료했습니다. 실제 disposable HTTP/DB와 Chromium에서 34개 Playwright 테스트(5 viewport, 360px 긴 앵커 지칭 줄바꿈, 늦은 응답·부분 실패, 모호 후보, 병합/퇴역, 읽기 권한 없음, 새 브라우저 Resume)를 통과했습니다. JVM 200 tests/3321 assertions, CLI 53 tests/876 assertions, CLJS 11 tests/203 assertions다.
- 독립 Go TUI를 60×20·80×24·120×32·160×40 로컬 PTY에서 실행하고 이전 날짜 Resume 기록을 같은 source ID·명시 props로 확인했습니다. compiled `qs-tui` 0.1.0, Go 11패키지 `tui-check`·race 통과. disposable DB `qs export -o` 뒤 `just backup-drill`에서 `logs=33 days=0`·SHA-256 검증을 통과했습니다.
- README를 M4/M5 실제 구조·실행 명령·검증 경계에 맞게 갱신하고, 운영 런북에 M5 최종 검증 기록을 추가했습니다.

### Changed

- Planning 후보·지식 판정의 실험 표면을 Today와 분리하고, 상태·계획·지식 오류 표기를 `규칙상`/`세션 후보`/`지식 정본 오류`로 정직하게 바꿨습니다. Resume은 `:planning/resume`이 있는 기록을 먼저, 각 묶음은 최신순으로 표시하고 조회 범위·malformed props 처리 기준을 UI와 테스트에 일치시켰습니다.
- 연결 설정에 현재 세션 유형(`이 브라우저에 저장`/`이번만`)을 표시하고, 기억된 세션이 브라우저 프로세스 전체 재시작 후에도 유지되는 Playwright 회귀 테스트를 추가했습니다. 로그인 유지 쿠키는 90일 Max-Age이고, `이번만`은 브라우저 세션 쿠키다.
- Calendar 선택 상세를 선택 행 바로 뒤에 표시하고, 같은 기록의 주간 발생·적재 두 출현을 client view-day/facet 키로 구분해 실제 선택 행만 복원·스크롤·포커스합니다. Calendar `오늘`은 자정 이후 host의 현재 현지 날짜를 재계산합니다.
- 태블릿 사이드바는 layout-spec의 92vw·최대 360px drawer 토큰을 사용하는 overlay로 표시하고, titlebar aria 상태·backdrop·Escape·기하를 일치시켰습니다. 데스크톱 260px 사이드바와 760px 읽기 폭은 유지합니다.
- Calendar·Effort의 앵커 연결은 현재 `/q/resolve`·`/q/refs` 해석만 따른다는 `현재 지칭 해석` 문구를 추가하고, 기록 당시 대상·소유 관계를 확정하지 않습니다. Effort 목록은 선택한 앵커의 기존 지칭을 표시하며 `/q/anchors`의 지칭 미포함 한계를 명시합니다.
- 브라우저 자격 증명을 탭 메모리에만 두던 ADR-0009 결정을 웹 세션 게이트웨이(ADR-0014)로 대체했습니다. M4 37개 라우트·3역할 토큰·DB·CLI/TUI 계약은 그대로이며, 브라우저는 세션 쿠키+CSRF, CLI/TUI는 `/.api` bearer를 사용합니다. 이제 새로고침·앱 재개 후에도 세션이 유지되고 게이트웨이 재시작 시 다시 인증합니다.
- PWA 서비스 워커는 자기 shell cache만 정리하고, `/web`·`/.api`를 캐시하지 않습니다. 공개 지식은 검증된 `planning.edn`만 포함합니다.
- Calendar·Effort·Horizon의 현재 지칭·선택·복원, Calendar 자정·주간 두 출현, Resume memo-first·malformed props, 태블릿 drawer, Planning 실험 경계에 대한 회귀 테스트를 추가했습니다.
- Horizon의 `:due-in-days`를 두 자리 소수로 표시하고 TTT 큐의 마감은 현지 날짜로 표시하도록 정리했습니다. 360px Calendar의 긴 앵커 지칭 버튼은 카드 안에서 줄바꿈하며 가로 넘침을 만들지 않습니다.
- `AGENTS.md`의 개발 SemVer 안내를 `0.1.x`로 갱신하고 `v0.1.0`을 M4 기준선으로 명시했습니다.
- CI에 Go TUI(fmt/vet/test/race/build)와 게이트웨이 테스트를 추가하고, CLJS Node suite에 workbench api/date/explore contract를 포함했습니다.
- CI에 웹 CLJS·실제 브라우저 테스트 작업을 추가했고, 아키텍처에 Core/Knowledge/Life/Clients 제품 책임과 구 Workbench 자산 계승 판정을 기록했습니다.

### Fixed

- Planning 실험 화면의 후보 위치·채택 표기·지식 오류 처리, Resume 순서·malformed props, Calendar 자정·선택 출현, 태블릿 drawer 폭 0 문제를 수정했습니다.
- 실제 Galaxy S24 Ultra 확인에서 Chrome 완전 종료 후 로그인 화면으로 돌아가는 현상을 세션 유형 표시로 드러냈습니다. 기억된 로그인은 전체 브라우저 재시작 후에도 유지됨을 재현 테스트로 확인했으며, `이번만` 로그인은 설계상 브라우저 종료 시 사라집니다.

## [0.1.0] - 2026-12-25

M0~M4(`TX-001`~`TX-030`) 완료 기준선 — 5원소 커널과 운영·백업 경계가 모두 갖춰진 첫 상주 배포 가능 릴리스.

### Summary
- **아키텍처 (Polylith):** 8개 컴포넌트(`id`, `proto`, `log`, `entity`, `ttt`, `horizon`, `evt`, `store`), 2개 베이스(`cli`, `server`), 3개 프로젝트(`cli`, `server`, `development`). `.clj-depend` 단방향 경계 잠금 및 `poly check` 경고 0건.
- **3계층 저장 경계 (`ADR-0008`):**
  - **Primary (복구 불가 정본):** 불변 발생체 `log`·자연 좌표 `day`, 프레게식 지속체 `:anchor/*`·`:desig/*`, 확정 시간 전이 `:ttt/*`. 무손실 `.edn` 스냅샷 + SHA-256 검증 + `just backup-drill` / `just restore`.
  - **Aux (선택 보존 보조 원장):** 단일 비인간 원장 `:evt/*` (`dedupe-key` UUIDv5 멱등 적재, 보존 정책표, pin·Primary 참조 GC 보호, `zstd-jni` 분리 `.edn.zst` 아카이브 및 `just evt-{archive,verify,import,gc}`).
  - **Derived (완전 재계산):** `:desig/unique-key`, `:log/mention-keys`(본문 `@handle`/대문자 `:code` 역추적), `:ttt/due-at`(AVET 글로벌 큐), DB 쓰기 0인 상위 읽기 렌즈 `components/horizon` (`:lens/work`, `:lens/review`, `:lens/all`).
- **인터페이스 & 보안:**
  - **HTTP (`bases/server`):** 37개 라우트, 256비트 `qs_` Bearer 토큰 + 3역할 권한 분리(`:read`, `:append`, `:admin`), `SIGTERM` 멱등 종료(`scripts/qs-server.sh`) 및 `systemd` 상주·타이머 런북.
  - **CLI (`bases/cli`, Babashka `:deps {}` 무의존):** `qs add|logs|day|focus|sync|stats|props|whoami|export|anchor|ref|horizon|ttt|evt`, 불변 `qs add` 오프라인 스풀, `rg`/`fzf` 직결 TSV 출력.

### Notes
- `0.0.1`~`0.0.18` 구간은 M0~M4 개발 이력으로 아래에 보존하며, 본 `v0.1.0`부터 정식 SemVer 태깅을 시작함.

## [0.0.18] - 2026-12-24

### Added

- HTTP 6경로 Aux EVT 인터페이스를 추가했습니다: `:read`의 `GET /q/evts`·`GET /q/evts/:id`, `:append`의 `POST /cmd/evt`·`POST /cmd/evts`, `:admin`의 `POST /cmd/evt/pin`·`POST /sys/evt/gc`. GC는 바디·필드 생략 시 `:dry-run? true`, `:allow-purge-archived? false`입니다.
- `qs evt add|ls|show|pin|unpin|gc`를 추가했습니다. `--ref`가 UUID이면 `/q/resolve` 없이 직통 전송하고, 비-UUID는 선해소 후 실패 시 UUID 직접 지정을 안내합니다. 6열 EVT TSV와 `:read`/`:append`/`:admin` 권한 분리를 적용했습니다.
- `quicksilver.server.evt-ops`와 `just evt-archive|evt-verify|evt-import|evt-gc` 오프라인 유지보수 진입점을 추가했습니다.
- `systemd` Aux 아카이브·GC 타이머와 LMDB 잠금 주의사항을 운영 런북에 추가했습니다.

### Changed

- Babashka CLI 테스트에 `quicksilver.cli.ttt-test`·`quicksilver.cli.evt-test`를 정식 등록하고 `main_test.clj`의 임시 우회 fixture를 제거했습니다.
- `qs horizon --format tsv`의 `due_in_days`를 `Locale/ROOT` 기준 `%.2f`로 정리해 원시 긴 부동소수점 표기를 제거했습니다.
- M4 5원소 커널과 HTTP·CLI Aux 경계를 완료 표기했습니다.

## [0.0.17] - 2026-12-24

### Added

- 순수 `components/evt` 브릭에 비인간 Aux `:evt/*` 정규화·UUIDv5 `dedupe-key`·종류별 보존 정책·GC 계획 계약을 추가했습니다.
- 저장소에 EVT 멱등 적재·필터 조회·pin 전이·Primary 참조/핀 보호 GC를 추가했습니다. `:log/body`와 `:log/props`·`:anchor/props`·`:day/props`·`:ttt/props` 스캔은 만료 후보가 있을 때만 수행합니다.
- `com.github.luben/zstd-jni` 1.6.0-3으로 EVT를 별도 `.edn.zst` 아카이브와 `600` 권한 `.sha256` 사이드카에 원자 게시하고, 검증·멱등 복원을 지원합니다. Primary `.edn` 스냅샷과 드릴에는 EVT를 포함하지 않습니다.
- `run-ttt-tick!`은 명시 적용에서 실제 전이·연장이 발생한 경우에만 같은 트랜잭션에 `:ops/ttt-tick` EVT를 1건 기록하고 `TickReport`에 `:evt-id`를 더합니다.

### Changed

- Primary 참조 보호를 로그·이벤트 쓰기 경로에 결합하지 않고, EVT GC 배치에서만 지연 스캔하도록 유지했습니다. EVT GC는 기본 미리보기(`dry-run? true`)이며 `:zst` 보관 이벤트는 명시 `:allow-purge-archived? true` 없이 삭제하지 않습니다.
- 기존 `/sys/ttt/tick` 응답 검증 스키마가 선택 `:evt-id`를 허용하도록 동기화했습니다.

## [0.0.16] - 2026-12-24

### Added

- HTTP 8경로를 추가했습니다. `:read`의 `/q/horizon`·`/q/ttt/queue`·`/q/ttt/:id`와 `:admin`의 `/cmd/ttt/{set,transition,touch}`·`/sys/ttt/{tick,recompute}`가 TTT·시야를 노출하며, 서버 베이스가 Store 사실과 Horizon 투영을 조립합니다.
- CLI에 `qs horizon`과 `qs ttt show|queue|set|move|touch|snooze|seal|unseal|tick|recompute`를 추가했습니다. `--until YYYY-MM-DD`는 설정 시간대의 자정을 UTC Instant로 확장하고, `qs ttt tick`은 기본 미리보기이며 `--apply`일 때만 커밋합니다.
- `bases/cli`를 `opts.clj`와 `cmd/{log,sys,anchor,ttt}.clj`로 분리했습니다. `main/run`과 기존 명령·출력·종료 코드를 유지하며 `cmd/*` 상호 의존은 없습니다.

### Changed

- `qs horizon --format tsv`는 7열 고정 형식을 제공하고, `qs horizon`의 요약·항목은 `pretty`·`edn`·`tsv`로 확인할 수 있습니다. 서버의 `include-hidden`·`include-archived`는 문자열 `true`/`false`만 허용합니다.
- `POST /sys/ttt/tick`은 본문 생략과 `:dry-run?` 미지정 시 미리보기로 동작합니다. `:sealed` 해제는 명시 `unseal` 전이로만 가능하며 가변 TTT 명령은 `:admin` 전용입니다.

## [0.0.15] - 2026-12-24

### Added

- 순수 TTT 전이 엔진과 Horizon 시야 렌즈를 추가했습니다. 지정 시각과 정책으로 유휴·경과·스누즈 마감을 계산하고, 읽기 시점에만 시야 계층·attention 플래그·WIP 초과를 투영합니다.
- 저장소에 `:ttt/due-at` AVET 글로벌 큐와 Janitor를 추가했습니다. Janitor는 기본 미리보기이며, 명시 적용 시에만 최근 언급 보호 연장이나 단일 홉 전이를 커밋합니다. HTTP·CLI 노출은 후속 TX로 분리했습니다.

### Changed

- 앵커 보관·해제·병합과 TTT를 원자적으로 동기화하고 종단·병합 마감은 물리 철회합니다. 로그 적재 경로는 계속 TTT를 변경하지 않습니다.
- 버전 `1` Primary 스냅샷에 `:ttts` 정본 벡터를 추가했습니다. 파생 마감은 저장하지 않고 복원 시 AVET 큐를 재계산합니다. 구버전 스냅샷은 그대로 복원할 수 있습니다.

## [0.0.14] - 2026-12-24

### Added

- 본문 언급 파서(`entity.extract-mentions`)와 Derived `:log/mention-keys` 인덱스를 추가했습니다. URL·이메일·소문자 산문을 제외하고 한국어 조사 경계를 처리하며, 앵커 병합과 핸들 재할당 기간을 구분해 역추적합니다.
- HTTP에 `:read` 조회 4종(`/q/resolve`, `/q/anchors`, `/q/anchors/:id`, `/q/refs`)과 `:admin` 변경 8종(앵커 생성·보관·병합, 지칭 추가·퇴역·대표, `/sys/rebuild-mentions`)을 추가했습니다. `:append`은 가변 지칭 경로에서 403으로 차단됩니다.
- CLI에 `qs anchor` 하위 명령과 `qs ref` 역추적·`--resolve-only`·TSV 출력을 추가했습니다. 비-UUID 대상은 `/cmd/*` 전에 서버에서 해소하며 실패 시 Fail-Closed합니다.

### Changed

- Primary 스냅샷에서 `:log/mention-keys`를 제외하고 복원·재적재 시 자동 재계산합니다. 구형 스냅샷 복원도 언급 인덱스를 복구합니다. 가변 앵커 명령은 오프라인 스풀을 사용하지 않습니다.

## [0.0.13] - 2026-12-24

### Added

- 정체성 `:anchor/*`와 지칭 `:desig/*`의 순수 도메인·저장소를 추가했습니다. 초기 지칭의 원자 생성, 스킴별 유일성, 대표 표기, 보관, 원소속을 보존하는 병합 리다이렉트를 지원합니다. HTTP·CLI 지칭 명령은 이번 버전에 포함하지 않습니다.
- 버전 `1` Primary 스냅샷에 `:anchors`·`:desigs`를 추가했습니다. 복원에서 파생 유일 키를 재계산하며 두 벡터가 없는 TX-021 스냅샷도 복원·검증할 수 있습니다.

### Changed

- Malli만 의존하는 `components/proto`로 시간·공통 스키마·결과 봉투·`props` 규약을 추출했습니다. 기존 로그 API와 일일 포매터 위치, Babashka CLI 의존성은 유지했습니다.

## [0.0.12] - 2026-12-23

### Added

- `just token-new <id> <role>`가 `SecureRandom` 32바이트 URL-safe Base64(`qs_` 접두어) 원문과 `:token/sha256` 전용 엔트리를 생성합니다. 명령은 디스크에 파일을 쓰지 않고 해시 엔트리와 한 번만 표시되는 클라이언트 토큰을 구분해 출력합니다.
- `just dev-auth-init`이 Git 비추적 `.local/auth/`(`700`)에 `dev-admin`·`dev-append`·`dev-read` 해시만 담은 `tokens.edn`(`600`)과 `QS_AUTH_TOKENS_FILE`·`QS_TOKEN` export가 있는 `dev.env`(`600`)를 생성합니다. 기존 파일은 `--force` 없이 거부합니다.
- `SIGTERM` shutdown hook이 `ig/halt!`를 멱등하게 호출하고 `Quicksilver server stopped`를 기록합니다. 종료 시 HTTP 리스너를 먼저 닫고 Datalevin 스토어를 안전하게 닫으며, 동일 DB 즉시 재기동을 지원합니다.
- [운영 런북](docs/operations.md#8-sigterm-안전-종료와-systemd-상주-서비스)에 `quicksilver.service`, 백업·드릴 주기 실행용 `quicksilver-backup.service`/`.timer`, 보관 주기 안내를 추가했습니다.

### Changed

- `.local/`을 Git에서 무시하고, `scripts/qs-server.sh`의 `exec` JVM 신호 전달과 `system`의 멱등 halt 경로를 보강했습니다. M3 마일스톤을 완료 처리했습니다.

### Fixed

- 이미 종료된 Integrant 시스템을 다시 정리할 때 Datalevin store를 중복 닫지 않도록 했습니다.

## [0.0.11] - 2026-12-23

### Added

- 외부 의존성 0의 하단 브릭 `components/id`에 UUIDv7/v5 식별자 계약을 추출했습니다. `components/log`의 `log.id`와 공개 API는 이를 위임해 하위 호환을 유지합니다.
- `qs add`가 HTTP 전송 전에 `:log/id`(UUIDv7)와 `:log/at`을 확정하고, 서버 연결 실패·HTTP `5xx` 시 권한 `600` `spool.ednl`에 적재한 뒤 종료 코드 `3`을 반환합니다. `qs sync`와 `qs sync --status`가 스풀을 검증·배치 전송·부분 보존하며 멱등 재전송을 지원합니다.
- [CLI 경계 계약](docs/contracts.md#5-cli-경계-계약-basescli)과 [운영 런북](docs/operations.md#7-오프라인-스풀과-qs-sync)에 오프라인 스풀·동기화·손상 복구 규약을 추가했습니다.

### Changed

- `projects/cli`·`projects/server`·development 별칭이 `components/id`를 조립하고, `projects/cli/bb.edn`은 `:deps {}`와 `components/id` 테스트 경로를 유지합니다. `.clj-depend`에 `id` 격리와 `log`/`cli`의 `id` 참조 경계를 추가했습니다.

## [0.0.10] - 2026-12-23

### Added

- `:admin` 전용 `GET /sys/export`와 `qs export`를 추가했습니다. CLI는 타입을 보존하는 EDN 스냅샷을 출력하거나 권한 `600` 파일과 `sha256sum -c` 호환 사이드카로 저장합니다.
- `just backup-drill`은 임시 빈 DB에 복원한 뒤 재추출 동치를 확인합니다. `just restore`는 빈 대상에만 복원하고, 제공된 체크섬이 불일치하면 DB를 열기 전에 실패합니다.

## [0.0.9] - 2026-12-22

### Changed

- CLI 소스와 테스트를 Polylith `bases/cli`로, 무의존 Babashka 실행 구성은 `projects/cli`로 이관했습니다. `qs` 실행·설치와 CLI/HTTP 계약은 그대로 유지합니다.
- 품질 게이트에서 CLI 브릭의 의존성 격리를 확인하고 Babashka 단위 테스트를 계속 실행합니다. 마일스톤의 기존 예정 `TX-019`~`TX-022`는 `TX-020`~`TX-023`으로 조정했습니다.

## [0.0.8] - 2026-12-22

### Added

- `bases/server`에 Opaque Bearer 토큰 인증과 `:read`·`:append`·`:admin` 3등급 권한 관문을 추가했습니다. 토큰을 SHA-256 32바이트로 정규화해 전 항목을 비교하고, 원문과 해시는 로그·오류 응답·`whoami`에 노출하지 않습니다.
- `QS_AUTH_TOKENS_FILE`·`QS_AUTH_TOKENS_EDN`과 코드 주입을 지원합니다. 인증 설정이 없을 때만 경고와 함께 무인증 개발 모드로 기동하며, 잘못된 설정은 Fail-Closed로 기동을 중단합니다.
- `GET /sys/whoami`와 `GET /sys/health`의 `:auth/mode`를 추가했습니다. 토큰 누락·불일치는 `401` + `WWW-Authenticate`, 권한 부족은 `403` + 요구/현재 역할을 포함한 기존 오류 봉투로 응답합니다.
- CLI에 `QS_TOKEN`·`config.edn :token` 우선순위, 토큰 마스킹, `Authorization: Bearer` 헤더 전송, `qs whoami`, `401`/`403` 안내를 추가했습니다. `--token` 플래그는 의도적으로 제공하지 않습니다.
- [운영 런북](docs/operations.md)과 [ADR-0007](docs/adr/ADR-0007-bearer-token-auth-and-capabilities.md)을 추가하고 [HTTP 계약](docs/contracts.md)에 인증·권한·CLI 토큰 조항을 반영했습니다.

### Changed

- 설정 파일 `config.edn`의 허용 키에 `:token`이 추가되었고, `qs config`는 토큰 원문 대신 마스킹된 값과 출처(`env`/`file`/`default`)만 출력합니다.
- CLI HTTP 정규화 결과가 `401`/`403`을 각각 `:unauthorized`/`:forbidden`으로 분류합니다. 설정 및 전송 오류 메시지에도 토큰 원문을 노출하지 않습니다.

## [0.0.7] - 2026-12-21

### Added

- XDG 사용자 설정 계층(`QS_CONFIG`/`XDG_CONFIG_HOME`, `config.edn`)과 `qs config`·`qs config show`·`qs config init [--force]`를 추가했습니다. 설정은 CLI 플래그 > 환경변수 > 파일 > 기본값 순으로 병합되고 각 값의 출처를 출력하며, `config init`은 `600` 권한과 기존 파일 보호를 제공합니다.
- `qs grep`(`rg` 기반 정규식·부분일치 필터)과 `qs browse`(`fzf` 기반 인터랙티브 탐색)를 추가했습니다. TSV 스트림의 6번째 열 ID로 원본 로그를 재복원하고, `rg` 0건과 `fzf` 취소(exit 130)를 정상 종료 코드 `0`으로 정규화합니다.
- `just install-cli`와 심볼릭 링크 해소가 보강된 `scripts/qs`를 추가했습니다. 저장소 밖 `/tmp`에서도 전역 `qs` 링크가 `clients/cli`를 찾아 실행합니다.

### Changed

- `QS_FORMAT` 환경변수와 `config.edn`의 `:limit` 기본 조회 상한을 CLI가 사용하도록 확장했습니다. `logs`·`grep`·`browse`는 설정값을 적용하고 CLI `--limit`이 이를 덮어씁니다.
- `clients/cli` 테스트가 설정 우선순위·파일 권한·`rg`/`fzf` 파이프·종료 코드를 검증하도록 확장됐고, M2 전체 상태를 `완료`로 전환했습니다.
- [ADR-0006](docs/adr/ADR-0006-babashka-cli-client-layer.md)에 설정 우선순위·`rg`/`fzf` TSV 파이프·전역 설치 결정을 보강했습니다.

## [0.0.6] - 2026-12-21

### Added

- `clients/cli`에 무의존 Babashka 코어 CLI `qs`를 추가했습니다. `health`, `stats`, `add`, `checkpoint`, `focus`, `today`, `day`, `logs`, `props` 서브커맨드와 `--url`/`--tz`/`--format` 공통 옵션, 반복·쉼표 태그, `--at` 시간 정규화, `--id` 멱등 재전송, `--props` EDN 입력, `-`/파이프 `stdin` 본문 입력을 제공합니다.
- `scripts/qs` 실행 래퍼와 `just qs` 레시피, `pretty`·`edn`·`tsv` 출력 계약을 추가했습니다. `tsv`는 로그 레코드 1건을 1줄로 고정하고 개행·탭을 공백으로 치환합니다.
- [ADR-0006](docs/adr/ADR-0006-babashka-cli-client-layer.md)에 4계층 Babashka 클라이언트 분리, 내장 라이브러리 무의존 전략, CLI 출력 계약을 기록했습니다.
- 헤드리스 단일 JVM 개발 스택 `just dev`와 `dev/portal-headless!`, `dev/start-dev-stack!`을 추가했습니다. HTTP(`18081`)·nREPL(`8001`)·헤드리스 Portal(`8002`)을 한 JVM에서 기동하고, `SIGTERM`/`SIGINT` 시 Portal → nREPL → `.nrepl-port` → Integrant 순서로 정리합니다.
- `just dev`는 컨테이너 포트 포워딩을 위해 개발 호스트 기본값을 `0.0.0.0`으로 두고, Portal 접속 안내에는 SSH 터널용 `127.0.0.1` 주소(`:local-url`)를 출력합니다.

### Changed

- 루트 `bb.edn` 품질 게이트가 `clients/cli`의 `clj-kondo`·`cljfmt`·`splint`와 `bb test-cli`를 함께 실행하도록 확장했습니다. CLI 테스트는 `bb --config clients/cli/bb.edn test`로 실행합니다.
- Quicksilver HTTP 기본 포트를 `18081`로 통일하고, 개발 전용 포트를 nREPL `8001`·헤드리스 Portal `8002`로 정리했습니다. nREPL·Portal은 SSH 터널 전용이며 앱 HTTP 관문과 물리적으로 분리합니다.
- `dev/go`도 `QS_HOST`(`127.0.0.1`)와 `QS_PORT`(`18081`) 기본값을 사용하도록 정합했습니다.

## [0.0.5] - 2026-12-20

### Added

- `components/store`의 무의존 `datafy`/`nav` 탐색 계층(`store.nav`, 공개 `store/navigable`)을 추가했습니다. 통계·로그·일일 뷰·속성 요약에서 로그·태그·날짜·속성 기준으로 드릴다운하며 원본 동치성·EDN·Malli 계약을 유지합니다.
- `development/src/dev.clj`에 `integrant.repl` 기반 `go`·`halt`·`reset`·`reset-all`·`system-status`와 명시 호출형 Portal·`datafy` 탐색 헬퍼를 추가했습니다. 루트 `:dev`·`:nrepl` alias에만 `nrepl`·`integrant.repl`·Portal을 고정하고 `just nrepl` 진입점을 추가했습니다.
- 프로덕션 배포 프로젝트 `projects/server`(로그·저장소·서버 로컬 루트만 사용), 상주 실행 스크립트 `scripts/qs-server.sh`, 일반 `systemd --user` 유닛 템플릿 `ops/systemd/quicksilver.service`와 [ADR-0005](docs/adr/ADR-0005-dev-workbench-datafy-and-daemon-ops.md)를 추가했습니다.
- 임시 DB와 비점유 포트로 `scripts/qs-server.sh` 기동 → `POST /cmd/log` → `SIGTERM` → 동일 DB 재기동 영속성 확인까지 실제 프로세스 스모크 검증을 수행했습니다. `dev/go`·`dev/halt` 왕복도 임시 DB·포트 `0`에서 확인했습니다.

### Changed

- `bases/server`의 `system/integrant-config`를 `m/=>` 계약이 있는 공개 함수로 승격해 `system/build-config` 결과를 `integrant.repl`이 요구하는 Integrant 그래프로 연결했습니다.
- `bb.edn`이 `development/src`를 `clj-kondo`·`cljfmt` 검사에 포함하고, 테스트는 테스트 의존성을 포함하지 않는 `projects/server`를 건너뛰어 `development` 프로젝트 문맥에서 실행하도록 정리했습니다. Splint는 `dev` 네임스페이스의 단일 세그먼트 명명 규칙 충돌을 피하기 위해 기존 `components`·`bases` 범위를 유지합니다.
- M1 전체 상태를 완료로 전환하고 `TX-014`를 완료 처리했습니다.

## [0.0.4] - 2026-12-20

### Added

- `bases/server` HTTP 관문: Integrant 3키 생명주기(`:qs.server/store`, `:qs.server/handler`, `:qs.server/http`), Reitit 라우팅, Muuntaja 콘텐츠 협상(EDN 기본, JSON·Transit+JSON)과 `/sys/*`·`/q/*`·`/cmd/*` 엔드포인트를 구현했습니다.
- `quicksilver.server.main`과 `just server` 개발 실행 진입점을 추가하고, 종료 신호 시 저장소 커넥션을 닫는 shutdown hook을 연결했습니다.
- JDK 21 내장 `java.net.http.HttpClient` 기반 루프백 통합 테스트와 [ADR-0004](docs/adr/ADR-0004-server-base-and-http-gateway.md)를 추가했습니다.

### Changed

- `components/store` 공개 API의 Malli 계약을 `schema.clj`의 구체 스키마로 조였습니다. 반환값·옵션의 `:any`와 깡통 `:map`·`[:vector :map]`을 제거하고 인자 타입·결과 봉투를 계측으로 검증하며, `AGENTS.md`에 공개 API 스키마 밀도 규율을 명시했습니다.
- HTTP 내부 오류 코드를 `:qs/internal-error`로 명시하고 `/sys/*`·`/q/*`·`/cmd/*` 엔드포인트·파라미터·상태 코드 계약을 `docs/contracts.md`에 동기화했습니다.

## [0.0.3] - 2026-12-20

### Added

- JVM 전용 `components/store` 컴포넌트: 단일 Datalevin DB에 불변 `:log/*` 사건 원장과 가변 `:day/*` 실체를 공존 저장합니다. `get-day-view`, `query-logs`(이중 시간축·태그·전문 검색·속성 필터·제한), `inspect-props`를 제공합니다.
- 같은 `:log/id`의 재적재와 배치 내부 중복을 트랜잭션 안에서 감지하는 진짜 멱등 스킵, `set-day-focus!` 제자리 갱신·철회, `:day/focus` 포함 일일 마크다운과 손실 없는 `.edn` 백업·복원을 구현했습니다.
- `components/store`의 JVM 단위·통합 테스트와 [ADR-0003](docs/adr/ADR-0003-store-brick-and-datalevin-schema.md)을 추가했습니다.

### Changed

- 루트 `deps.edn`에 Datalevin 1.2.13을 고정하고, JDK 21+의 LMDB mmap을 위해 `:dev`·`:test`·`:poly` alias에 `java.nio`·`sun.nio.ch` module open 옵션을 추가했습니다.
- M1을 진행중으로 갱신하고 `TX-011`을 완료 처리했습니다.

## [0.0.2] - 2026-12-20

### Added

- 개발 REPL을 `C.UTF-8` 로케일에서 실행하는 `just repl` 진입점을 추가했습니다.
- `just fmt`와 `bb fmt-check`로 자동 포맷과 검증을 분리하고, `splint` 관용구 검사와 `clj-depend` 계층 검사를 추가했습니다.
- 로그 공개 API의 Malli 함수 계약을 JVM 테스트에서만 계측합니다. `matcher-combinators`로 IR과 응답 봉투의 구조를 비교하고, `test.check`로 타임라인 정렬·EDN 왕복·이관 ID 및 날짜 형식 불변식을 검증합니다.
- 도구 선정과 테스트 전용 계측 경계를 [ADR-0002](docs/adr/ADR-0002-code-quality-guardrails.md)에 기록했습니다.

### Changed

- `bb check`와 이에 위임하는 `just check`를 Fail-fast 품질 게이트로 통합하고, 클린 환경의 `clj-kondo` 의존성 설정을 자동 동기화합니다.
- Malli 입력 검증·설명은 사전 컴파일된 validator·explainer를 사용하며, `clj-kondo`는 인라인 `def`와 직접 `malli.core/validate` 호출을 검사합니다. 공개 스키마 Var 이름은 `log-kind`, `log-entry-input`, `log-entry`로 정리했으며 데이터 형식은 그대로입니다.
- M0 끝에 품질 가드레일 작업(`TX-010`)을 추가하고, M1–M3의 예정 트랜잭션 번호를 `TX-011`~`TX-020`으로 조정했습니다.

## [0.0.1] - 2026-12-19

### Added

- 순수 `.cljc` 로그 컴포넌트: Malli 입력 검증, 동기 UUIDv7·UUIDv5, 이중 시간축 정규화와 시간순 정렬, 확장 속성 키·타입 집계, 순수 EDN 중간 표현과 마크다운 렌더러.
- 로그 컴포넌트의 JVM 단위 테스트를 `bb check`와 `just check`에 통합했습니다. CLJS 분기는 `clj-kondo` 정적 검증 범위에 포함합니다.
- 불변 사건 원장과 가변 실체를 구분하는 [ADR-0001](docs/adr/ADR-0001-epistemology-and-mutability.md)을 기록했습니다.

### Changed

- [로그 계약](docs/contracts.md)에 기록자의 IANA 시간대 `:log/tz`를 도입했습니다. 로그 종류를 `:entry`와 `:checkpoint`로 제한하고, 일일 가변 상태는 M1의 별도 실체로 분리합니다.
- `0.0.1`부터 SemVer `0.0.x`와 변경 이력·ADR 유지 규약을 적용합니다.

### Removed

- Polylith와 정적 린트 확인에 사용하던 임시 `smoke-kondo` 컴포넌트 및 베이스를 제거했습니다.
