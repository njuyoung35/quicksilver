---
author: deepseek
---
# 검증: P0/P1 런타임

기존 UI와 화면이나 동작을 대조하는 테스트가 아니다. [UI Runtime 보고서 §32–33](https://chatgpt.com/s/t_6b1640681de08191ba06b01c5291204c)의 런타임 가설과 [Declarative Data Model 보고서](https://chatgpt.com/s/t_6b1648b88f4c819186e2897d6121b186)의 선언 데이터 불변식을 검증한다.

```sh
cd ui-runtime
npm ci
npm test                        # EDN/CLJS + 순수 모델 + 디자인/스케줄러 검증
npm run install:browser         # Playwright headless Chromium 설치
npm run test:browser            # 최적화된 CLJS release + 실제 엔진의 headless 자동화
```

JDK 21과 Node 22 이상 기준이다. headless Chromium의 OS 라이브러리가 없는 환경은 [도구 안내](../../ui-runtime/tool/README.md)를 참고한다. 아래 자동 테스트는 임시 loopback 서버만 사용하며, 기존 QS 데이터 디렉터리를 읽거나 쓰지 않는다.

| 보고서 항목 | 이 브랜치가 검증하는 것 |
| --- | --- |
| Mouse / Keyboard | Zag trigger 클릭, Tab 포커스, Space/Enter, ARIA와 실제 DOM 표시 |
| REPL Invocation / Projection | REPL과 동일한 EDN 데이터 진입점에서 생성·조회·열기/닫기, 명령 접수와 관측 수렴 분리 |
| Controlled / Dynamic | 사용자 클릭 요청으로 `:desired` 커밋 및 반영, 런타임에서 disabled 갱신. 실행 중 소유권 변경 금지 |
| Unmount / Listener Count | 반복 렌더 뒤 단일 동작, 분리된 노드의 listener 정리와 머신 수 복귀 |
| Remount / Nested Machines | 중첩 인스턴스의 독립 상태·ARIA ID 및 같은 ID 재생성 뒤 옛 세대의 이벤트 무효화 |
| 데이터 모델 | 원본 등록 데이터 조립, 잘못된 배치·참조·인자 및 stale projection 거부. 레이아웃 시드의 탭 소속·중복 ID·가중치 불변식 |
| 디자인 | 네 가지 테마/밀도 조합, 단위와 별칭·파생, 누락/순환/오타, CSS 속성 보호와 조건, 지정된 색상쌍 대비 계산. WCAG 전체 검증은 아님 |
| 후속 | Layout Restore 실제 저장·복원, CodeMirror Isolation, Splitter 포인터 동작·복수 창은 P3/P4 이후. 시드 검증을 실제 동작의 증거로 보지 않음 |

## 사람이 확인할 것

1. [런타임 시작하기](index.md)대로 실행해 두 Disclosure와 Inspector의 관계가 이해되는지 확인한다.
2. 사용자 입력과 화면상의 버튼, EDN 호출이 같은 결과를 만드는지 보고, 짧은 닫힘 전이 동안 `open`과 `visible`의 차이가 의도대로인지 판단한다.
3. light/dark 및 compact/comfortable 화면에서 포커스 표시, 간격, 본문 가독성, 단계별 컴포넌트 추상화가 제품에 맞는지 검토한다. 디자인 값은 임시다.
4. 다음 구현 범위를 결정한다: Tabs/Checkbox로 공통 바인딩을 넓힐지, Splitter/Tree View로 실제 워크벤치 표면을 올릴지.
