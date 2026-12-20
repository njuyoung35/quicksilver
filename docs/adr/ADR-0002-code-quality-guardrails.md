# ADR-0002 | 2026-12-20 | Clojure 품질 가드레일과 테스트 계약

- **상태:** `Active`
- **관련 TX:** [TX-010](../tx/2026-12.md)
- **관련 설계:** [4계층 구조와 호스트 경계](../architecture.md#4계층-구조와-호스트-경계)

## 맥락

순수 `.cljc` 로그에 저장소와 서버 브릭을 붙이기 전에, 포맷·관용구·계층 방향·공개 함수 계약을 반복해서 검증할 수 있어야 한다. 개발자와 CI가 같은 게이트를 실행하되, 정적 검사에서 드러나는 문제 때문에 JVM 테스트까지 기다리거나 프로덕션 경로에 테스트 계측을 도입하지 않는다.

## 결정

### 1. Fail-fast 게이트는 `bb check` 한 곳에 정의한다

`mise x -- just check`는 CI와 같은 `mise x -- bb check`에 위임한다. 다음 순서에서 첫 실패에 중단한다. 빠른 네이티브 검사 두 개를 앞에 둬, 단순 오류를 후속 JVM 검사의 기동 비용을 들이기 전에 발견한다.

1. `clj-kondo`: CLJ/CLJS 정적 린트. 인라인 `def`를 오류로 처리하고, `malli.core/validate` 직접 호출 대신 사전 컴파일한 `malli.core/validator` 사용을 유도한다. 의존성 린트 설정이 없는 클린 환경에서는 `kondo-sync`로 설정을 먼저 동기화한다.
2. `actionlint`: GitHub Actions 워크플로를 검사한다.
3. `cljfmt check`: 파일을 고치지 않고 포맷만 검사한다. 수정이 필요할 때는 검증과 별도로 `mise x -- just fmt`를 실행한다.
4. `splint`: 정적 오류 검사와 별도로 비관용적인 Clojure 표현을 찾는다.
5. `poly check`: Polylith 작업공간과 브릭의 공개 인터페이스 경계를 검사한다.
6. `clj-depend`: 도메인 계층의 단방향 의존성을 검사한다. `log`는 다른 브릭에 의존하지 않고, `store`는 `log`, `server`는 `log`와 `store`를 참조할 수 있다.
7. `poly test`: `:all :dev` 범위의 JVM 테스트를 Malli 계측과 함께 실행한다.

`clj-depend`는 TX의 `com.github.ericdallo/clj-depend` 좌표를 공개 저장소에서 확인할 수 없어, [Clojars에 배포된 `com.fabiodomingues/clj-depend` 0.11.1](https://clojars.org/com.fabiodomingues/clj-depend)을 사용한다. TX의 `:depends-on` 관계는 도구가 지원하는 [문자열 정규식 `:defined-by`와 `:accesses-layers` 집합](https://github.com/fabiodomingues/clj-depend/blob/8e6a19e7ad900dc6910adf6e3f68f29d630f7467/README.md#layer-checks)으로 표현한다. 좌표와 설정 문법을 맞추는 정정이며 허용하는 의존 방향은 바꾸지 않는다.

게이트에 걸린 코드는 규칙에 맞게 수정한다. 린트·계층·계측 규칙을 임의로 비활성화하거나 무시 규칙을 추가해 실패를 숨기지 않는다.

### 2. Malli 함수 계측은 JVM 테스트 경계에서만 활성화한다

공유 `.cljc` 공개 API의 `m/=>`로 인자와 반환값 계약을 선언한다. 계측의 시작과 종료는 JVM `clojure.test`의 `:once` 픽스처가 맡는다. 테스트를 실행하기 전에 `malli.instrument/instrument!`를 호출하고, 실패하더라도 `finally`에서 `malli.instrument/unstrument!`로 해제한다. 프로덕션은 계측 네임스페이스를 참조하거나 호출하지 않는다. 정상 실행 경로의 입력 검증·오류 설명은 사전 컴파일한 validator·explainer에 맡긴다. CLJS 분기는 정적 린트 범위이며 Node/JS 런타임 테스트를 보장하지 않는다.

`matcher-combinators`는 중첩 EDN IR과 응답·오류 봉투를 구조적으로 비교한다. `test.check`는 타임라인의 단조성과 원소 보존, 정규화된 로그의 EDN 무손실 왕복, 이관 ID의 결정론성과 유효 IANA 시간대의 날짜 형식을 검증한다. 두 도구는 개발 테스트 클래스패스에만 둔다.

### 3. 대안과 보류 조건

| 도구 | 판정 | 근거와 재검토 조건 |
|---|---|---|
| `zprint` | 제외 | Clojure 포맷 표준과 적용·검사 분리는 `cljfmt`로 충분하다. 두 번째 포맷 정책과 폭넓은 재포맷 변경을 들이지 않는다. |
| `eastwood` | 제외 | JVM 컴파일러 기반 분석은 별도 강점이 있지만, 현재는 `clj-kondo`의 정적 검사와 `splint` 관용구 검사로 필요한 피드백을 얻는다. 진단 중복과 추가 JVM 분석 비용을 피한다. |
| Kaocha | 보류 | Polylith 러너와 `clojure.test`로 픽스처·속성 테스트를 실행할 수 있다. 필터링·감시·리포팅에 기존 러너가 충족하지 못하는 요구가 생기면 검토한다. |
| Cloverage | 보류 | 현재는 계약과 불변식을 직접 검증한다. 커버리지 보고나 임계치가 팀의 실제 검증 요구가 될 때 별도 계측과 유지 비용을 검토한다. |

## 검증 범위

도입 시 금지된 계층 참조를 넣으면 `bb depend` 및 전체 게이트가 실패하고, JVM 테스트에서 `m/=>` 인자 계약을 깨면 `:malli.core/invalid-input` 계측 오류가 드러나야 한다. 두 위반은 실패를 확인한 뒤 원복하고 전체 게이트를 다시 실행한다. 이 검증은 저장소나 HTTP 런타임의 구현을 포함하지 않는다.
