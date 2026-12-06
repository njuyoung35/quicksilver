---
author: deepseek
---
# UX

## 원칙

모든 생명주기를 제어하려는 시도는 엔트로피와의 무모한 싸움이다. UI는 의도가 명확히 주입된 3~4개의 약속된 평면으로 제공하고, 나머지는 방임한다.

## 네 개의 평면

| 평면 | 인지 모드 | 내용 | 생명주기 |
| --- | --- | --- | --- |
| 스트림·캡처 | free & unorganized | 빠른 캡처, 인박스, 수집 | 소유하지 않음. 발생 사실·롤업만 |
| 소비·리듬 | free & unorganized | 읽기, 리뷰, 타임박스, 재진입 | 방임 + 롤업 |
| 사유·작업 | organized | 페이지 편집, 링크, 태스크, 프로젝트 | 시스템이 상태 머신 소유 |
| 자산·감사 | organized | blobs, custody, 감사 로그, 내보내기 | 계획→실행→종료/폐기 |

## 생명주기 LoD

| 영역 | 소유 주체 | ev 해상도 |
| --- | --- | --- |
| 스트림·캡처·텔레메트리 | 소유 안 함 | 발생 사실·롤업만. 망각·확률적 검색에 위임 |
| 작업 파일·외부 플랫폼 | 외부 도구·OS·Git | 내부 편집 추적 금지. 세션 경계·마일스톤만 |
| 시간 블록·핵심 결정 | 시스템 | 계획→실행→종료/폐기 상태 머신 |

- **타임박스**를 코어 척추로 세운다.
- 사후 검색보다 **작업 재진입**을 최적화한다.
- 모드 사이에는 **막(membrane)** 을 둔다: 방임 영역에서 통제 영역으로 넘어갈 때만 상태를 승격·정리한다.

## 트리거

- 텍스트 내 트리거: `/`(슬래시 커맨드), `@`(지목·참조), `:`(emoji/ex), `[[`(wiki link), `#`(태그·채널·헤딩), `{{`(템플릿), `//`(날짜·주석), `::`(속성).
- 블록/구조: `>`, `-`, `*`, `+`, `---`, `#`, 코드 펜스, `~~`(취소선), `==`(형광펜).
- `Cmd/Ctrl + K` 단일 진입점(페이지 피커), `Ctrl + /` 커맨드 팔레트.
- 접두 키: `meta`(데스크톱), `ctrl`(바깥 앱), `shift`(앱 내부), `leader`(모달 에디터).

## 키 설계 원칙

1. **맥락 분리**: global / navigation / editor 스코프를 섞지 않는다.
2. **키보드 레이아웃 독립성**: 물리 키 위치 기준. 문자 배열에 의존하지 않는다.
3. **한/영 전환 스트레스 제거**: IME 조합 중에도 트리거가 깨지지 않도록 접두어·시퀀스를 설계한다.

## 워크벤치

- 좌측 내비게이션(space/page 트리) · 중앙 문서/에디터 · 우측 보조 패널(`Navigate:` 커맨드로 토글).
- 하단 **Dock**: Console, Inspector, Data, Libraries 같은 유틸리티 탭. SilverBullet의 workbench에 해당하며, VS Code의 panel과 유사하다.
- **Workbench**는 전체 UI 셸을 뜻하고, **Inspector**는 Dock 안의 자기성찰 뷰다.
- 상태바: 루트, space, 인덱스 상태, 동기화 상태.
- 커맨드 팔레트가 모든 동작의 단일 발견 지점.

## toolbar와 view 토글

- 각 view container는 `:items`와 `:toolbar` 슬롯을 갖는다. 아이템 배치(`:layout`, `:gap`, `:align`)와 툴바 상대 위치(`:position :start/:end/:top/:bottom`)는 컨테이너 EDN이 정의한다.
- 데스크톱 titlebar 우측 toolbar에는 **왼쪽 사이드바 / 오른쪽 사이드바 / panel / save / theme** 아이콘이 있다.
- 왼쪽 토글은 `lhs`+`ilhs`, 오른쪽 토글은 `rhs` Inspector, panel 토글은 `bhs`를 접고 편다. 명령 이름은 `view:toggle-left-sidebar`, `view:toggle-right-sidebar`, `view:toggle-panel`, `view:toggle-theme`.
- 모바일에서는 이 toolbar 토글을 숨기고 edge swipe drawer를 쓴다. toolbar 버튼은 40px 터치 타깃과 동일한 아이콘 체계를 따른다.

## Command palette

- 그냥 입력하면 command id/title/category를 검색한다.
- `/`로 시작하면 command namespace 목록으로 전환된다. `/ed..`처럼 입력하면 `editor`가 추천되고, `↑/↓` + `Enter`/`Tab`으로 `editor: `를 삽입한다.
- `editor: `, `view:`처럼 `:`를 namespace 구분자로 써도 같은 namespace filter가 된다. `/`도 동일하게 취급한다.
- `Esc`: namespace mode에서는 prefix를 지우고, 일반 mode에서는 palette를 닫는다.
- prefix 정의는 module이 소유하므로 이후 `@`, `^` 같은 prefix를 추가할 수 있다.

## Recovery

- URL이 존재하지 않는 페이지를 가리키면 공간 shell을 먼저 복구 로드하고 main 영역에 recovery 화면을 띄운다.
- 표시: missing path, error message, parent folder.
- 액션: Go to space, Choose page, Retry, Create page, Dismiss.
- explorer/topbar/statusbar는 유지되므로 다른 페이지로 이동하거나 space를 바꿀 수 있다.

## Command forms

- `file:new-file`, `file:new-folder`, `file:rename`, `file:delete`, `file:move`는 필요한 인자를 가진다.
- explorer는 target context를 채우고, 이름은 inline으로 수집한다.
- command palette는 현재 space/page를 기본값으로 채우고, 부족한 필드는 schema-driven form으로 연다.
- form은 folder/file picker, text, confirm을 지원하고, submit 전까지 mutation하지 않는다. `Esc` 또는 backdrop으로 취소한다.
- file command는 `file:` namespace가 소유하며 explorer는 consumer다.

## Explorer 상호작용

- 트리는 파일 탐색기처럼 동작한다. `↑/↓/Home/End`로 포커스 이동, `→/←`로 폴더 확장/축소, `Enter`로 페이지 열기/폴더 토글.
- `N` 새 페이지, `Shift+N` 새 폴더, `r` rename, `Delete` trash 이동, `M` move 모드. 모두 explorer focus 또는 explorer context menu가 활성일 때만 동작한다.
- 우클릭/ContextMenu/Shift+F10으로 EDN 선언 메뉴를 연다. 메뉴 항목은 command wrapper이며 우측에 유효 shortcut을 연한 색으로 표시한다.
- 메뉴가 열리면 메뉴가 최상위 focus scope가 되고, 닫으면 anchor item으로 포커스가 돌아간다.
- 모든 context menu 하단에는 `Inspect (Q)`와 `Inspect Quicksilver (Shift+Q)`가 있다. Q는 browser DevTools를 시도하고(웹에서는 실패할 수 있음), Shift+Q는 Quicksilver inspector를 열어 selector/rect/target/outerHTML을 보여준다.
- explorer item 아이콘은 Lucide(folder/file/chevron)로 표시하고, toolbar/메뉴도 같은 Lucide 아이콘 체계를 쓴다.
- 페이지는 드래그로 폴더/root에 이동할 수 있다. 삭제는 확인 후 `.trash`로 이동한다.
- filter input에 포커스가 있으면 `N`/`r`은 command가 아니라 텍스트 입력이다.

## view와 view container

- **view container**는 영역(layout)과 규칙(size, min/max, resizable, scroll, modal)을 정의한다. `view-containers/*.edn`.
- **view**는 `:type`/`:props`/config/`:when`을 정의하고 placement로 컨테이너의 `items`/`toolbar` 슬롯에 놓인다. `views/*.edn`.
- view는 컨테이너의 레이아웃·규칙을 이용하고, 컨테이너는 view의 내용을 모른다.
- overlay 컨테이너(`:layout :overlay`)가 palette/picker 같은 modal view를 담는다.

## 레이아웃 배분

숫자는 테마가 아니라 **view container EDN**이 소유한다(`view-containers/<region>.edn`의 `:size`).

| region | 기본 | 최소 | 최대 | resizable |
| --- | --- | --- | --- | --- |
| `:titlebar` | height 48px | — | — | no |
| `:lhs` | width 48px | 44px | 56px | no |
| `:ilhs` | width 280px | 200px | 420px | yes |
| `:rhs` | width 320px (기본 collapsed) | 240px | 480px | yes |
| `:bhs` | height 240px | 120px | 480px | yes |
| `:statusbar` | height 24px | — | — | no |
| `:main` | fill | — | — | — |

- 보더 1px, 영역 간 gap 8px(내부 툴바 기준).
- 리사이즈: ilhs는 좌우 드래그, bhs는 상하 드래그. 키보드 ←/→·↑/↓(Shift 32px), 더블클릭 초기화.
- 조정값은 device/local 레이어로 `localStorage`(`qs-layout`)에 저장되고, 컨테이너 `:size`의 min/max를 넘지 않는다.

## 모바일 문법

- breakpoint(기본 768px) 이하: `lhs`/`ilhs`/`bhs`/`rhs`는 기본 숨김. topbar와 statusbar는 그대로.
- `lhs`+`ilhs`는 중앙 로우 위로 슬라이드되는 **왼쪽 drawer**가 된다. Discord처럼 화면 가장자리에서 열리고 중앙 로우 **전체 폭**을 덮는다.
- `rhs`는 **오른쪽 drawer**로 열린다. 오른쪽 화면 끝에서 왼쪽으로 스와이프하면 Inspector가 나온다.
- 왼쪽 가장자리 → 오른쪽 스와이프로 왼쪽 drawer 열기, 오른쪽 가장자리 → 왼쪽 스와이프로 오른쪽 drawer 열기. 각각 반대 방향 스와이프로 닫는다. ☰/backdrop/Inspector × 버튼도 동작한다.
- drawer 폭은 `100%`, 메뉴 버튼은 40px 터치 타깃, `touch-action: pan-y`로 세로 스크롤을 방해하지 않는다. CodeMirror 위에서 시작한 edge swipe도 window capture + edge hit 영역으로 잡는다.
- safe-area inset(top/bottom/left/right)을 titlebar/statusbar/drawer에 반영한다.
- `bhs`는 기본 꺼짐. 데스크톱에서는 기존 layout을 유지한다.
- device config는 `@qs/mobile` plugin의 `:devices {:mobile {...}}`가 소유한다.

## 접근성·테마

- 라이트/다크, 시스템 설정 추종.
- 렌더링은 호스트 테마 토큰을 따르고, 하드코딩 색을 피한다(문서 렌더러는 예외적으로 자체 스타일).

## **confirmed by human**

- workbench: refers to the overall qs UI components (they are view container): title bar, lhs (activity bar), ilhs (inner lhs; primary side bar in vscode), rhs (secondary side bar in vscode), bhs (panel in vscode, consist of 'composite', workbench in SB), status bar
  - each view container expose it's own programmatic(?)/declarative api
  - view container's declarative elements: item, toolbar
- common ui elements
  - command palette
  - picker
  - notifications
  - webview
  - context menus
  
- programmatic language features (communicates with LSP!)
  - hover information (`Hover API`)

- [ ] context menu (`-ize`): bold / italic / code / highlight / wiki-link / link / comment
- [ ] line actions: turn into heading/bullet/numbered/task, upload file, add comment (context-aware)

흐름: view container/view 수집 → 스키마/참조 검증 → config 해석 → workbench EDN 조립 → 클라이언트 렌더러가 :type을 내장 컴포넌트에 매핑.

순서/충돌은 :order → :priority → :id로 결정적입니다. 미지의 :type은 placeholder + 경고.