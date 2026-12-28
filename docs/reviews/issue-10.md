# Issue #10 (PR #9) 리뷰 후속 — 2026-12-28

- **기준선:** PR #9, head `af026da5c877a585c13bfc015635c8c18d39e1b5`, branch `tx/m5-031-038`, base `v0.1.0` (`c55b670b715ca96d4162a50a9459a102847fac28`).
- **질의:** https://github.com/njuyoung35/quicksilver/issues/10
- **원칙:** R ID는 이 문서의 추적용 지칭이다. 원장 TX는 새로 만들거나 재작성하지 않는다. D1–D5와 ADR-0014를 따르며, H2/H3의 미완료 항목은 완료라고 표시하지 않는다.

## H1 — Integrity (이번 커밋에서 수정·검증)

| R | 처리 | 근거·검증 |
|---|---|---|
| R4-A/D/E/F | 수정 | 단일 IDB 연결(버전 비고정 `open`, `versionchange`/`close` 정리, 연결 재사용·복구), Web Locks **queued** exclusive + snapshot, `sending` 포함 auto/reauth 복구, 단일 타이머 재시도(루프 폭주 방지), online/reauth/pageshow/visibility/focus 드레인. `integrity.spec.mjs`의 IDB 업그레이드·전송 중 재개, `pwa.spec.mjs`의 offline/5xx/timeout, `session.spec.mjs`의 재로그인 경로. 브라우저 47개 통과. |
| R4-B | 수정 | 삭제는 host Confirm + Web Lock 안에서 재조회하며 sending이면 거부, IDB 실패 시 optimistic 제거하지 않고 `outbox-error`로 알림. 원문·초안 유지. `integrity.spec.mjs`의 확인/취소·IDB delete 실패·전송 중 삭제 잠금. |
| R4-C | 수정 | background ACK는 현재 선택 날짜가 record day와 같을 때만 Today를 다시 불러오고 관찰/Resume만 갱신. 어느 날짜도 강제로 바꾸지 않는다. unrelated draft는 `same-capture-submission?`로 보존. `integrity.spec.mjs` background ACK, JVM `background-ack-preserves-selected-today-date-test`. |
| R4-G/H/I + R7-B | 수정(웹/TUI) | 세션 로그인에서 read/append 역할 검증, admin 거부. Web `http`는 `X-QS-CSRF`만 사용; 세션 쿠키는 HttpOnly. malformed/non-EDN 응답은 HTTP 상태 우선으로 분류. Web 성공 계약: 201=inserted 1/skipped 0 + entries가 있으면 UUID/at/tz/kind/body/props 일치, 200=inserted 0/skipped 1 + entries 없음, 201 빈 entries 허용. 계약 밖 응답은 payload를 남긴 `전송 보류`. TUI `AppendLog`도 동일한 counts·entries(UUID/at/body 및 존재하는 경우 tz/kind) 검증. `session.spec.mjs` CSRF, `capture.spec.mjs` 역할/admin, `integrity.spec.mjs` 위조 201, Go `TestAppendSuccessContractIsStrict`. |
| R7-B의 idempotent skip 한계 | 근거 기록 | 200 skip은 **ID 기반 서버 skip** 확인이며 반환 entries가 없으므로 바이트 동일성 증명이 아니다. 웹/TUI 모두 200에 entries가 있으면 계약 위반으로 거부한다. 재전송 UUID/payload 고정은 클라이언트가 보증한다. |
| R7-C | 수정 | TUI memory-only는 유지. Ctrl+C는 초안/미전송 payload가 있으면 1차 경고, 2차에만 종료(터미널 복구는 기존 프로그램 테스트). Ctrl+N은 1차 경고, 2차에만 새 초안. Enter는 같은 UUID 재시도. 자동 새 UUID 없음. Go `TestCtrlCWithUnsentPayloadRequiresConfirmation`, `TestCtrlCQuitsEverywhere`, `TestCaptureAfterCtrlNUsesFreshIdentity`, program/race 테스트. |
| R4-J | 수정 | SW activate는 `quicksilver-shell-*` 자기 캐시만 삭제; unrelated cache 보존, IndexedDB/outbox 미접촉. `/sys`, `/q`, `/cmd`, `/web`, `/.api`와 non-GET은 캐시하지 않음. `pwa.spec.mjs` SW update·실패 알림. |
| R2-F/R5-J | 수정 | 공개 지식 allowlist는 `docs/knowledge/planning.edn` 하나. build·dev 서버 모두 allowlist 적용. `pwa.spec.mjs` knowledge 디렉터리 정확히 `planning.edn` 확인. |
| 회귀 (a)~(f) | 검증 | timeout 후 같은 UUID 1건, offline→종료/재시작→인증, 두 탭 Web Locks ACK, 전송 중 페이지 종료 재개, 위조 성공 보류, 배경 ACK 날짜/초안 유지 — 브라우저 테스트 47개와 JVM/CLI/CLJS 기준. |

## D2 — 지속 인증

- **결정:** [ADR-0014](../adr/ADR-0014-web-session-gateway-and-single-port-entrypoints.md). 사용자 승인 D2(Option A)와 2026-12-28 단일 포트 방향을 반영.
- **구현:** `projects/web/tool/session-gateway.mjs`의 same-origin 메모리 세션, `__Host-qs_session`(HTTPS)+`qs_session`(로컬 HTTP E2E 한정), CSRF/Origin, read/append 역할 검증, admin 거부, 유휴 30일/절대 90일, 로그아웃, gateway restart 무효화, `/.api` M4 bearer 투명 마운트, `/web/session` 및 BFF. 브라우저/상태/URL/스토리지/로그/SW에 raw bearer 비보관.
- **검증:** `projects/web/tool/session-gateway.test.mjs`(3 tests — roles/admin/CSRF/`/.api`/TTL/restart/Secure `__Host`), `session.spec.mjs`(4 tests — 재로드 지속, raw token 스토리지 스캔, this-time-only, logout, CSRF, no-store/no-CORS), `capture.spec.mjs` admin/역할 거부. 로컬 HTTP E2E 쿠키는 `qs_session`이며 HttpOnly/SameSite/Max-Age를 확인하고, Secure `__Host-qs_session`은 게이트웨이 단위 테스트가 확인한다.
- **실제 폰 검증 상태:** **미검증** — 사용자 Galaxy S24 Ultra의 HTTPS 프리뷰 접속·재인증·오프라인 재개는 아래 프리뷰에서 사용자가 확인해야 한다.
- **운영 경계:** 게이트웨이는 클라이언트 어댑터이며 도메인 DB/라우트를 추가하지 않는다. M4 native API bearer와 브라우저 BFF cookie/CSRF는 같은 포트여도 절대 섞지 않는다. 동일 origin의 테스트/운영 동시 운영은 쿠키·SW 때문에 금지하고, 필요하면 다른 hostname 또는 순차 운영한다.

## H2 — 의미 정합 (이번 커밋에서 수정·검증)

| R | 처리 | 근거·검증 |
|---|---|---|
| R2-A/R5-A/B/C | 수정 | D1에 따라 Today에서 후보 카드를 제거하고 `?view=lab` 실험 표면(명시적 titlebar `실험` 진입)으로 분리했다. 후보는 `실험 · 세션 후보`, 상태는 `규칙상 가능/차단`, 계획 상태는 `세션 후보(저장된 채택 아님)`로 표시하며 저장된 계획·채택·수행을 만들지 않는다. 순수 `planning` API·지식 정본·기존 명시적 log props/Resume은 보존한다. `candidate.spec.mjs`(Today 경계·lab·지식 오류), JVM 후보 렌더. |
| R5-D | 수정(표기) | 가용 구간은 `가용 합계/최장 연속`과 세션 조건 평가를 별도 표시하고, 후보 상태를 `규칙상`으로 한정했다. 실험 표면 경계 문구가 실제 실행·적합성 판정을 주장하지 않는다. 이는 적합성 표시를 분리한 것이며 Knowledge V1 evaluator의 의미를 바꾸지 않는다. |
| R5-E | 수정 | 지식 로딩 실패 시 `지식 정본 오류`로 판정을 제한하고 `규칙상 가능`을 표시하지 않는다. `candidate.spec.mjs`의 knowledge 404 시나리오. |
| R5-F | 보류 | precheck/main은 아직 하나의 세션 `equipment`·`prerequisites` 입력을 공유한다. Knowledge V1의 `resources`/`prerequisites`는 단일 조건이고 별도 precheck 자원 조건이 없다. 분리하려면 새 입력·지식 버전·제품 결정이 필요해 이번 범위에서 만들지 않았다. 거짓 분리 데이터를 추가하지 않는다. |
| R5-G/R5-I | 수정(부분) | Resume은 명시적이고 유효한 `:planning/resume`·`outcome`·`spent-min`·`action-kind`만 표시하고, 잘못된 값(숫자 resume, 문자열 outcome, bogus action-kind)을 추정·배지·오류로 승격하지 않는다. 후보 관측의 잘못된 outcome/spent도 표본에서 제외한다. JVM `resume-memo-first-and-malformed-props-are-safe-test`, `repeated-observation...`, 브라우저 Resume malformed 시나리오. |
| R5-H | 검증 | 같은 관측을 다시 토글하면 추가가 아니라 제거되고, 재추가해도 한 항목만 남는다. JVM 반복 선택 테스트. |
| R2-B/C | 수정 | Resume은 `:planning/resume`이 있는 기록을 먼저, 각 묶음은 최신순으로 표시하고 조회 범위를 `resume·outcome·spent-min·action-kind/action`으로 일치시켰다. memo-first·malformed props를 JVM/브라우저로 확인했다. |
| R6-A | 수정 | Calendar·Effort의 앵커 연결은 현재 `/q/resolve`·`/q/refs` 해석만 따르며 현재 지칭 해석임을 명시한다. 기록 당시 대상·소유 관계를 확정하지 않고, 과거 identity 엔진·새 경로·리비전을 추가하지 않는다. D3. `explore.spec.mjs`의 현재 지칭 문구 단언. |
| R6-D | 수정 | Calendar 선택을 primary log UUID와 client view-day/facet으로 구분하고, 주간에 같은 로그가 발생·적재 두 출현으로 나타나도 실제 선택 행 하나만 스크롤·포커스한다. 선택 키는 세션 상태이며 영속 스키마를 바꾸지 않는다. JVM 두 출현 선택 테스트, 브라우저 선택 복원. |
| R6-E | 수정 | Calendar `오늘`은 세션 초기 날짜가 아니라 host의 현재 현지 날짜를 재계산한다. 자정 전후 페이지 시계 브라우저 테스트와 JVM host-effect. |
| R6-B/C/F/G | 검증·한계 명시 | Effort query/detail/refs는 각자 request-id로 늦은 응답을 버리고 모호 후보를 자동 선택하지 않는다. `/q/anchors`가 지칭을 반환하지 않으므로 목록의 UUID 한계와 선택한 앵커 상세의 기존 지칭을 표시한다. 200건 refs·읽기 전용 TTT·미조회 상태는 기존 테스트 범위다. 새 API는 추가하지 않았다. |

## H3 — 최소 일상 루프 경험 (이번 커밋에서 수정·검증)

| R | 처리 | 근거·검증 |
|---|---|---|
| R3-A/B | 수정 | tablet 사이드바가 `layout-spec`의 `:drawer` 92vw·최대 360px 토큰을 사용하는 overlay가 되도록 했다. titlebar aria-expanded·backdrop·Escape·열림/닫힘 기하를 브라우저로 확인했다. `ui/layout-vars`와 core breakpoint가 같은 spec을 읽는다. 데스크톱 260px sidebar는 유지한다. |
| R3-C | 수정(부분) | 선택한 앵커 목록 항목은 이미 로딩한 상세의 기존 핸들·코드·라벨을 보여준다. 목록 API가 지칭을 반환하지 않는 한계는 UI에 명시하고, 검색·상세로 기존 지칭·출처에 접근한다. 새 API 없음. |
| R3-D | 수정 | Calendar 상세를 긴 목록 끝이 아니라 선택한 기록 바로 다음 list item에 렌더한다. 브라우저에서 상세 위치·이전 형제가 선택 행임을 확인했다. |
| R3-E | 수정 | Today 기본 화면에서 Planning 후보를 제거하고 실험 표면 진입을 명시했다. |
| R3-F/G | 수정(부분) | 실험 모드 진입 시 main focus, tablet drawer Escape, 기존 연결 dialog 포커스·IME 가드를 유지한다. `?view=lab` 초기화를 추가했고, 브라우저 history push는 이번 범위에서 추가하지 않았다. |
| R3-H/I | 검증 | H1에서 outbox 상태·재시도·삭제 확인을 다뤘고, 기존 44px·safe area·긴 지칭·IME 브라우저 테스트를 유지한다. 실제 스마트폰 검증은 H4/사용자 확인 항목이다. |


## H4 — Operability (이번 커밋)

- R7-A: Go TUI CI job(fmt/vet/test/race/build) 추가, CLJS Node suite에 workbench `api/date/explore` 추가(24 tests/394 assertions). `just web-test`에 gateway tests 포함.
- R7-D/E/F: `projects/web/tool/build.mjs`가 staging release를 만들고 검증 후 `current` 심링크를 원자적으로 교체, `dist -> current`; `version.json`에 build/assets/artifact/builtAt/commit/tools 기록. E2E는 실행마다 고유 `mkdtemp`+빈 포트, 고유 토큰/DB를 사용. 실패 시 진단 디렉터리 보존, 성공 시 정리. 기존/운영 경로 삭제 없음.
- R7-G: `scripts/preview-web.sh`가 disposable M4 18082 + gateway 18081을 기동/종료하며 기존 DB를 열지 않음. HTTPS 공개 origin은 env로 지정하며 `__Host-qs_session; Secure`. preview PWA 실패 알림, malformed URL 400/no crash, `/version.json` tools. 401/403·admin/role 거부는 automated HTTP/Playwright로 확인.
- **미완료:** `just backup-drill` disposable snapshot 최종 1회, 실제 운영 호스트 배포(별도 승인), 실제 Galaxy/SSH 결과. 아래 프리뷰에서 사용자 확인 후 최종 gate와 함께 기록한다.

## 프리뷰 (사용자 확인용, disposable)

- URL: `https://qs.crayfish-heptatonic.ts.net/`
- Native M4 API: `https://qs.crayfish-heptatonic.ts.net/.api` (CLI/TUI `QS_URL`)
- 기동/종료: `QS_PREVIEW_PUBLIC_ORIGIN=https://qs.crayfish-heptatonic.ts.net scripts/preview-web.sh start|stop|status`
- 새 disposable M4 DB는 `.local/preview/db`, 테스트 토큰은 `.local/preview/client-tokens.json`(권한 600). 기존 18081 dev stack의 DB는 열지 않았고, 프로세스만 중지했다.
- 자동 E2E는 공개 18081을 쓰지 않는다(고유 임시 포트/DB).

## R1 연결

- PR #9: https://github.com/njuyoung35/quicksilver/pull/9 (기존 head branch만 갱신; force push/새 PR 금지)
- 이 문서의 표는 각 R에 대해 코드/테스트 근거를 연결한다. H2/H3 및 실제 기기 결과는 후속 커밋/PR 본문에서 갱신한다.
