# ADR-0014 | 2026-12-28 | 지속 웹 세션 게이트웨이와 단일 공개 포트 엔트리포인트

- **Status:** Accepted (사용자 D2 승인, 2026-12-28)
- **관련:** [ADR-0009](ADR-0009-m5-web-workbench-and-independent-tui.md), [ADR-0012](ADR-0012-offline-pocket-capture-and-static-shell.md), Issue #10, `TX-031`, `TX-036`, `TX-038`
- **대체 범위:** ADR-0009의 **브라우저 자격 증명 메모리 한정** 결정만 대체한다. M4 37개 라우트, 3역할 토큰, 서버·DB·CLI·TUI 계약은 바꾸지 않는다.

## 맥락

모바일 PWA는 브라우저/앱을 다시 열 때마다 read/append 토큰을 다시 입력해야 했고, 이는 매일 쓰는 Capture 경로를 막았다. 반대로 raw bearer를 localStorage·IndexedDB·URL·로그·서비스 워커에 두는 것은 XSS·프로필 유출 위험이 크다. 운영 요구는 Tailscale 같은 **하나의 HTTPS 공개 포트**에서 브라우저 UI와 기존 M4 API(CLI/TUI)를 함께 쓰되, 서로 다른 신뢰 경계를 섞지 않는 것이다.

## 결정

1. **하나의 공개 포트, 별도 엔트리포인트.** `projects/web/tool/serve.mjs`가 공개 포트의 수신자가 된다.
   - `/` 이하: Quicksilver 웹 PWA 정적 셸.
   - `/web/session`: same-origin 세션 로그인·조회·로그아웃.
   - `/q/*`, `/cmd/*`, `/sys/*`: **브라우저 BFF** — 세션 쿠키와 CSRF/Origin 검증으로만 접근한다. 브라우저의 bearer는 받지 않는다.
   - `/.api/*`: **기존 M4 HTTP API의 투명한 마운트** — 호출자의 `Authorization: Bearer`를 그대로 전달하고 브라우저 세션·CSRF를 무시/차단한다. 37개 M4 라우트는 내부에서 변경하지 않는다.
   - M4 서버와 Datalevin은 내부 포트/프로세스로 남는다. Node 게이트웨이는 **클라이언트 어댑터**이며 새 도메인 API·DB·identity provider가 아니다.
2. **세션은 서버 메모리, 브라우저에는 불투명 쿠키.** 로그인 요청의 토큰은 게이트웨이가 M4 `/sys/health`와 `/sys/whoami`로 역할을 확인한 뒤 메모리 Map에만 보관한다. 브라우저에는 다음만 준다.
   - `__Host-qs_session`: `HttpOnly; Secure; SameSite=Lax; Path=/`; remember 시 Max-Age 90일, 아니면 browser-session cookie.
   - 세션별 CSRF token(응답 JSON)과 역할/비밀 여부 메타데이터.
   - raw read/append/admin 토큰은 응답·상태·DOM·URL·로그·SW·IndexedDB에 남기지 않는다. 로그인 입력은 제출 직후 지운다.
3. **최소 권한·거부.** read 필드는 `:read`, append 필드는 `:append`만 허용한다. admin 토큰은 로그인에서 거부한다. 토큰 field가 바뀌면 세션 설정 없이 400/403으로 끝낸다. `/.api`를 제외한 BFF 쓰기 요청은 Origin 일치 + 세션별 `X-QS-CSRF`가 필요하다. 쿠키만으로 상태를 바꾸지 않는다.
4. **TTL·재인증.** 유휴 30일, 절대 90일(서버 메모리)이다. 게이트웨이 재시작, 로그아웃, 만료, revoke/401은 세션을 무효화한다. 브라우저는 재로그인해야 하지만 **오프라인 outbox와 원문은 인증과 독립으로 유지**된다. 재인증 뒤 같은 UUID payload로 다시 드레인한다. remember 쿠키여도 게이트웨이 메모리에 없는 세션은 유효하지 않다.
5. **단일 포트의 테스트·운영 분리.** 포트는 전송 수단일 뿐이다. 테스트/프리뷰는 **별도 disposable DB·테스트 토큰·내부 M4 포트**를 쓴다. 기존/운영 DB와 토큰을 열지 않는다. 자동 브라우저 E2E는 실행마다 고유 임시 디렉터리/포트를 쓰고, `just check`/`web-test`는 공개 18081을 점유하지 않는다.
6. **단일 포트에서도 섞지 말아야 할 경계.**
   - M4 native API(bearer, CLI/TUI)와 브라우저 BFF(cookie+CSRF)는 인증·권한·감사 경계가 다르므로 같은 리스너를 써도 **엔트리포인트와 자격 증명을 절대 공유하지 않는다**.
   - 브라우저 쿠키와 서비스 워커/캐시는 origin-scoped다. 테스트/프리뷰와 운영을 같은 hostname·port의 동일 origin에서 **동시에** 운영하지 않는다. 필요하면 다른 hostname 또는 한 번에 하나만 운영하고, 캐시/쿠키를 분리한다. 이 이슈의 프리뷰는 disposable DB로만 18081을 사용하고 운영 호스트 배포는 별도 승인을 받는다.
   - 세션 Map은 도메인 상태가 아니다. 로그·log/anchor/day/TTT는 계속 M4 Datalevin만이 정본이며, 웹은 M4 읽기/쓰기 계약을 통해서만 접근한다.
7. **로컬 HTTP 테스트 예외.** HTTPS 공개 프리뷰/운영은 `__Host-qs_session; Secure`를 사용한다. 자동 E2E의 HTTP localhost에서만 `qs_session` 비-Secure 이름/속성을 허용한다. 이는 테스트 어댑터 한정이며 공개 HTTPS 배포에서 Secure/`__Host`를 끌 수 없다.

## 버린 대안

- **raw bearer를 localStorage/IndexedDB에 저장:** 재인증 제거 효과보다 XSS·프로필 탈취 위험이 크다. D2의 핵심 금지 사항이다.
- **브라우저가 M4 bearer를 직접 들고 `/.api`를 호출:** D2의 원문 토큰 비보관과 roles 검증을 우회한다. BFF와 native API의 경계가 무너진다.
- **새 DB/identity provider/공용 세션 secret:** 단일 사용자·Tailnet 규모에 과하다. 서버·DB 계약과 M4 37 route를 불필요하게 늘린다.
- **포트마다 Tailscale 서비스 등록:** 사용자 운영 비용이 커서 하나의 포트와 엔트리포인트 라우팅을 채택한다.
- **게이트웨이가 세션을 DB에 저장:** 로그인 편의를 위해 도메인 DB에 인증 상태를 섞을 이유가 없다. 재시작 시 재인증을 수용한다.

## 결과

- M4 bearer·37 routes·CLI/TUI 계약은 그대로다. CLI/TUI는 `https://<host>/.api`를 `QS_URL`/`--url`로 사용한다.
- 브라우저는 쿠키+CSRF만으로 재개하며, 게이트웨이 재시작 시 재로그인한다. 오프라인 outbox는 유지된다.
- `/.api`와 BFF는 코드·테스트·문서에서 다른 엔트리포인트로 취급한다. `/.api`는 쿠키를 무시하고, BFF는 bearer를 무시한다.
- E2E는 고유 포트/임시 DB, `just web-test`는 공개 포트를 점유하지 않는다. 프리뷰는 `scripts/preview-web.sh`로 기동/종료하며 기존 DB를 열지 않는다.
- 동일 origin에서 테스트/운영을 동시에 운영하지 않는다는 운영 제약이 남는다. 다른 hostname/port 또는 순차 운영이 필요하다.
