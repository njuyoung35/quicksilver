# 아키텍처

- 승인된 TX에 근거한 경계와 의존성 방향만 기록합니다.
- Polylith의 `components/`는 기능 경계, `bases/`는 진입점과 조립, `projects/`는 배포 단위로 구분합니다.
- 컴포넌트의 공개 계약은 `quicksilver.<component>.api`이며, 다른 컴포넌트는 내부 구현을 직접 참조하지 않습니다.
- 경계를 바꾸는 결정은 해당 TX와 ADR을 연결해 기록합니다.
- 웹 타깃은 `projects/web`에서 런타임 진입점과 필요한 컴포넌트를 번들로 조립하고, `bases/web`이 브라우저 생명주기와 HTTP 경계를 담당합니다.
- GitHub Actions는 JVM/Babashka 품질 게이트와 별도로 CLJS Node 테스트와 Playwright 브라우저 테스트를 실행합니다. 정적 호스팅·TLS 배포는 번호 없는 보류 항목이다.

## 문서 레이어

| 문서 | 책임 | 범위 |
|---|---|---|
| [핵심 계약](contracts.md) | 경계 계약 기판 | 구현된 M0–M4 범위의 데이터·저장소와 현행 HTTP·CLI 경계만 정본으로 기록 |
| 이 문서와 [ADR 디렉터리](adr/) | 설계 정책·결정 근거 | 채택·보류 기준, 브릭·호스트 경계와 선택의 이유 |
| [운영 런북](operations.md) | 기동·운영 세칙 | 인증 설정, 파일 권한, 배포·검증·장애 대응 |

<a name="product-responsibility"></a>

## 제품 논리 책임 (Core / Knowledge / Life / Clients)

이 구분은 Polylith 브릭·의존성·호스트 경계와 별개의 **제품 책임 관점**이다. 같은 저장 구조를 여러 접근 관점에서 보더라도 별도 저장소나 별도 서버 계약을 만들지 않는다.

| 책임 | 내용 | M5 구현·계약 |
|---|---|---|
| **Core** | 시간·식별·기록·정체성·전이·저장 경계와 원장. | 기존 M4 8개 브릭(`id`·`proto`·`log`·`entity`·`ttt`·`horizon`·`evt`·`store`)과 37개 HTTP 라우트를 그대로 유지한다. M5는 새 저장 스키마나 라우트를 추가하지 않는다. |
| **Knowledge** | 개념·메타관계·판단 기준·정책·절차·질문/결정의 버전 관리 지식. | [`docs/knowledge/planning.edn`](knowledge/planning.edn)과 순수 `components/planning`이 [ADR-0010](adr/ADR-0010-versioned-planning-knowledge-and-pure-evaluation.md)에 따라 기준(reason)과 사실(fact)을 분리해 평가한다. 계획 소속, 시작 가능성, 완료, 실제 활동, 가용 시간, 추정과 실적을 구분하며 미확인은 `unknown`, 명시적 부정은 `blocked`다. 범용 온톨로지·규칙 엔진·성공 확률 생성은 하지 않는다. |
| **Life** | 개인의 사실·기록·계획·경험·아티팩트. | `components/workbench`·`bases/web`·Go TUI가 Capture, Today/Timeline, Resume, Calendar/Effort/Horizon을 제공한다. Calendar/Effort/Atlas는 서로 다른 저장소가 아니라 같은 Life 사실을 보는 접근 관점이고 Atlas는 M5에서 숨김·보류다. |
| **Clients** | 같은 HTTP/EDN 계약을 소비하는 클라이언트. | CLI(`bases/cli`), Web(`bases/web`), Go TUI(`native/tui`)가 같은 공개 API를 쓴다. 클라이언트는 store/server 내부나 Datalevin에 접근하지 않는다. |

이 구분은 이전 설계의 `Space`·전역 런타임·플러그인 레지스트리를 복구하지 않는다. 작업 후보·계획은 명시적으로 선택·기록할 때만 기존 `POST /cmd/log`의 `:log/props`로 남고, 저장되지 않은 판단은 세션 상태다.

## 4계층 구조와 호스트 경계

| 계층 | 구조 대상 | 호스트와 책임 | 상태 |
|---|---|---|---|
| 0. 기반 | `components/id` | JVM·JS에서 공유하는 외부 의존성 0의 순수 `.cljc` UUIDv7/v5 식별자. `log`와 `cli`가 공유한다. | M3 완료 (`TX-022`) |
| 0. 기반 | `components/proto` | Malli만 의존하는 순수 `.cljc` 시간·시간대, 공통 스키마, 결과 봉투, `props` 규약. `log`·`entity`·`ttt`·`horizon`·`evt`가 공유하며 포매터는 포함하지 않는다. | M4 (`TX-025`) |
| 1. 도메인 | `components/log` | JVM·JS에서 공유하는 순수 `.cljc` 로그 계약, 정규화, EDN 중간 표현과 렌더링. DB·HTTP·CLI 어댑터를 포함하지 않는다. | M0 완료 (`TX-008`), 공통 규약 추출 (`TX-025`), JS 분기는 정적 린트 범위 |
| 1. 도메인 | `components/entity` | 위치나 이름과 독립된 `:anchor/*` 정체성, `:desig/*` 기호의 정규화와 순수 해석·병합 추적. DB나 로그 도메인에 의존하지 않는다. | M4 (`TX-025`), HTTP·CLI 노출은 `TX-026` |
| 1. 도메인 | `components/ttt` | 호출자가 준 시각·규칙으로 `:ttt/*` 마감과 단일 홉 전이 계획을 계산하는 순수 `.cljc` 브릭. `proto`만 참조한다. | M4 (`TX-027`) |
| 1. 도메인 | `components/evt` | `id`·`proto`만 의존하는 비인간 Aux `:evt/*` 원장의 순수 `.cljc` 정규화·보존 정책·GC 계획. I/O와 전역 시각 호출이 없다. | M4 (`TX-029`) |
| 2. 저장소 | `components/store` | Datalevin에 `:log/*`, `:day/*`, `:anchor/*`, `:desig/*`, `:ttt/*` 사실과 Aux `:evt/*`를 저장한다. Derived 유일 키·언급 인덱스·AVET 전이 큐를 Primary 스냅샷과 분리하고, `zstd-jni`로 EVT를 별도 `.edn.zst`·`.sha256` 아카이브에 게시한다. Janitor는 TTT 계획을 적용하고 Primary 참조를 스캔해 EVT GC를 보호한다. | M1 (`TX-011`), M4 지칭·역추적 (`TX-025`·`TX-026`), TTT 영속·Janitor (`TX-027`), Aux EVT·GC·아카이브 (`TX-029`) |
| 상위 읽기 투영 | `components/horizon` | `proto`·`ttt`의 값 계약을 소비하는 순수 `.cljc` 시야 렌즈. `format.cljc`와 같은 위상이며 Datalevin에 접근하거나 투영을 저장하지 않는다. | M4 (`TX-027`·`TX-028`) |
| 3. 서버 | `bases/server`, `projects/server` | JVM의 Integrant 조립·수명 주기와 Reitit/Muuntaja HTTP 경계. Bearer 토큰 인증·권한 등급 관문과 SHA-256 전용 토큰 엔트리 생성, 지칭·역추적, TTT·시야 HTTP 관문, Aux EVT HTTP 6경로, `SIGTERM` 안전 종료를 포함하며 요청을 공개 브릭 API에 위임한다. `routes_ttt.clj`는 TTT·시야 8경로, `routes_evt.clj`는 Aux EVT 6경로만 담당하고, `store/collect-entity-facts`와 `horizon/project-horizon` 조립은 이 베이스에서만 한다. `evt_ops.clj`는 `backup.clj`·`token.clj`와 같은 오프라인 JVM 운영 진입점이다. 상주 배포 단위는 `projects/server`다. | M1 완료 (`TX-013`·`TX-014`), 인증·권한 완료 (`TX-018`), 상주 운영 완료 (`TX-023`), 지칭 API 완료 (`TX-026`), 시야·전이 API 완료 (`TX-028`), Aux EVT API 완료 (`TX-030`) |
| 4. 클라이언트 | `bases/cli`, `projects/cli` 및 후속 클라이언트 | Babashka CLI `qs`가 HTTP/EDN 계약만 사용한다. Bearer 토큰·`whoami`·마스킹된 설정 표시, `qs anchor`·`qs ref` 지칭/역추적, `qs evt` Aux 조회·적재·pin·GC를 지원하고, 모바일·웹 등 후속 호스트도 서버 내부나 Datalevin에 직접 접근하지 않는다. `qs evt`는 스풀을 사용하지 않는다. | M2 완료 (`TX-016`·`TX-017`), 토큰 연동 (`TX-018`), 구조 이관 (`TX-019`), 지칭 CLI 완료 (`TX-026`), Aux EVT CLI 완료 (`TX-030`) |
| M5 UI 계층 | `components/ui` | Malli·표준 라이브러리만 의존하는 순수 UI 기본 요소, 테마 역할, `vloc` 위치·치수·가시성·breakpoint, container/view·drawer 명세와 Hiccup primitive. DOM·store·HTTP·Nexus·서버에 의존하지 않는다. | M5 (`TX-031`) |
| M5 UI 상태 | `components/workbench` | Capture/Today/Resume/Calendar/Effort/Horizon의 순수 제품 상태·의도·액션 expansion. 시각·UUID·HTTP·저장은 하지 않으며 환경 효과는 `bases/web`에 요청한다. `ui`·`log`·`proto`·`planning`·`entity`·`horizon`·`ttt`를 소비한다. 후보의 가용 시간·장비·선행 준비는 세션 typed data로만 유지하고, 후보 판단은 `planning` 공개 API에 위임한다. TX-036부터 기기 대기열의 표시 상태와 재시도·재인증·삭제 의도를 `:outbox`로 유지한다. | M5 (`TX-031`·`TX-032`·`TX-034`·`TX-036`) |
| M5 Knowledge·Planning | `components/planning` | `proto`·Malli만 의존하는 순수 `.cljc`. Version 1 조건 판정, 절대 시점 가용 구간, 완료·근거가 확인된 관측의 추정 요약. 저장·HTTP·UI·LLM·자동 추론 엔진이 없다. | M5 (`TX-033`·`TX-034`) |
| 4. 클라이언트 (Web) | `bases/web`, `projects/web` | Replicant 렌더와 Nexus effect 조립, 같은 출처 EDN HTTP, 메모리 자격 증명, 타이머·UUID·포커스·IME 처리, IndexedDB 대기열·서비스 워커 등록. `projects/web`는 shadow-cljs·manifest·아이콘·버전별 정적 자산·서비스 워커·Playwright/Node 테스트를 담당하고 서버·DB 내부를 포함하지 않는다. | M5 (`TX-031`·`TX-036`·`TX-037`), 전체 경험 검증은 `TX-038` |

**활성 토폴로지**는 위 표의 `id`·`proto`·`log`·`entity`·`ttt`·`horizon`·`evt`·`store`·`planning`·`ui`·`workbench` 11개 컴포넌트와 `server`·`cli`·`web` 3개 베이스다. `projects/web`은 `web`·`workbench`·`planning`·`ui`·`log`·`entity`·`horizon`·`ttt`·`proto`·`id`를 조립한다. [M4–M5 브릭 토폴로지](#m4m5-예정-브릭-토폴로지)는 [ADR-0008](adr/ADR-0008-five-element-kernel-and-shared-bricks.md), [ADR-0009](adr/ADR-0009-m5-web-workbench-and-independent-tui.md), [마일스톤](milestones.md)에 따른다. 예정 브릭은 현재 배치나 핵심 계약에 포함하지 않는다.

`id`와 `proto`는 브릭 간 의존성이 없고, 동위의 `log`·`entity`·`ttt`·`evt`는 서로 참조하지 않는다. `store`는 `id`·`proto`·`log`·`entity`·`ttt`·`evt`를 참조할 수 있으나 `horizon`을 참조할 수 없다. `server`는 이 브릭들과 `store`·`horizon`을 참조할 수 있다. `cli`의 유일한 브릭 의존성은 `id`이며 HTTP 호출은 네임스페이스 의존성이 아니다.

`projects/server`는 컴포넌트 8개와 `bases/server`를 조립하는 프로덕션 배포 단위다. nREPL·`integrant.repl`·Portal·`test.check`·`matcher-combinators`는 이 프로젝트에 포함하지 않는다. 서버 측 개발 도구와 JVM 테스트는 `development` 프로젝트 문맥에서만 실행한다.

개발 진입점은 `just dev`다. 앱 HTTP 관문은 기본 `18081`이며, 개발 전용 nREPL `8001`·헤드리스 Portal `8002`와 분리한다. 두 개발 포트는 SSH 터널 전용이고 Tailscale 등 외부 노출 경로에 포함하지 않는다.

`bases/server`의 `quicksilver.server.token`은 `just token-new`·`just dev-auth-init`의 JVM 진입점이며, `auth`는 `SecureRandom` 기반 토큰과 SHA-256 해시 엔트리를 제공한다. `scripts/qs-server.sh`는 마지막 JVM 호출을 `exec`하고, `main`의 일회성 shutdown hook은 HTTP 리스너 → 핸들러 → Datalevin store 순으로 `ig/halt!`를 수행한다. [`docs/operations.md`](operations.md#8-sigterm-안전-종료와-systemd-상주-서비스)의 systemd 템플릿은 시크릿 파일 경로를 별도로 둔다.

`bases/cli`는 `quicksilver.cli.spool`·`http`·`config`·`pipe`·`format`·`opts`·`main` 소스와 `cmd/{log,sys,anchor,ttt,evt}.clj` 서브커맨드 모듈을 담는다. `main.clj`는 최상위 디스패처와 기존 공개 `run`·`-main`만 유지하고, `cmd/*`는 서로 참조하지 않으며 `opts`·`format`·`spool`·`backup`을 공유한다. `projects/cli`는 이 베이스와 `components/id`를 조립한다. `scripts/qs`와 `just qs`는 `projects/cli/bb.edn`을 사용하는 Babashka 진입점이며 외부 의존성은 추가하지 않는다(`:deps {}`). `development`는 Polylith 분석에 CLI 소스를 포함하지만 CLI 테스트는 JVM이 아닌 Babashka에서 실행한다. 설정 우선순위·파이프·심볼릭 링크 설치 계약은 [ADR-0006](adr/ADR-0006-babashka-cli-client-layer.md), 토큰·권한 계약은 [ADR-0007](adr/ADR-0007-bearer-token-auth-and-capabilities.md)을 따른다.

<a name="m4m5-예정-브릭-토폴로지"></a>

## M4–M5 브릭 토폴로지

화살표는 **소비자 → 공급자** 방향의 의존성을 뜻한다. 현재 활성 화살표는 Polylith 설정과 `clj-depend` 규칙에 반영되어 있다.

```text
활성 (M0–M4, TX-030)
  server      → store, horizon, log, entity, proto (기존 관문과 시야 조립)
  store       → log, entity, proto, ttt, evt
  log, entity → id, proto
  ttt         → proto
  evt         → id, proto
  cli         → id

  상위 투영 렌즈 (같은 위상)
    horizon     → proto, ttt (공개 사실 계약)
    format.cljc → log 도메인 지식 (log 내부)
  store ─╳→ horizon             (저장소의 렌즈 의존 금지)

M5 활성 (TX-031~TX-037)
  web          → workbench, ui, log, proto, id   (브라우저 생명주기·HTTP·effect)
  workbench    → ui, log, proto, planning, entity, horizon, ttt
                 (명시적 선택·평가·Resume 근거·읽기 탐색)
  planning     → proto (순수 지식·적합성·가용 시간·추정)
  ui           → (Malli·표준 라이브러리만)
  projects/web → base web + id/proto/log/entity/horizon/ttt/planning/ui/workbench
                 (정적 번들·CLJS/브라우저 테스트)
```

- `components/id`는 `TX-022`, `components/proto`는 두 번째 도메인 `components/entity`가 착수한 `TX-025`에 추출했다. `proto`는 Malli만 의존하며 ID나 도메인 브릭에는 의존하지 않는다.
- 도메인 1계층의 `components/ttt`는 확정 상태와 전이 규칙을 다룬다. `components/store`는 확정 사실을 저장하고 계산 마감 `:ttt/due-at`을 AVET 글로벌 큐로 조회한다. Janitor는 기본 미리보기이며 명시 적용에서만 확정 전이·최근 언급 보호 연장을 커밋한다. 불변 로그 쓰기에는 TTT 갱신을 넣지 않는다. 실제 전이·연장이 발생한 적용에서만 같은 트랜잭션에 `:ops/ttt-tick` Aux 이벤트를 기록한다.
- `components/horizon`은 [`format.cljc`](../components/log/src/quicksilver/log/format.cljc)와 같은 위상의 **상위 읽기 투영 렌즈**다. 상위 호출자가 `store`에서 읽은 사실을 값으로 넘겨주면 순수 `.cljc` 함수가 시야와 플래그를 계산한다. `components/store`는 `horizon`에 의존하지 않으며, 렌즈도 저장소에 직접 접근하거나 결과를 DB에 쓰지 않는다. 두 렌즈는 공통 바닥 추출 대상이 아니다.
- `components/evt`는 I/O 없는 Aux 원장 정규화·보존 정책·GC 계획 브릭이다. Store만 `:evt/*`를 영속하고 `zstd-jni`로 Primary와 분리된 `.edn.zst` 아카이브를 게시한다. GC는 만료 후보가 있을 때만 Primary 참조를 배치 스캔하며, `:evt/pinned?`와 참조를 보호한다.
- Aux HTTP·CLI 경계는 `routes_evt.clj`의 6경로, `evt_ops.clj`의 오프라인 아카이브·검증·복원·GC JVM 진입점, `cmd/evt.clj`의 `qs evt`가 담당한다. `qs evt`는 `:append` 전용 토큰의 UUID `--ref`를 `GET /q/resolve` 없이 직통 전송하고 오프라인 스풀에 적재하지 않는다.

## M5 웹·TUI·Knowledge 경계 (TX-031~TX-037)

Replicant는 순수 Hiccup을 DOM에 반영하고, Nexus는 명시적 `:nexus/system->state`·`:nexus/expansions`·`:nexus/effects` 지도로 액션과 효과를 분리한다. 브라우저 생명주기·fetch·메모리 자격 증명·시계·UUID·포커스·IME는 `bases/web`에만 둔다. `components/workbench`의 `initial-state`는 비밀 아닌 모드·날짜·표시 시간대·뷰포트를 받고, `render`는 순수 Hiccup을 반환하며, `expand`는 `[:state/apply ...]`·`[:capture/prepare ...]`·`[:outbox/enqueue ...]` 같은 효과 요청만 만든다. 시각과 UUID는 전송 준비 효과에서 한 번 발급되어 준비 액션으로 돌아오고, IndexedDB 완료 뒤에만 서버 전송을 요청한다.

- **레이아웃·디자인 단일 출처:** `components/ui`가 `layout-spec`(명명된 `vloc` 위치, 치수, 가시성, 360/412/768/1024/1440 기준 breakpoint, mobile drawer 92vw·최대 360px, container/view와 예약 view)와 `theme-vars`(라이트/다크 역할, 대비 측정된 포커스·컨트롤 경계)를 제공한다. CSS는 이 데이터가 만든 커스텀 속성과 native Grid/Flex만 사용한다.
- **관찰 상태와 의도 상태:** `:ui/viewport`는 브라우저가 관찰한 현재 폭의 파생값이고 `:ui/sidebar-open?`는 사용자 의도다. 컨테이너/뷰 소속은 layout-spec에, 표시 상태는 workbench state에 둔다. 미구현 view는 `reserved`로 표기하고 클릭 가능한 메뉴로 그리지 않는다.
- **자격 증명:** read/append 토큰은 탭 메모리에만 있고 state·DOM 값·URL·저장소·로그에 남기지 않는다. admin 토큰은 웹에 넣지 않는다. 401/403·타임아웃·네트워크 실패에도 초안과 불변 UUID payload를 유지하고 같은 UUID·시각으로 재전송한다. 성공/중복 응답은 HTTP 상태와 QS 봉투를 모두 확인한다.
- **동일 출처:** 미리보기 서버는 `dist/` 정적 자산을 제공하고 `/sys`·`/q`·`/cmd`를 로컬 API로 리버스 프록시한다. 프로덕션도 TLS same-origin 뒤에서 같은 경로로 제공하며 브라우저에 API 주소·토큰을 번들하지 않는다.
- **Pocket Capture (`TX-036`):** manifest·Capture 바로가기·192/512/마스크 가능 아이콘을 추가하고 `display: standalone`으로 설치한다. 빌드는 빌드 해시로 서비스 워커 캐시 이름을 만들고 CSS/JS에 자산 버전 쿼리를 붙인다. 서비스 워커는 정적 셸(index·버전별 CSS/JS·manifest·아이콘·favicon·정적 지식)만 precache하고 탐색을 셸로 폴백한다. `/sys`·`/q`·`/cmd`·`Authorization` 요청·POST는 캐시하지 않는다. 제출 payload는 UUIDv7·`at`·`tz`·본문·선택 props로 고정해 `quicksilver-outbox` IndexedDB에 origin별로 저장하고, 트랜잭션 완료 뒤에만 기기 저장을 표시한다. 201 inserted 또는 200 skipped 확인 뒤 제거하고, 네트워크·5xx는 자동 3회+수동, 401/403은 재인증 뒤, 다른 4xx는 원문·오류 보존이다. Web Locks·BroadcastChannel로 멀티탭 ACK를 조정하고 서비스 워커 갱신·앱 재시작에도 큐를 유지한다. 오프라인 Today/Resume 조회는 제공하지 않으며 TUI도 자체 오프라인 스풀을 두지 않는다. 결정은 [ADR-0012](adr/ADR-0012-offline-pocket-capture-and-static-shell.md)다.
- **Go TUI (`TX-035`):** `native/tui`는 별도 Go 모듈·Go 1.27.5·Bubble Tea v1.3.10/Lip Gloss v1.1.0/Bubbles v1.0.1·`net/http` HTTP/EDN 클라이언트다. 계획 판단이나 도메인 규칙을 Go에 복제하지 않고 서버 응답을 표시한다. `qs-tui`는 Today/Timeline·Horizon·`/q/refs`·명시적 `:planning/resume` Resume·Capture를 제공하며, 역할별 토큰·고정 UUID/instant payload·terminal-width/layout·안전한 표시를 자체 테스트한다. Bubbles v1.0.1의 요구로 Bubble Tea v1.3.10을 사용하고, 소스 목록은 Hangul 폭·선택/입력 경계의 결정성을 위해 작은 width-aware renderer로 둔다. 오프라인 스풀은 없다.
- **Today/Timeline (`TX-032`):** `components/workbench`가 날짜·표시 시간대·`include-retroactive`·요청 ID를 요청 키로 유지하고 `GET /q/day/:day`와 `GET /q/today`를 구분해 소비한다. `quicksilver.log.api/day->view-model`로 entry·checkpoint를 투영하고, 서버가 분리한 `:retroactive-recorded`는 발생일·원본 `:log/tz`·적재일을 함께 표시한다. 응답은 요청 ID가 현재 요청과 같을 때만 적용하며 날짜 변경 중 이전 응답을 버린다. Capture ACK 뒤 읽기 자격이 있으면 캡처의 기록일을 다시 불러온다. 모바일 하단은 Today/Capture/Resume 3동작, 데스크톱 보조 사이드는 주간 날짜 선택을 제공한다. layout-spec의 `:view/today`와 `:view/resume`를 active로 전환했다.
- **Knowledge·Planning (`TX-033`):** [`docs/knowledge/planning.edn`](knowledge/planning.edn)의 Version 1 초안을 단일 정본으로 두고, `components/planning`은 `evaluate`·`available-windows`·`summarize-windows`·`fit-window`·`estimate-summary`의 순수 `.cljc` 계약을 제공한다. 조건 결여와 명시적 `:unknown`은 `unknown`, 명시적 부정은 `blocked`이며, 확정 차단과 미확인 근거를 함께 보존한다. 가용 물리 구간은 절대 시점 반개구간으로 계산하고 겹침·인접·클리핑을 명시한다. 완료·근거가 확인된 동질 관측만 추정 표본이며 표본이 없으면 `unknown`이다. 웹 빌드·개발 서버는 이 정본을 `/knowledge/planning.edn`으로 노출하고 앱은 시작 시 그 파생 정적 자산을 로딩한다. 손으로 유지하는 두 번째 규칙은 없다.
- **Candidate/Resume (`TX-034`):** Today의 후보 카드는 사용자가 입력한 작업명·예상 소요·연속 필요와 로컬 가용 구간(준비·약속·마무리) 및 장비·선행 준비를 세션 typed data로 유지한다. `bases/web`이 로컬 시각을 절대 시점으로 해석하면 `components/workbench`이 `planning` 공개 API로 합집합·겹침·최장 연속을 계산한다. 후보는 사용자가 명시적으로 남긴 `가상 예시`에서만 55분/최장 30분, 통화 취소 65분/최장 40분 fixture를 제공하고 데모의 선택·기록을 막는다. 실제 수행은 기존 Capture의 한 줄과 선택적인 `:planning/spent-min`·`:planning/outcome`·`:planning/resume`·`:planning/action-kind`·`:planning/action` props로 남긴다. 완료·소요·결과가 미상이면 키를 만들지 않고 Task를 자동 완료하지 않는다. Resume은 `:planning/*` 기록에서 재개 지점을 파생하며 기록 부재를 미수행으로 바꾸지 않는다. 추정은 사용자가 고른 관측만 사용하며 표본이 없으면 성공 확률을 만들지 않는다. 관련 결정은 [ADR-0011](adr/ADR-0011-session-candidates-and-resume-log-evidence.md)이다.
- **Calendar·Effort·Horizon (`TX-037`):** Calendar는 기존 `/q/day` day view를 선택 날짜와 현지 월요일–일요일 일곱 날짜로 조회하고, 요청 ID로 늦은 응답을 버리며 일부 날짜 실패를 보존한다. Effort는 `/q/anchors`·`/q/anchors/:id`·`/q/resolve`·`/q/refs`로 앵커 목록·상세·관련 기록을 읽고, 모호한 지칭 후보를 자동 선택하지 않으며 병합·퇴역 출처를 표시한다. Horizon은 `/q/horizon?lens=`과 `/q/ttt/queue`의 읽기 전용 투영이며 상태·TTT·admin 명령을 노출하지 않는다. 기록 선택에서 Effort로 갔다가 원래 날짜·선택·스크롤·포커스로 돌아오는 세션 복귀를 지원한다. Atlas와 외부 캘린더는 포함하지 않는다. 결정은 [ADR-0013](adr/ADR-0013-calendar-effort-horizon-read-views.md)다.
- **검증 경계:** CLJS Node 테스트가 `id`·`log`·`planning`의 JS/CLJS 분기를 같은 fixture로 확인하고, Playwright가 실제 HTTP 백엔드·인증·재시도·화면 크기·IME·포커스를 확인한다. TX-032는 entries/checkpoints/retroactive/empty, 23:59·00:00 경계, UTC/DST, 다른 조회 시간대, 401/403/network, 늦은 응답, 긴 한글, 모바일 360px를 검증한다. TX-034는 55/30 vs 35 차단, 통화 취소 65/40 가능, 장비 미확인, 사전 점검 완료와 본 검사 open, Capture props, Resume 파생, 5 viewport, CLI·다른 날 Today 조회를 검증한다. TX-036은 manifest·아이콘·서비스 워커 정적 캐시, 오프라인 재열기, 자정 전 기록→앱 닫기→다음 날 인증→원래 날짜, 로컬 IndexedDB 실패, 5xx 재시도, 멀티탭 ACK, 서비스 워커 갱신 후 큐 보존을 검증한다. TX-037은 Calendar Day/Week·소급·체크포인트·빈 날짜·부분 실패·늦은 응답, Effort의 앵커 상세·모호 후보·병합/퇴역, Horizon 렌즈·읽기 전용 TTT 큐, 기록→앵커→관련→날짜 복귀와 포커스, 5 viewport, 읽기 토큰 없음 상태를 검증한다.

### 구 Workbench 자산 계승 판정

| 판정 | 구 자산 | M5 처리 |
|---|---|---|
| **Reuse** | `apps/qs/lab/resources/qs/ui/seed/v0.1/workbench.edn`의 `vloc/lhs`·`ilhs`·`main`·`rhs`·`bhs`·`sbar`와 48/260/300/220 초기 치수 | `components/ui/src/quicksilver/ui/layout.cljc`의 `layout-spec`으로 명명·치수·container/view·breakpoint를 다시 정의했다. seed는 잠정값이므로 실사용 후 조정한다. |
| **Adapt** | `apps/qs/src/qs/ui/workbench/{model,view}.cljc`의 768 breakpoint, mobile drawer, 순수 Hiccup | 요구한 부분만 `components/ui`와 `components/workbench`·`bases/web`으로 재구성했다. Space/tree/managed-record·전역 런타임 의존은 제거했다. |
| **Adapt** | `docs/architecture/commands.md`·`commands.edn`의 command ID + args + when 원칙 | UI 의도(`:ui/*`·`:capture/*`)와 서버 command(`POST /cmd/*`)를 분리하고 Nexus expansion/effect 지도에만 연결했다. 전역 command registry는 만들지 않았다. |
| **Recover** | 구 PWA manifest·192/512·maskable 아이콘·셸 빌드 검증 | TX-036에서 PWA 자산과 정적 셸 캐시를 회수했다. 구 서비스 워커 코드는 직접 복사하지 않고 정적 셸 전용으로 새로 작성했다. |
| **Adapt** | 구 `workbench.yml`·`workbench.spec.mjs`의 빌드·브라우저 검증 구조 | `projects/web/tool/{build,serve,prepare-e2e}.mjs`와 Playwright disposable-backend 하네스로 대체했다. old nbb/npm smoke는 쓰지 않는다. |
| **Adapt** | `docs/features/timebox.md`, `task_model.cljc`의 계획/실행·receipt 사고 | `TX-033`·`TX-034`에서 공개 planning API와 세션 후보/로그 근거 Resume로 구현했다. 구 task inspector·Space-local 레코드 계약은 쓰지 않는다. Task/Plan 영속화·자동 배정은 별도 TX로 남긴다. |
| **Retired** | Space 문서 모델, 전역 plugin/space/UI registry, 외부 design source extraction, 전체 recipe interpreter, Zag geometry 소유권, old task inspector·CodeMirror 연동 | M5에서 복구하지 않는다. |

### 복구 가능성 기준의 저장 경계

| 계층 | 저장·백업·GC 원칙 |
|---|---|
| **Primary** | `:log/*`·`:day/*`·`:anchor/*`·`:desig/*`·`:ttt/*` 사실부(`:ttts` 벡터)를 단일 평문 `.edn` 스냅샷에 담는다. `:term/*`·`:doc/*` 핸들은 후속 범위다. 정본은 무손실 복원 드릴이 필수이며 자동 삭제하지 않는다. 정책 EDN은 Git으로 관리하고 물리 `.md` 본문은 External Primary(Git/FS), 동기화 확정 전 `spool.ednl`은 In-flight Primary로 보존한다. |
| **Aux** | `:evt/*`는 Primary 백업과 분리된 `.edn.zst` 아카이브와 종류별 보존 정책으로 관리한다. Primary의 참조가 있거나 `:evt/pinned? true`인 이벤트는 만료 GC에서 제외한다. 초고빈도 원본은 External Aux로 남기고 요약 이벤트에 URI만 둔다. |
| **Derived** | `:desig/unique-key`·`:log/mention-keys`·`:ttt/due-at`(AVET)을 스냅샷에서 제외하고 복원 시 재계산한다. `horizon`은 읽기 시점에만 계산한다. 후속 검색 캐시도 정본과 분리해 `gen`(GC 세대) 또는 `run`(생성 실행 UUIDv7 포인터) 단위로 폐기·재구축할 수 있다. `:cue/*` 또는 `:hint/*` 스키마는 M5 실제 소비자가 생길 때까지 보류한다. |

## 공간·데이터 경계

세부 데이터 및 HTTP 규약은 [핵심 계약](contracts.md)을 따른다.

- 시스템 공간은 `/q/*`(순수 조회, `GET`), `/cmd/*`(상태 전이, `POST`), `/sys/*`(관측·진단, `GET`)로 나눈다. 진화하는 노트·프로젝트·작업대·아카이브를 `/notes/` 같은 고정 도메인 경로에 묶지 않고 `/home/user/*`로 격리한다. M0–M3은 `DEFAULT_USER = "user"` 단일 사용자만 전제하며 다중 사용자 테이블·소유자 ACL·테넌트 분기를 도입하지 않는다. 사용자 공간의 활성화 시점은 [마일스톤](milestones.md)을 따른다.
- `:log/id`는 `:db.type/uuid` 단일 타입이다. 실시간·오프라인 기록은 UUIDv7, 과거 마이그레이션은 결정론적 UUIDv5를 사용하고 `:log/props`에 `:import/key`를 보존한다.

### 길 2와 몸체 기준 3층 시간 모델

[ADR-0001](adr/ADR-0001-epistemology-and-mutability.md)의 길 2를 따른다. 일어난 일은 추가 전용인 불변 사건 원장 `:log/*`에 `:entry` 또는 `:checkpoint`로 남긴다. `:day/focus`처럼 계속 편집하는 상태는 M1의 가변 실체로 분리하며, 독립적인 식별과 관리가 필요한 대상만 실체로 승격한다.

1. **UTC 절대 시점:** `:log/at`은 사건 발생 시각(Valid Time), `:log/sys-at`은 적재 시각(System Time)이다. 둘 다 UTC 절대 시점으로 보존한다. 일반 쓰기의 적재 시각은 서버가 정하고, 기존 적재 시각은 명시적 복원에서만 보존한다.
2. **기록자의 시간대:** 당시 기록자의 몸체가 있던 곳의 IANA 시간대를 정규화된 `:log/tz`에 보존한다. 입력의 `:log/tz` → 옵션의 `:zone-id` → `"Asia/Seoul"` 순으로 결정한다.
3. **현지 날짜와 표시:** 확정된 `:log/tz`로 `:log/at`을 해석해 `:log/day`(`YYYY-MM-DD`)와 현지 시각(`HH:mm`)을 산출한다. 홈서버의 시간대나 적재 시각이 바뀌어도 사건의 현지 날짜와 시각은 바뀌지 않는다.

## 메타 속성 채택과 점진적 형식화

| 속성 | 판정 | 채택·보류 이유 |
|---|---|---|
| `:log/kind`와 연산 종류 | 필수, 용도 한정 | 로그는 `:entry`·`:checkpoint`, 연산은 `:query`·`:command`로만 나눈다. VFS식 `:dir`·`:item` 구분이나 파일식 `read`/`write` 분류를 강제하지 않는다. |
| `:log/at`·`:log/sys-at` | 필수, 1급 시간축 | 소급 입력·오프라인 지연 동기화·과거 이관도 발생 시각과 적재 시각을 함께 보존한다. `:log/day`는 발생 시각에서 산출한다. |
| `:tx-id`·`:etag` | 조건부 권장 | 현재는 응답 메타의 `:tx-id`를 제공한다. `GET /q/*`의 `ETag: "tx-{tx-id}"`는 후보이며 아직 노출하지 않는다. 추가 전용 로그의 ID 멱등 적재에는 초기 쓰기 충돌 검사가 불필요하다. `If-Match` 강제 검증은 가변 자원에 충돌 검사가 필요한 시점까지 보류한다. |
| `:caps` | 보류, M5 | 단일 고정 사용자 단계에서 리소스별 동적 권한 교차 검증은 과잉 설계다. M3는 `:read`·`:append`·`:admin` 토큰 관문으로 제한하고, 세밀한 OCap은 M5 다중 에이전트 시점에 검토한다. |
| `:media-type` | 코어 제외, 관문 위임 | 도메인 코어와 DB는 EDN 값을 다룬다. 콘텐츠 협상은 Reitit·Muuntaja에 위임한다. 활성 포맷은 [HTTP 계약](contracts.md#41-콘텐츠-협상)을 따르며 `text/plain`은 현재 계약이 아니다. `:blob/media-type`은 바이너리(`:blob`) 저장을 도입할 때만 추가한다. |

1. **하이브리드 속성 승격:** 처음에는 모든 확장 필드를 `:log/props`에 둔다. `inspect-props`로 실제 데이터의 키 빈도와 타입 분포를 확인해 반복 조회가 입증된 상위 키만 Datalevin 1급 속성 및 Malli 스키마로 승격하고 한 번 백필한다.
2. **단일 EDN 계약 레지스트리:** 연산이 10개를 초과하거나 M5에서 MCP 서버를 연결할 때, 한 정의에서 CLI·REST·MCP로 자동 투영하는 중앙 레지스트리 도입을 별도 TX에서 다룬다. 그 전까지는 [핵심 계약](contracts.md)과 [`components/log` Malli 스키마](../components/log/src/quicksilver/log/schema.cljc)를 정본으로 유지한다.
3. **인프라 보류:** NixOS 선언적 배포 모듈과 `sops-nix`는 M1–M3 안정화까지 보류한다. 영구 배포·시크릿 자동화가 실제로 필요해지면 별도 TX에서 검토한다.

## 도구 채택 매트릭스

도구의 투입 시점과 완료 조건은 [마일스톤 상태판](milestones.md)을 따른다. 예정 항목은 현재 설치 또는 구현을 뜻하지 않는다.

| 단계 | 도구 | 투입 범위 |
|---|---|---|
| 기판(적용됨) | `mise`, Polylith, Babashka, `clj-kondo`, `actionlint`, `just` | 선언적 도구 환경과 `bb doctor`·`bb check` 검증 게이트. `just`는 사람용 위임 진입점이며 게이트 로직을 복제하지 않는다. |
| M0 | Malli | `components/log`의 순수 도메인 계약과 입력 검증. 저장소나 HTTP 처리는 포함하지 않는다. |
| M0 (`TX-010`) | `cljfmt`, `splint` | 포맷 적용과 읽기 전용 검증을 분리하고, `splint`로 비관용적 Clojure 표현을 검사한다. |
| M0 (`TX-010`) | `clj-depend` | `poly check`에 더해 서버 측 브릭의 단방향 의존성, `id` 격리, `log`/`cli`의 `id` 참조(`TX-022`)를 검증한다. |
| M0 (`TX-010`) | Malli instrument | 공개 `m/=>` 함수 계약의 인자·반환값을 JVM 테스트에서만 계측한다. 프로덕션에는 계측을 활성화하지 않는다. |
| M0 (`TX-010`) | `matcher-combinators`, `test.check` | 중첩 EDN IR·응답 봉투를 구조적으로 비교하고, 정렬·EDN 왕복·이관 ID·현지 날짜 형식의 불변식을 검증한다. |
| M1 (완료, `TX-011`) | Datalevin | 이중 시간 Log의 단일 정본 저장소, 가변 `:day/*` 실체, 멱등 배치 적재와 EDN 무손실 복원. |
| M1 (완료, `TX-013`·`TX-014`) | Integrant, Reitit, Muuntaja | `bases/server`의 3키 조립과 HTTP 라우팅·EDN/JSON/Transit 협상. 상주 실행은 `scripts/qs-server.sh`와 일반 `systemd --user` 유닛(`projects/server`)으로 검증했다. |
| M1 (완료, `TX-014`·`TX-015`) | nREPL, `integrant.repl`, Portal, `clojure.datafy/nav` | 상주 서버와 도메인 데이터를 개발 환경에서 왕복 검증하고 `store/navigable` 탐색 계약으로 드릴다운한다. `just dev`는 단일 JVM에서 HTTP(`18081`)·nREPL(`8001`)·헤드리스 Portal(`8002`)을 함께 띄우며 Portal은 명시 호출 시에만 연다. |
| M2 (완료, `TX-016`) | Babashka, `babashka.cli`, `babashka.http-client` | 무의존 `qs` CLI. HTTP/EDN 계약만 사용하며 `pretty`/`edn`/`tsv` 출력과 종료 코드 0/1/2/3을 제공한다. |
| M2 (완료, `TX-017`) | `rg`, `fzf`, `babashka.process`, `babashka.fs`, XDG 사용자 설정, 심볼릭 링크 | `qs grep`·`qs browse`가 TSV 스트림과 ID 재복원으로 동작하고, `config.edn` 우선순위·`config init` 600 권한, `just install-cli`를 제공한다. |
| M3 인증 (완료, `TX-018`) | Opaque Bearer 토큰, `java.security.MessageDigest`, `QS_AUTH_TOKENS_FILE`·`QS_AUTH_TOKENS_EDN`·`QS_TOKEN` | `bases/server`의 `public`/`authenticated`/`:read`/`:append`/`:admin` 권한 관문과 Fail-Closed 설정 로딩, `qs`의 토큰·`whoami`·마스킹·401/403 안내. |
| M3 백업 (완료, `TX-021`) | Datalevin EDN 스냅샷, JVM/Babashka 내장 SHA-256, `just` | 서버의 관리자용 라이브 추출, CLI의 600 권한 백업 파일·사이드카, 빈 DB에만 복원하는 로컬 도구와 무손실 왕복 드릴. 절차는 [운영 런북](operations.md#6-라이브-백업과-복원)을 따른다. |
| M3 오프라인 (완료, `TX-022`) | `components/id`, EDN Lines 스풀, `qs sync` | `log`·`cli`가 공유하는 UUIDv7/v5 바닥 브릭, `qs add`의 사전 ID·시각 발급과 600 권한 `spool.ednl`, 멱등 배치 동기화. |
| M3 운영 (완료, `TX-023`) | `java.security.SecureRandom`, SHA-256, `systemd --user`, systemd timer | 파일을 쓰지 않는 `just token-new`, `:token/sha256` 전용 엔트리, `.local/auth` 개발 루틴, `SIGTERM` 안전 종료, 상주 서비스·백업 타이머 템플릿. 절차는 [운영 런북](operations.md#8-sigterm-안전-종료와-systemd-상주-서비스)을 따른다. |
| M3 | `tailscale serve`, Tailscale ACL, Aero(선택) | Tailnet HTTPS 노출과 접근 제어, 설정 분기. Aero는 설정 분기가 필요할 때만 도입한다. |
| M4 지칭 (완료, `TX-025`·`TX-026`) | Malli, Datalevin cardinality-many, Reitit, Babashka CLI | 지칭 원자 영속·병합, HTTP 12경로, `qs anchor`·`qs ref`, Derived 언급 인덱스와 기간별 역추적. |
| M4 전이·시야 (완료, `TX-027`) | Datalevin AVET, 순수 `.cljc` 정책 EDN | 확정 전이·최근 언급 보호 Janitor와 순수 시야 투영 분리, `:ttts` 무손실 복원과 Derived 큐 재계산. |
| M4 시야·전이 (완료, `TX-028`) | Reitit, Babashka | TTT·시야 HTTP 8경로, `qs horizon`·`qs ttt`, `bases/cli` 무의존 서브커맨드 모듈 분리. |
| M4 EVT (완료, `TX-029`) | `zstd-jni`, 종류별 보존 정책, Primary 참조 스캔 | 비인간 Aux 원장의 `.edn.zst` 분리 아카이브·GC 검증 및 Janitor `:ops/ttt-tick` 실행 기록 연계. |
| M4 HTTP·CLI (완료, `TX-030`) | Reitit, Babashka, `evt_ops` | EVT HTTP 6경로, `qs evt`, 오프라인 `just evt-*` 래퍼와 운영 문서. M4 완료 조건. |
| M5 Web·Capture·탐색 (완료, `TX-031`·`TX-032`·`TX-034`·`TX-036`·`TX-037`) | Replicant 2026.07.1, Nexus 2026.08.1, shadow-cljs 3.5.15, Playwright 1.65.2, Fetch + EDN, IndexedDB, Service Worker | 같은 출처 정적 셸·API 프록시, 순수 Hiccup/action/effect, 브라우저 메모리 토큰, PWA 정적 셸·오프라인 대기열, CLJS Node·실제 브라우저 검증. |
| M5 Knowledge·Planning (활성, `TX-033`·`TX-034`) | `docs/knowledge` EDN, Malli, 순수 `.cljc` | 버전 관리 지식과 사실 근거의 분리, 가용 시간·추정 요약, 명시적 후보/Resume 기록. 범용 규칙 엔진·자동 추론은 도입하지 않는다. |
| M5 Go TUI (완료, `TX-035`) | Go, Bubble Tea/Lip Gloss/Bubbles, HTTP/EDN | 독립 터미널 클라이언트. 서버 내부·계획 규칙을 복제하지 않고 오프라인 스풀도 두지 않는다. |
| M5 PWA (완료, `TX-036`) | manifest, 서비스 워커 정적 셸, IndexedDB outbox | 오프라인 Capture의 멱등 스풀. API 응답·토큰은 캐시하지 않고 오프라인 조회는 제공하지 않는다. |
| 보류 | 사용자 공간 `.md`·`:doc/rev`·Git, Datalevin HNSW, MCP, 외부 캘린더 | 이전 M5 예약 번호 Doc/HNSW를 포함해 번호 없는 보류 항목으로 이동했다. 실제 소비자가 생길 때 별도 TX로 검토한다. |

## 조기 도입 방지: 보류 및 기각

| 항목 | 판정과 근거·재검토 조건 |
|---|---|
| XTDB | 기각. 이중 시간은 로그 계약으로 표현하고 정본 저장소는 Datalevin으로 단일화한다. 별도 저장 엔진을 적층해 쓰기·복구 경로를 이원화하지 않는다. |
| Node/CLJS 테스트 러너 | M5(`TX-031`)에서 shadow-cljs 3.5.15·Node 22·CLJS 테스트와 Playwright 1.65.2를 채택했다. `id`·`log`의 JS 분기는 실제 Node 테스트로 확인한다. 기존 JVM·Babashka 게이트를 대체하지 않는다. |
| DataScript | 보류. 클라이언트에 로컬 구조화 조회가 필요해질 때 검토한다. 현 단계에서 Datalevin과 별도의 정본 저장소를 두지 않는다. |
| Kaocha | 보류. Polylith와 `clojure.test`로 현재 테스트를 실행할 수 있다. 필터링·감시·리포팅 등 기존 러너로 해결하기 어려운 요구가 생기면 검토한다. |
| Cloverage | 보류. 커버리지 보고나 임계치가 실제로 필요해질 때 검토한다. 현재 게이트에서는 계약과 불변식의 동작을 직접 검증한다. |
| Radicale, `vdirsyncer`, DAVx5 | `/cal/*` 활성화를 별도 TX로 승인할 때 검토한다. |
| tldraw, `nextjournal/beholder`, `latacora/mcp-sdk`(대안 `plumcp`) | 사용자 공간·시각 워크벤치 및 `/mcp` 연동을 검토할 때 후보로 둔다. |
| 커스텀 경로 AST 파서 | M0–M3에 포함하지 않는다. 시스템·사용자 공간 경계는 기존 경로 계약으로 표현한다. |
| Pathom 3 | 데이터 백엔드가 3개 이상으로 분화될 때 경계 쿼리 도입을 검토한다. |
| SCI, Cognitect Transit 직접 도입, Missionary | 필요성이 확인될 때 별도 검토한다. Muuntaja 콘텐츠 협상은 별도 Transit 계층 도입을 뜻하지 않는다. |
