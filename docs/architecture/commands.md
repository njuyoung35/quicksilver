---
human_read_pct: null
---
# commands

this file MUST be edited only by human, not agent.

command system
- command IDs: 전체 행위 어휘 및 namespace 분석
- command metadata: 제목, 카테고리, 인자, 설명, 활성화 조건
- keybinding rules: 사용자 입력과 맥락에 따른 행위 연결

```txt
Command Registry

Command ID → Handler

getCommands() / executeCommand()
```

keybinding rule data model
- key: trigger
- command: command id
- when: context predicate
- args: arguments

key points: 입력, 행위, 실행 맥락이 서로 분리되어 있다.

```txt
keyboard input

|
V

keybinding resolver <- context (focus, state, config)

|
V

command dispatch (command id + arguments)

|
V

command handler
```

## command id의 명명 패턴

```txt
workbench.action.terminal.focusNext
│         │      │        └─ Operation
│         │      └─ Feature / Component
│         └─ Action
└─ Domain
```

vscode 패턴의 실제 사례:
- operation: cursorDown, undo
- domain.operation: editor.fold
- component.operation: list.focusDown
- domain.action.operation: editor.action.rename
- domain.action.feature.operation: workbench.action.terminal.split
- domain.object.operation: notebook.cell.execute
- domain.action.feature.operation.variant: editor.action.formatDocument.none

Command ID는 일종의 계층적 이름을 가진 평탄한 식별자로 보아야 한다. 이름의 계층이 실제 객체나 실행 구조의 계층과 반드시 일치하는 것은 아니다.

## 주요 command namespace 도메인 분리

```
Commands
├── Workbench
│   ├── Window
│   ├── Layout
│   ├── Editor Group
│   ├── Sidebar / Panel
│   ├── Terminal
│   └── View
├── Editor
│   ├── Cursor
│   ├── Selection
│   ├── Text Manipulation
│   ├── Folding
│   └── Code Intelligence
├── UI Primitives
│   ├── List
│   ├── Quick Input
│   ├── Breadcrumbs
│   └── Notification
└── Features
    ├── Explorer
    ├── Search
    ├── Notebook
    ├── Markdown
    ├── Debug
    ├── SCM
    ├── Testing
    └── Chat
```

## 행위(operation)의 어휘 패턴

행위 계열에 따른 주요 어휘:
- 생명주기: new, create, open, close, remove
- 가시성: show, hide, toggle, reveal
- 초점: focus, focusNext, focusPrevious
- 탐색: goTo, navigate, next, previous
- 공간 배치: move, split, resize, maximize, minimize
- 선택: select, expand, shrink, clear
- 편집: insert, delete, replace, rename
- 트랜잭션: accept, cancel, apply, submit
- 실행: run, execute, restart, stop
- 상태 복원: reset, undo, redo

- 공간 배치에 minimize 가 있을 필요는?
- '선택' 이름의 적절성에 대하여
- 생명주기와 편집 사이 경계는?
- run과 execute의 차이는?
- 상태 및 트랜잭션 사이 관계는? 및 편집 사이 관계는?
- reveal 과 show 간 차이는?
  - show: 대상의 가시성만 다룸
  - reveal: 대상을 관찰할 수 있도록 그 주변 맥락까지 조작한다
- goTo와 navigate 의 차이는?
  - goTo: 특정 목적지를 향한 직접적인 위치 이동
  - navigate: 탐색 가능한 공간에서 위치를 변경하는 일반적인 행위

### 공간 배치

| Operation | 변화시키는 것 |
| --- | --- |
| `move` | 위치 |
| `resize` | 크기 |
| `split` | 공간의 분할 구조 |
| `merge` | 공간의 결합 구조 |
| `maximize` | 최대화된 공간 점유 상태 |
| `minimize` | 최소화된 공간 점유 상태 |
| `restore` | 이전 공간 점유 상태 |
| `collapse` | 축소된 표현 상태 |
| `expand` | 확장된 표현 상태 |
| `hide` | 가시성 |

- for 상태: normal vs minimized vs collapsed vs hidden
- 모든 Component가 동일한 공간 배치 연산을 지원할 필요는 없다.

### selection

Q. selection이란 무엇일까? 상태 객체에 적용할 수 있는 연산들

```
Selection
├── select
├── deselect
├── selectAll
├── clear
├── toggle
├── invert
├── extend
└── shrink
```

### 생명주기와 편집 사이의 경계

이 둘의 차이는 무엇인가. 객체의 존재 및 정체성을 다루는가, 객체가 가진 내용을 다루는가에 있다.

| Lifecycle | Editing |
| --- | --- |
| `create` | `insert` |
| `destroy` | `delete` |
| `initialize` | `update` |
| `dispose` | `replace` |
| `activate` | `rename` |
| `deactivate` | `modify` |


### 재구성

```txt
Operational Domains
│
├── Existence
│   ├── create
│   └── destroy
│
├── Lifecycle
│   ├── initialize / dispose
│   ├── open / close
│   └── activate / deactivate
│
├── Mutation
│   ├── set / update
│   ├── insert / delete
│   └── replace / rename
│
├── Presentation
│   ├── Visibility
│   │   ├── show / hide
│   │   └── reveal
│   └── Representation
│       ├── expand / collapse
│       └── render / refresh
│
├── Spatial Arrangement
│   ├── move / resize
│   ├── split / merge
│   └── maximize / minimize / restore
│
├── Interaction
│   ├── Focus
│   ├── Selection
│   ├── Activation
│   └── Navigation
│
├── Execution
│   ├── invoke / execute
│   ├── evaluate
│   └── run / start / stop / pause / resume
│
├── Decision & Submission
│   ├── accept / reject
│   └── confirm / cancel / submit
│
├── Transaction Management
│   └── begin / commit / rollback / abort
│
└── History Management
    └── undo / redo / revert
```

### 더 근본적인 접근 -- 동사가 아니라 상태 차원에 주목하기

| 상태 차원 | 그 위의 대표 연산 |
| --- | --- |
| Existence | create, destroy |
| Content | insert, replace, delete |
| Structure | attach, detach, reorder |
| Geometry | move, resize |
| Visibility | show, hide |
| Expansion | expand, collapse |
| Focus | focus, blur |
| Selection | select, deselect |
| Position | goTo, navigate |
| Execution | start, pause, resume, stop |
| Transaction | begin, commit, rollback |

결국 QS의 Capability Schema를 설계한다면 세 가지를 분리할 가치가 있다.
- State Model — 객체가 가질 수 있는 상태의 차원과 제약.
- Primitive Operation — 개별 상태에 대한 기본적인 연산.
- Composite Command — 사용자에게 의미 있는 목적을 달성하기 위한 연산들의 합성.

### 상태 차원?

- Orthogonal State Modeling — 상태를 여러 독립적인 차원으로 분해한다.
- Declarative State Transition — 상태의 변화를 선언적으로 명세한다.
- Design by Contract — 연산의 사전 조건, 사후 조건, 불변식을 정의한다.
- Action Planning — 명세된 연산들을 조합하여 원하는 상태에 도달한다.

**선언적 API**를 더 세분화해보자
- A. Operation Declaration: 무엇을 할 수 있는가 -- capability
  - `defineOperation("show", contract)`
- B. Transition Declaration: 어떤 변화를 가할 것인가 -- change
  - `dispatch({ visibility: "visible" })`
  - 참고: CodeMirror, ProseMirror, XState
- C. Goal Declaration: 어떤 상태에 도달해야 하는가 -- goal
  - `achive({ nodeVisible: true })`

나의 이해
- XState 는 조합폭발을 방지하고 조합 인스턴스를 표현하는데 유리한 것 같다?

#### CodeMirror6

previous state
- document_0
- selection_0
- visibility_0
- extension state_0

transaction spec
- changes e.g. `from: 0, insert: "# Hello\n"`
- selection e.g. `anchor: 8`
- effects
- annotations

|
V

state transition: 각 StateField의 update 규칙 실행

|
V

next state

#### Design by Contract: SAS+ 와 비슷한데 "preserves"라는 술부도 존재

```dafny
method Show(view: View)
  requires view.exists
  modifies view`visible
  ensures view.visible == true
{
  view.visible := true;
}
// require, modify, ensure 같은 게 거의 타입지정자 같이 쓰였으며
// body를 구분하여 작성할 수 있다
```

#### SAS+(simplified action strcutures)

```yaml
# 상태 차원 정의합니다.
variables:
  visibility: [visible, hidden]
  expansion: [expanded, collapsed]
  focus: [focused, unfocused]

# 연산 정의합니다.
operators:
  show:
    effect:
      visibility: visible

  expand:
    precondition:
      visibility: visible
    effect:
      expansion: expanded

  focus:
    precondition:
      visibility: visible
      expansion: expanded
    effect:
      focus: focused

# 목표 상태
goal:
  visibility: visible
  expansion: expanded
  focus: focused
```

**즉 여기가 핵심입니다! "연산 합성을 명시적으로 지정하지 않고 목표 설정을 하면 엔진이 연산 합성을 추론해 조합해준다!"**

#### Eclipse

```
Command
├── Handler Resolution
│   └── activeWhen
├── Execution Availability
│   └── enabledWhen
└── UI Contribution
    └── visibleWhen
```

#### 패턴 분석

```
state + 지시(연산 선언 or 변화 내용 선언 or 목표 선언)

|
V

reconciliation controller (어떠한 엔진)

|
V

next state, effect

:= T(s, d) -> (s', e)

- T: transition engine -- rules, guards, constraints
- s: state
- d: directive -- event, change, goal
- e: effect
```

우리의 담론의 이동: command naming convention -> 상태 공간과 그 위에서 정의되는 행위의 의미론 (state and action semantics)

### 자 이제 구현체 알아볼게요: zag.js

`@zag-js/dialog` package lives in @github:chakra-ui/zag/packages/machines/dialog

머신 인스턴스 초기화 및 생명주기 연결
- 1. 생성 (machine): 고유 id와 초기 설정(defaultValue, onValueChange 콜백 등)을 넘겨 상태 머신 서비스를 생성합니다.
- 2. 구독 (service.subscribe): 머신 내부 상태가 전이될 때마다 호출될 리스너를 등록합니다. 자체 프레임워크의 리렌더링 트리거나 CLJS의 atom 업데이트(reset!) 함수를 여기에 연결합니다.
- 3. 시작/정리 (service.start() / service.stop()): 컴포넌트가 DOM에 마운트될 때 머신을 시작하고(이때 전역 이벤트 리스너나 DOM 관찰자가 등록됨), 언마운트될 때 정리합니다.

#### framework-agnostic 아키텍처에 props가 가지는 위상

모든 프론트엔드 프레임워크는 최종적으로 HTML DOM 요소의 속성(Attributes)와 이벤트 리스너를 최종 도달 종착지로 삼는다.

본질적으로 Props란, e.g. HTML 요소 `<button>`은 브라우저에서 두 가지로 정의됩니다:
- state - 현재 상태를 나타내는 속성: id, disabled, aria-expanded="true", data-state="open", style
  - identity & topology (식별 및 구조)
  - control & constraint
  - aria state
  - data & geometry (스타일 및 기하)
- handler - 사용자 입력에 반응하는 핸들러: onclick, onkeydown, onfocus
  - intent / activation
  - navigation
  - focus & blur
  - pointer & drag

zag.js의 마우스/키보드 상호작용 디자인: "DOM과 분리된 가상 모델"?

프레임워크가 서로 다른 이유, 단지: "언제, 어떻게 다기 그릴 것인가 (reactivity & rendering)"이 다르기 때문.

props의 정밀 새분화

## frame conditions

- cs/논리학/ai(자동 계획)/SE(formal verification)에서 "어떤 동작(action/operation)이 실행된 후에도 변하지 않고 그대로 유지되어야 하는 상태들을 명세하는 규칙"을 말함.

- precondition
- postcondition: 동작이 끝난 후 참이 되어야 하는 결과
- frame condition: (loop-)invariant

FSM 및 statechar의 상태 분류:
- finite state (제어 상태): 이산적 모드
- extended state / context: 실제 데이터 값 (입력값, 스크롤 위치, 선택 영역, 캐시 데이터 등)

event E occur, 상태 s1 -> s2 전이

## factored state representation

AI/RL/auto planning 같은 분야에서, 환경의 전체 상태를 한 덩어리(atomic)으로 취급하지 않고, 서로 구별되는 여러 개의 상태 변수(state variables 또는 features)들의 집합(벡터)로 쪼개어 표현하는 방식

AI에서 상태를 표현하는 수준: atomic / factored / relational or first-order

왜 FSR을 쓰는가?
- 차원의 저주 완화. 변수 10개 ^ 10개의 값 ㄷㄷ -> 각 변수 간 조건부 독립성 활용
- 일반화 - 특정 변수 값이 조금 바뀌어도 비슷한 가치/행동 공유 가능
- 해석 가능성 및 디버깅

한계: 변수의 개수와 구조가 고정
- -> object-centric or relational 표현

!cv/object detection 및 segmentation에서 마주했던 문제
- 고정된 크기의 텐서라는 감옥 안에서, 어떻게든 가변적인 개수의 객체들을 우겨넣을 수 있는가!
- fixed-shape 행렬 연산의 이슈

영리한 트릭들~
- 1. 고정된 슬롯(slot)과 그리드에 우겨넣기
  - 대표주자 YOLO, S x S 그리드로 나누기
- 2. 모서리 점(keypoints)과 파라미터로 환원하기: 기하학적 특징점 개수를 상수로 고정해보자
- 3. 이 "고정 구조"의 한계를 깬 전환점: DETR과 Mask2FOrmer
  - ?? DETR: 고정된 공간 그리드(Anchor)을 버리고 "Object Query"라는 학습 가능한 슬롯 N개를 던져준 뒤 이분 매칭

## context key system

상태 종류에 따른 실제 context key:
- focus
- visibiliity
- mode
- identity
- capabiliity
- permission / constraint
- selection
- configuration
- environment
- activity

##

- state에는 무엇이 있나?
- operation에는 무엇이 있나?
- 생명주기는 무엇으로 구성되나?
- context에는 무엇이 있나?

- 20261207 근방 최주영의 의식의 흐름
  - UX tree
  - command list -> 생명주기 및 상태머신 모델링이 필요하다.
  - life modeling

so reduct what?
- workbench topology & layout -> DOM & hiccup
  - 이점: 워크스페이스 저장·복원, 레이아웃 Undo/Redo, 보조 창(Auxiliary window) 간 상태 직렬화가 별도 코드 없이 pr-str/read-string으로 해결됩니다.
- contributions & capabilities. 확장 레지스트리와 스코프 조건?
- intents / actions
- semantic widget state
- tokens & recipes

---

20261208

결국 Emacs는 "단일 사용자, 단일 세션, 전역 상태"라는 1970~80년대의 전제 위에서 극강의 가소성을 얻은 대신 격리성(Isolation)을 포기한 구조입니다. 반면 AI 에이전트 하네스처럼 멀티 세션, 병렬 에이전트, 테스트 격리가 필수적인 현대 워크로드에서는 분리된 Key-Value 맵(Integrant/컨텍스트 맵)으로 공간을 나누고, 그 공간 내부를 동적으로 조작하는 방식이 훨씬 유리합니다.

1. 재평가 범위가 파일 밖으로 나갑니다: Clerk에서는 블록 A가 블록 B를 참조할 때만 재실행하면 되지만, PKM에서는 현재 페이지의 코드가 전혀 안 바뀌었더라도 다른 페이지의 태스크나 태그가 바뀌면 현재 페이지의 쿼리 블록이 반응해야 합니다. 결국 Clerk의 정적 DAG 대신 DataScript 트랜잭션 리스너(또는 반응형 쿼리 구독)가 재평가 엔진 역할을 맡게 됩니다.

2. 배치 파서 vs. 증분 에디터 파서: Clerk는 파일 저장 시점에 문서를 통째로 파싱해도 무방하지만, CodeMirror 6 기반의 인라인 편집기에서는 타이핑 도중 실시간으로 마크다운 토큰과 위젯 경계를 추적해야 합니다. 따라서 실시간 렌더링·데코레이션은 CM6의 증분 파서인 Lezer AST에 직접 붙고, 저장 시점의 인덱싱에만 별도 마크다운 파서를 쓰거나 Lezer 트리를 재활용하는 쪽이 훨씬 자연스럽습니다.

3. 스크립트의 역할이 출력을 넘어섭니다: Clerk의 코드 블록은 순수 계산 결과를 보여주는 데 집중하지만, PKM의 내장 스크립트는 앱 자체의 커맨드나 훅을 등록하는 부수효과(Side-effect)를 가집니다. 즉 "렌더링용 블록(Widget)"과 "시스템 확장용 블록(Space Script)" 두 가지 실행 컨텍스트를 구분해 다뤄야 합니다.

정리하자면 문서를 데이터로 다루는 파이프라인과 Viewer 추상화는 Clerk의 철학을 그대로 흡수하되, 그 아래의 반응형 갱신 축만 파일 내부 DAG에서 DataScript + Lezer 증분 트리로 갈아 끼우는 형태가 가장 이상적인 조합이 됩니다.

그래서 "브라우저조차 소유해야겠다"는 감각은 정말 정확합니다. 다만 여기서 중요한 구분이 하나 있어요. 우리가 진짜 소유하고 싶은 건 HTML/JS를 그리는 렌더링 엔진이 아니라, 탭·세션·맥락을 다루는 '껍데기(Chrome)'와 데이터 계층이라는 점입니다.

<video class="x1lliihq x5yr21d xh8yej3" playsinline="" preload="none" style="object-fit: cover; display: block;" src="blob:https://www.instagram.com/715e7817-82a4-4ae5-b48b-b0cb2478d4c5"></video>

