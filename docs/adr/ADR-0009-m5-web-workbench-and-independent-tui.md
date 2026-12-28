# ADR-0009 | 2026-12-27 | M5 생활 접점: Replicant/Nexus 웹과 독립 Go TUI

- **상태:** `Active` (브라우저 자격 증명 메모리 한정 결정은 [ADR-0014](ADR-0014-web-session-gateway-and-single-port-entrypoints.md)가 대체)
- **관련 TX:** [TX-031](../tx/2026-12.md#tx-031), `TX-035`, `TX-036`, `TX-037`, `TX-038`
- **관련 결정:** [ADR-0008: 5원소 커널과 공통 바닥 브릭](ADR-0008-five-element-kernel-and-shared-bricks.md), [아키텍처 제품 책임](../architecture.md#product-responsibility)

## 맥락

M4까지 Quicksilver의 일상 접점은 Babashka CLI였다. M5는 휴대폰에서 기록하고 노트북의 다른 클라이언트에서 같은 기록을 다시 보는 경험을 목표로 한다. 동시에 M4의 Primary/Aux/Derived 복구 경계, 37개 HTTP 라우트, 3등급 토큰 권한, 기존 8개 코어 브릭을 유지해야 한다. 브라우저는 서버·DB 내부에 접근할 수 없고, 웹 전용 JavaScript 의존성이 서버·CLI 프로젝트나 Babashka `:deps {}`에 섞여서도 안 된다.

## 결정

1. **웹은 선언형 UI 브릭으로 나눈다.** `components/ui`는 테마 역할·레이아웃·Hiccup primitive만, `components/workbench`는 순수 제품 상태·의도·액션 expansion만 담당한다. DOM·HTTP·시계·UUID·포커스·IME 같은 환경 효과는 `bases/web`에 둔다. `projects/web`은 shadow-cljs·정적 자산·브라우저 테스트를 조립한다.
2. **Replicant 2026.07.1 + Nexus 2026.08.1을 고정한다.** Hiccup은 Replicant가 DOM으로 반영하고, Nexus는 명시적 `:nexus/system->state`·`:nexus/expansions`·`:nexus/effects`로 UI 의도와 호스트 효과를 분리한다. 전역 action/plugin registry를 만들지 않는다.
3. **서버 API를 추가하지 않는다.** M5 화면은 기존 `/sys/health`·`/sys/whoami`와 `/q/*`·`/cmd/log`를 소비한다. 응답의 HTTP 상태와 QS 봉투를 모두 검증하고, 저장 확인 없이 목록에 낙관적으로 추가하지 않는다. 계획 판단은 `components/planning`의 순수 공개 API에서 하고, 실제로 저장할 결과만 기존 `POST /cmd/log`의 `:log/props`로 명시적으로 기록한다.
4. **자격 증명은 같은 출처 브라우저 메모리에만 둔다.** `:read`와 `:append` 입력을 분리하고 admin 토큰을 웹에 넣지 않는다. 토큰·개인 응답을 URL·DOM 값·로그·localStorage/sessionStorage/IndexedDB에 저장하지 않는다. 새로고침 후에는 다시 인증한다. PWA 오프라인 작성은 정적 셸과 별도 outbox를 사용하고 토큰·API 응답을 캐시하지 않는다.
5. **디자인·레이아웃 값은 Clojure 데이터 한 곳에서 만든다.** `layout-spec`의 명명된 위치·치수·가시성·breakpoint와 `theme-vars`의 색 역할을 CSS 커스텀 속성으로 파생한다. CSS Grid/Flex와 native HTML만 사용하고 Tailwind·Zag·Garden·CodeMirror·React/Reagent를 도입하지 않는다.
6. **TUI는 독립 Go HTTP 클라이언트다.** Bubble Tea/Lip Gloss/Bubbles로 키보드 중심 화면을 만들되 서버의 계획 판단이나 도메인 규칙을 Go에 복제하지 않는다. `native/tui`는 자체 테스트와 빌드를 가지며 babashka CLI와 경쟁하지 않는다.
7. **구 Workbench 자산은 경계를 지켜 회수한다.** `workbench.edn`의 위치·치수, mobile breakpoint와 순수 Hiccup 사상만 이식한다. Space 문서 모델, 전역 런타임·플러그인/스페이스 레지스트리, Zag geometry 소유권, 전체 recipe interpreter, old task inspector는 복구하지 않는다. PWA manifest·아이콘·정적 셸은 TX-036에서 회수하며 구 서비스 워커를 직접 복사하지 않는다.

## 버린 대안

- **서버 렌더링 페이지나 JVM 템플릿:** M5의 오프라인·설치형 Capture와 터치 UI 요구에 맞지 않고, 기존 JVM HTTP 경계에 UI 책임이 섞인다.
- **React/Reagent·Tailwind·Zag 도입:** 현재 필요한 input/button/card를 위해 별도 런타임·빌드·CSS 프레임워크를 추가할 근거가 없다. Replicant/Nexus는 M4의 선언형 API와 잘 맞는다.
- **브라우저에서 계획 규칙 구현:** JVM·CLJS·Go가 서로 다른 판단을 갖게 된다. 순수 `planning` 공개 API와 같은 fixture만 공유한다.
- **토큰을 IndexedDB/localStorage에 저장:** 재인증 마찰을 줄이지만 XSS·프로파일 유출 위험이 커진다. 오프라인 outbox는 수집 전에 payload를 확정하되 자격 증명은 메모리에만 둔다.
- **화면용 새 HTTP 라우트·DB 테이블:** 기존 `/q/*`·`/cmd/log`와 props로 충분하며, M4의 계약과 복구 경계를 넓히지 않는다.

## 결과

- 클라이언트 추가에도 서버·store 계약은 그대로다. 웹·CLI·TUI는 같은 API를 소비하고, 웹 의존성은 `projects/web`에 격리된다.
- 브라우저는 새로고침·탭 종료 시 자격 증명이 사라진다. 이는 의도된 보안 속성이며 UX 비용은 재인증으로 흡수한다.
- M5 검증은 CLJS Node 테스트, 실제 Chromium Playwright, Go 테스트, 같은 백엔드에 대한 CLI/TUI/Web E2E를 모두 포함해야 한다.
- M5는 오프라인 Capture를 TX-036 전까지 보장하지 않는다. 원격 서버나 실제 스마트폰에서의 HTTPS 검증은 로컬 검증과 별도로 기록한다.
- 레이아웃·테마·자격 증명·오프라인 스풀을 바꾸는 후속 결정은 이 ADR을 수정하거나 새 ADR로 대체한다.
