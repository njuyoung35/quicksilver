# ADR-0013: Calendar·Effort·Horizon 읽기 관점과 모바일 탐색

- **Status:** Accepted
- **Date:** 2026-12-27
- **Context:** [ADR-0009](ADR-0009-m5-web-workbench-and-independent-tui.md), [TX-037](../tx/2026-12.md#tx-037), Issue #7

## 배경

Today는 한 날짜의 기록에 집중하고 Resume은 저장된 계획 근거를 이어 본다.
사용자는 같은 Life 사실을 날짜·앵커·시야의 다른 관점에서 찾고, 기록에서
앵커를 거쳐 관련 기록과 원래 날짜로 돌아와야 한다. 이 탐색은 새 저장소나
새 서버 계약을 만들지 않고 M4의 로그·앵커·시야 읽기 API를 그대로 소비해야
한다. Atlas와 외부 캘린더는 M5에서 숨김·보류이므로 이 결정에 포함하지 않는다.

## 결정

1. **서버 계약은 그대로:** Calendar·Effort·Horizon은 기존 `/q/day/:day`·
   `/q/anchors`·`/q/anchors/:id`·`/q/resolve`·`/q/refs`·`/q/horizon`·
   `/q/ttt/queue`만 읽는다. 새 HTTP 경로·DB 스키마·admin 권한을 추가하지
   않으며 웹은 admin 토큰을 받지 않는다. 브라우저 테스트가 앵커·TTT 사실을
   준비할 때만 disposable 서버의 fixture 전용 admin 토큰을 사용한다.
2. **Calendar는 기존 day view의 조합:** Day는 `/q/day/:day?tz=…&include-retroactive=true`
   한 건으로 읽는다. Week는 선택한 현지 날짜의 월요일부터 일요일까지 일곱
   날짜를 각각 `/q/day`로 요청하고, 응답을 날짜로 합친다. 별도 `/q/calendar`나
   `/cal/*`는 만들지 않는다. 주 경계는 현지 날짜이며 포함 경계의 중복 날짜는
   날짜 키로 합친다. 발생일·적재일·소급·체크포인트를 구분하고, 비어 있는
   날짜를 가용 시간·미수행으로 해석하지 않는다.
3. **요청 경쟁과 부분 실패:** Calendar·주간 조회는 요청 ID를 증가시키고 현재
   ID와 맞는 응답만 반영한다. 날짜를 바꾼 뒤 도착한 늦은 응답은 무시한다.
   주간의 일부 날짜가 실패하면 성공한 날짜를 유지하고 실패한 날짜와 오류를
   따로 표시한다. 한 날짜도 받지 못하면 주간 조회 오류다.
4. **선택과 복귀를 상태로 유지:** Calendar는 날짜·보기·선택한 기록 ID를
   유지한다. 기록의 선택은 상세와 앵커 지칭을 보여주고, Effort로 이동할 때
   원래 Calendar 날짜와 선택을 `:calendar/return`에 기록한다. Effort에서
   관련 기록을 열거나 "원래 날짜로 돌아가기"를 선택하면 같은 날짜·선택된
   기록을 다시 불러오고 선택 행으로 스크롤·포커스한다. 선택은 서버 사실이
   아니라 세션 상태다.
5. **Effort는 앵커 중심 읽기:** 모든 앵커를 프로젝트로 분류하지 않는다.
   `/q/anchors` 목록·상세에서 상태·태그·병합 대상을 보여주고, `/q/resolve`로
   해석한 뒤 `/q/refs?id=`로 관련 기록을 읽는다. 모호한 지칭은 서버 결과를
   자동 선택하지 않고 `/q/refs`의 후보를 사용자에게 보여 주며, 사용자가 고른
   경우에만 선택한다. 병합·퇴역은 해석 출처와 원래 지칭·대상·리다이렉트
   체인을 그대로 표시한다. 웹은 병합·보관·퇴역·분류 명령을 제공하지 않는다.
6. **Horizon은 읽기 전용:** `/q/horizon?lens=work|review|all`과
   `/q/ttt/queue`의 서버 투영만 표시한다. tier·rank·state·rule·flags와 도래한
   TTT를 바꾸지 않으며 admin 명령·TTT 전이·외부 캘린더 연동을 노출하지 않는다.
   렌즈 변경은 새 읽기일 뿐 상태 변경이 아니다.
7. **Resume은 명시적 근거만:** `/q/logs`에서 읽은 기존 로그의
   `:planning/resume`·`:planning/outcome`·`:planning/spent-min`·
   `:planning/action-kind`·`:planning/action`만 파생한다. 출처·시각·대상·조회
   범위를 보여주고, 재개 메모와 미완료/미착수 기록을 구분한다. 완료·이월을
   자동으로 만들지 않는다. 다음 날 새 브라우저와 TUI도 같은 서버 원문을
   다시 읽는다.
8. **탐색 내비게이션:** 데스크톱·태블릿은 48px 활동 막대를 유지하고 데스크톱은
   260px 보조 사이드바와 760px 읽기 폭을 쓴다. 활동 막대는 Today·Capture·
   Resume·Calendar·Effort·Horizon 여섯 목적지다. 모바일은 상단에 Calendar·
   Effort·Horizon 44px 전환을 두고 하단 Today·Capture·Resume 세 동작은 그대로
   유지한다. Timeline은 Today 안에 머물고 Atlas는 표시하지 않는다.
9. **의존 방향:** `components/workbench`가 `components/entity`·`components/horizon`·
   `components/ttt`의 공개 값 계약과 순수 판정을 읽기 위해 소비한다. 웹은
   workbench를 통해 이 계약을 조립하며 `projects/web`은 Polylith 프로젝트
   필요 컴포넌트를 명시한다. 어느 쪽도 store·server 내부를 참조하지 않는다.

## 결과

- Calendar/Effort/Horizon은 서버·DB·M4 API·CLI·TUI 계약을 바꾸지 않고
  추가된다. M5의 HTTP 표면은 37개 경로 그대로다.
- 주간 Calendar는 날짜별 요청으로 부분 실패·경쟁·재시도를 독립적으로
  다룬다. 대신 요청 수가 7개이며, 향후 월간·외부 캘린더가 필요하면 범위
  읽기 엔드포인트를 별도 TX에서 검토한다.
- 날짜·선택·스크롤 복귀는 클라이언트 세션 상태다. 새로고침하면 선택은
  사라지지만 날짜와 서버 기록은 주소·API로 다시 얻는다.
- 모든 탐색은 읽기 자격이 필요하다. 읽기 토큰이 없으면 API를 호출하지 않고
  모드별 안내와 연결 설정만 보여준다.
- 실제 스마트폰 HTTPS·SSH PTY 실측은 이 결정의 검증 범위가 아니며 별도
  미검증 항목으로 남는다.

## 검토한 대안

- **새 `/q/calendar`·`/cal/*`:** 월간·외부 캘린더를 위한 별도 계약이 필요할 때
  검토한다. M5는 기존 `/q/day`로 충분하며 새 서버 표면을 늘리지 않는다.
- **`/q/logs` 범위를 클라이언트에서 주간으로 합치기:** 기존 로그 조회로도
  가능하지만, 날짜 경계·소급 적재일·부분 실패를 서버 day view 계약과 동일하게
  다루려면 날짜별 `/q/day` 조합이 더 직접적이다.
- **모호한 지칭 자동 선택:** 사용자 의도를 대신 추정하게 되므로 금지한다.
  후보를 고르기 전에는 선택·상세 조회를 시작하지 않는다.
- **Effort에서 병합·보관·분류 편집:** 읽기 탐색의 범위를 넘고 admin 권한
  경계를 웹에 노출한다. 기존 CLI/admin 경로에 남긴다.
- **모바일 전용 목적지 6개:** 하단 내비게이션의 세 동작을 유지하고 탐색
  모드는 상단 44px 전환으로 분리한다. Atlas는 M5에서 숨긴다.

## 개정: Issue #10 D3·R3/R6 (2026-12-28)

- **현재 지칭만 따른다(D3).** Calendar·Effort에서 앵커를 여는 연결은 현재 `/q/resolve`·`/q/refs` 해석만 사용하고, 화면에서 `현재 지칭 해석`임을 명시한다. 과거 기록의 대상·소유 관계를 확정하지 않으며, 과거 identity 엔진·새 라우트·리비전을 추가하지 않는다.
- **Calendar 선택 출현을 구분한다(R6-D).** 선택은 primary log UUID에 client view-day/facet을 더한 세션 키로 보관해 같은 로그가 주간에 발생·적재 두 출현으로 나타나도 실제 선택 행만 복원·스크롤·포커스한다. 영속 스키마는 바꾸지 않는다. 상세는 긴 목록 끝이 아니라 선택 행 바로 뒤에 렌더한다(R3-D).
- **자정·태블릿.** Calendar `오늘`은 host의 현재 현지 날짜로 재계산하고(R6-E), tablet drawer는 `components/ui`의 `layout-spec` drawer 토큰(92vw·최대 360px)을 사용하며 titlebar 상태·backdrop·Escape가 실제 기하와 일치한다(R3-A/B). core breakpoint도 같은 layout spec을 읽는다.
- **Effort 목록 한계.** `/q/anchors` 목록은 지칭을 반환하지 않으므로 선택 전 항목은 UUID로 표시한다. 선택한 앵커는 이미 로딩한 상세의 기존 지칭을 보여주고, 목록 한계와 검색·상세 접근을 UI에 명시한다. 새 API를 추가하지 않는다(R3-C).
