---
author: deepseek
---
# UI 런타임의 경계와 명명 규칙

[UI Runtime 보고서](https://chatgpt.com/s/t_6b1640681de08191ba06b01c5291204c)와 [데이터 모델 보고서](https://chatgpt.com/s/t_6b1648b88f4c819186e2897d6121b186)의 첫 실행 범위다. 기존 [효과 경계](../_agent/draft-effect-boundary.md)의 원칙, 즉 의미·스키마는 데이터로 두고 라이브 자원은 엣지에서 소유하는 규칙을 이어간다. 새 앱은 기존 SSR, 플러그인 번들 수명주기, API 버전을 재정의하지 않는다.

## 네 가지 방향을 혼동하지 않는다

| 종류 | 정본 | 예 |
| --- | --- | --- |
| 정의와 선언 | 불변 Catalog | 타입, anatomy, 기여, command, recipe, 초기 placement |
| 실행 중 의미 상태 | 앱 상태 | 위치 가시성, 인스턴스 선언/세대, controlled `:desired`, EDN `:observed` |
| 실행 자원 | live runtime registry | VanillaMachine, DOM host, 구독/타이머 함수 |
| 표현 | 순수 Hiccup → bound Hiccup → DOM | 순수 Hiccup만 질의·직렬화 대상 |

[Catalog](../../plugins/ui/src/qs/ui/catalog.cljc)는 시드 v1 참조와 레이아웃 불변식을 검증한다. 토폴로지는 무엇을 포함하는가, 레이아웃은 비율 및 방향, 표현은 가시성과 모드다. 위치를 숨겨도 합성 관계와 머신을 해체하지 않는다. 열기 요청인 `:disclosure/open`과 애니메이션을 포함한 관측 가시성 `:presentation/visible`은 같지 않다.

- **Uncontrolled:** Zag만 열린 상태를 확정한다. QS는 투영을 읽는다.
- **Controlled:** Zag callback은 변경을 요청한다. 의미 연산이 `:desired`를 갱신하고 바인딩이 props를 변경한다. 관측 이벤트는 `:desired`를 덮어쓰지 않는다. 소유권 모드는 생성 때 정한다.
- **DOM:** `create → bind → commit → start`, 논리적 폐기 시 세대를 먼저 무효화한다. 이미 예약된 Zag 작업을 고려해 옛 DOM ID를 새 세대에 재사용하지 않고, microtask 처리가 끝나는 다음 task에서 종료한다. 종료를 일시 정지로 사용하지 않는다.
- **시간:** 렌더 요청은 프레임당 하나로 모은다. `:dispatched`는 머신에 요청을 전달한 상태다. `(inspect id)`의 후속 관측이나 DOM 상태를 기다려 완료를 판단한다.

## DSL과 레이어

```
입력 → Command/Directive → Operation → 데이터 업데이트 + Effect
                                           ↓
                                      Zag/DOM 어댑터 → Observed Event
```

[시맨틱 엔진](../../plugins/ui/src/qs/ui/semantic.cljc)은 요청 대상, 인자 스키마, 능력 및 쓰기 권위를 검사한다. `[:cmd/lab-open-disclosure {}]`는 사용자 명령, `[:op/disclosure-set :widget/explorer-disclosure {:value true}]`는 대상에 대한 의미 연산이다. Action은 이런 요청의 벡터 표기다. Effect는 명령 그 자체가 아니고, 이벤트는 이미 관측한 사실이다. 공개 디스패처에는 문자열 메서드 실행이나 범용 `set-state!`, Goal planner가 없다.

| 종류 | 규칙 | 예 |
| --- | --- | --- |
| 타입 / 엔진 | `:ui/<의미>` / `:zag/<머신>` 또는 `:qs/<방식>` | `:ui/disclosure` / `:zag/collapsible` |
| UI 배치 | `:window/*`, `:vloc/*`, `:container/*`, `:view/*` | `:vloc/ilhs`, `:view/lab-explorer-disclosure` |
| 인스턴스 / 리소스 | `:widget/*`, `:editor/*` / 별도 리소스 주소 | `:widget/explorer-disclosure` / `"Journal.md"` |
| 요청 / 계약 | `:cmd/*`, `:op/*`, `:cap/*` | `:cmd/lab-close-disclosure`, `:op/disclosure-set`, `:cap/disclosure` |
| 차원 / 이벤트 | 상태 범주 + 필드 / 관측 결과 | `:disclosure/open`, `:ui/state-observed` |
| 시각 | 역할 키워드, Recipe와 로컬 part | `:color/bg`, `:recipe/disclosure`, `:trigger` |
| 파일과 함수 | kebab-case ID·ns, 경로에는 `_`로 대응하는 Clojure 파일명, 효과 함수에는 `!` | `qs.ui.semantic`, `dispose!` |

DOM ID는 어댑터가 발급하는 일회 장착 식별자다. Hiccup key는 형제의 동일성을 돕는 수단이며, 논리 인스턴스·문서·기여 ID를 합치지 않는다. `.cljc`는 타입·검증·리듀서·디자인 계산, `.cljs`는 ClojureScript와 브라우저 interop, `.edn`은 선언값이다. JS는 정적 개발 서버와 테스트 도구에만 있다.

## 플러그인 철학에서 가져오는 것

[기존 확장 모델](../extension.md)의 activation / contribution / API 세 경계를 유지한다. **Plugin**은 배포·권한 단위, **module**은 기능 선언 단위, **contribution**은 기존 지점에 무엇을 추가하는가이다. Provider는 데이터를 가져오는 경계이며 컴포넌트 자체가 아니다. `:view/*`는 하나 이상의 배치된 인스턴스로 해석될 수 있다.

Lab은 신뢰된 1차 [선언 pack](../../apps/lab/resources/qs/ui/demo.edn)만 빌드에 포함한다. pack은 `:schema/version 1`과 `:plugin/id`를 가져야 하고, 기존 identity를 덮어쓰거나 알 수 없는 위치에 배치하면 실패한다. 브라우저 구현은 빌드에 명시적으로 등록한 어댑터만 존재한다. `:when`은 선언을 고르는 문맥 표현이지 권한 검사나 클로저가 아니다. `:cap/disclosure` 같은 UI 능력과 파일/리소스 접근 권한도 별개다. 기존 `*.mod.cljc` 로더를 새 브라우저에 들이지 않으며, lazy activation·lifecycle·권한/SCI는 별도 설계가 필요하다.

## 디자인 값과 역할

[디자인 컴파일러](../../plugins/ui/src/qs/ui/design.cljc)는 모드·밀도 입력 → 타입 있는 값/참조/파생 → 의미 토큰 → 슬롯의 CSS를 만든다. DTCG는 교환 후보이며 QS 내부 표기는 EDN이다. CSS pseudo/attribute 조건은 DOM 표현이고 의미 차원의 쓰기 권위가 아니다. 조립 시 더 높은 우선순위로 Zag가 만든 위치·크기·ARIA를 임의로 덮어쓰지 않는다. 잠재적인 외부 소스는 [출처 후보 목록](../../apps/lab/resources/qs/ui/seed/v0.1/design-sources.edn)에만 있고, 아직 가져오거나 실행하지 않는다.

시드의 `:space/1`~`:space/3` 표기는 현재 ClojureScript EDN Reader에서 읽히지 않는다. [명시적인 v0.1 로더](../../plugins/ui/src/qs/ui/design/resources.cljs)는 문자열/주석 밖의 해당 세 토큰만 생성 가능한 같은 키워드로 읽는다. 원문이나 의미 이름을 바꾸지 않고, 이 예외를 일반 입력 문법으로 확대하지 않는다.
