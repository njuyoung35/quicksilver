---
author: deepseek
---
# 승인된 UX를 이루는 컴포넌트

[승인 UX 원문](../approved/ux.md)을 수정하거나 `[D]`·`[R]` 항목을 승인하지 않는다. 이 문서는 해당 UX의 아래 계층을 [컴포넌트 레지스트리](../../ui-runtime/resources/qs/ui/seed/v0.1/components.edn)와 [워크벤치 선언](../../ui-runtime/resources/qs/ui/seed/v0.1/workbench.edn)으로 어떻게 분해할지 설명하는 초안이다.

## 합성 층위

1. **공간 원시 요소:** Stack, Row, Host, Slot. 기본 배치는 CSS가 소유한다. 모든 행·열·slot에 머신을 만들 필요는 없다.
2. **행동 원시 요소:** Disclosure, Tabs, Tree View, Splitter, Dialog, Combobox. anatomy/키보드/ARIA는 Zag가 소유한다. QS는 정의·시맨틱 바인딩·레시피를 명시한다.
3. **합성 표면:** View Container, Editor Group, Command Palette. 여러 원시 요소를 연결하고 앱 스코프·payload에서 무엇을 실현할지 정한다.
4. **실행 뷰포트:** CodeMirror의 DOM 같은 외부 객체는 빈 호스트에 부착한다. Replicant의 reconcile 범위는 host까지다.

| 승인 UX의 위치 | 하위 구조 | 정본 / 상태 | 지금 |
| --- | --- | --- | --- |
| Title bar | Row + title + layout controls | layout mode, 표시 장치는 QS | 설계만 |
| `lhs` Activity / `ilhs` View Host | icon action → container 전환 → view header/content | 선택·표시 위치는 QS, body 펼침은 Disclosure | `ilhs` Disclosure 두 모드와 위치 표시를 검증 |
| Explorer / Outline / Backlinks | Collection + Tree View + 메뉴/명령 | 트리 데이터는 Provider, focus는 Zag, 펼침/선택은 선언한 정책 | 타입·정의만; Tree View 실행 안 함 |
| `main` Editor Area | 재귀 split / group + Tabs + 빈 Editor Host | 탭·구조·확정 비율은 QS, 드래그는 Splitter, 편집 세션은 에디터 | 시드 구조와 불변식 검증만 |
| `rhs` / `bhs` | Host + Container + view slots, 필요하면 Tabs/Disclosure | 배치와 가시성은 QS | 시드 정의만 |
| `sbar` | Row + status contribution | 관측값에서 파생 | 시드 정의만 |
| Overlay | Dialog + Combobox, 메뉴는 별도 프리미티브 | 모달 열기 요청은 QS, 하이라이트·ESC·포커스 계약은 어댑터 | 시드 정의만 |

실행하는 `:ui/disclosure`에는 `root`, `trigger`, `content`, `indicator`가 있다. Part는 machine anatomy, template은 구조, recipe는 슬롯 스타일이다. 닫히는 도중에 `content` DOM을 먼저 제거하지 않는다. 이후 Tree View·Tabs·Splitter는 각각 collection, part 인자, 크기/constraints 어댑터가 마련된 뒤 같은 경계를 사용한다. 패널을 나누거나 탭을 옮기는 것은 Zag 동작이 아니라 별도 순수 레이아웃 연산이다.

현재 화면은 이 계층을 보여주는 검토용 표면이지 기존 UX의 대체 배포물이 아니다. 실제 입력·터치·브라우저 조합, 폰트·간격·색상에 대한 판단은 [검토 체크리스트](verification.md)에 따른다.
