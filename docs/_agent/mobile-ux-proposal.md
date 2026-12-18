---
author: deepseek
status: draft proposal
date: 2026-12-09
audience: product/UX review
human_read_pct: null
---
# Quicksilver mobile UX tree — draft

제안 범위: **phone portrait PWA**. Desktop/tablet은 현재 Workbench tree를 유지한다. 이 문서는 승인 UX가 아니라 `_agent/` 드래프트이며, 승인 후 `docs/approved/ux.md`와 별도 결정으로 옮긴다.

조사 기준은 2026-12-09 현재 Obsidian 공개 help/changelog(1.11.7 public)다. native build 화면을 직접 캡처한 것이 아니라 공식 문서의 동작 설명과 1.11 changelog를 대조했으므로, iOS/Android 세부 제스처·아이콘 순서는 구현 전 실제 기기 확인이 필요하다.

## 0. 결정 (2026-12-09)

이번 구현에서 확정한 사항:

- 하단 슬롯은 **Command palette / Create / Objects / More** 4개. Sidebar toggle은 상단 좌측 QS 아이콘으로 이동하고, Tasks UI/명령은 아직 QS 제품 기능으로 확정되지 않았으므로 슬롯에서 제외한다.
- 모바일 drawer는 **화면 좌우 끝 32px**에서 시작하는 수평 swipe로 열고, drawer가 열린 상태에서는 수평 swipe로 닫는다.
- Space 전환은 **index.md**를 기준으로 한다. index가 없으면 서버의 기존 fallback(첫 페이지)을 사용한다.
- Space picker는 drawer footer에서 **위쪽으로** 열리고, 오른쪽 원형 버튼의 톱니바퀴가 Settings를 연다.
- Settings는 **Space**와 **App**을 별도 탭/화면으로 분리한다.
- Workbench composition snapshot 저장·복구는 후속 작업으로 [todo.md](todo.md)에 등록했다.
- 이번 slice는 mobile tree/layout과 동작하는 버튼에 한정한다. 읽기/편집 완성, command form의 모바일화, offline PIM 데이터는 포함하지 않는다.

## 1. 조사: Obsidian mobile 1.11

Obsidian native mobile의 구조를 다음 네 층으로 읽었다.

| 층 | 관찰 | 근거 |
| --- | --- | --- |
| 읽기/탐색 | 하단 **navigation bar**는 편집 중이 아닐 때 나타나며, back/forward, quick switcher(+)·새 노트, 열린 탭 수, menu/ribbon을 제공한다. | [Mobile app](https://obsidian.md/help/mobile) |
| 읽기 집중 | 1.11부터 아래로 스크롤하면 navigation이 자동으로 숨고, 살짝 위로 스크롤하거나 탭하면 다시 나타난다. | [1.11.0 Mobile](https://obsidian.md/changelog/2025-12-10-mobile-v1.11.0/) |
| 편집 | 편집 중에는 navigation bar 대신 **mobile toolbar**가 키보드 위에 나타난다. toolbar는 스크롤·재배열·전역 command 추가가 가능하다. | [Mobile app](https://obsidian.md/help/mobile) |
| Space/설정 | vault switcher, help, Settings는 **왼쪽 사이드바 하단의 Vault profile**에 있다. 1.4.2부터 vault 이름을 눌러 빠르게 전환하는 picker가 사이드바에 추가됐다. | [Vault switcher](https://obsidian.md/help/manage-vaults), [Ribbon](https://obsidian.md/help/ribbon) |
| 사이드바 | mobile sidebars는 기본 접힘이며 swipe 또는 left expand로 연다. 1.11에서 **사이드바 탭/액션 전환을 하단에 정렬**해 엄지 동작을 개선했다. | [Sidebar](https://obsidian.md/help/sidebar), [1.11.0 Mobile](https://obsidian.md/changelog/2025-12-10-mobile-v1.11.0/) |
| 외형 | 1.11.6에서 floating navigation, full screen(스크롤 시 chrome 숨김), sliding sidebars가 Appearance 옵션으로 추가됐다. | [1.11.6 Mobile](https://obsidian.md/changelog/2026-01-26-mobile-v1.11.6/) |

중요한 해석:

- Obsidian의 **vault ≠ QS space**다. 다만 “현재 작업 컨테이너를 바꾸는 일은 전역 상단 chrome이 아니라 왼쪽 drawer의 프로필/footer에서 한다”는 IA가 QS에 그대로 유효하다.
- Obsidian의 하단 bar는 “자주 쓰는 명령의 모음”이지, 모든 기능의 메뉴가 아니다. 문서/페이지 수준의 낮은 빈도 기능은 상단의 context chrome으로 밀어낸다.
- Obsidian은 편집 상태에서 nav를 숨기고 keyboard toolbar로 교체한다. QS는 아직 서식 toolbar가 없으므로 **Save/Done 중심의 compact editor bar**부터 시작한다.
- 모바일에서 사이드바 자체가 하단형 탭 전환을 갖는 것과, 앱의 **floating nav**는 서로 다른 층이다. 두 층을 합치면 “drawer 안의 하단 탭”과 “앱 하단 floating nav”가 혼동되므로 계층을 명확히 분리한다.

## 2. 현재 QS 모바일의 문제

| 현재 | 문제 |
| --- | --- |
| `titlebar`의 `space-switcher` | space 선택이 상단 chrome에 있다. 문서 맥락과 전역 탐색이 섞이고, 한 손 조작이 어렵다. |
| `titlebar`의 mobile actions | menu/inspector/save 3개만 있고, 검색·생성·Tasks 같은 빈번한 행동이 없다. |
| `lhs` activity rail + `ilhs` | 세로 44px rail이 drawer 폭을 잡아먹고, 탭 전환이 엄지에서 멀다. |
| `statusbar` | 하단에 space/path/ready가 있어 floating nav와 경쟁한다. 모바일에서는 정보를 상단으로 접어야 한다. |
| palette | 데스크톱형 작은 overlay다. 모바일에서는 keyboard와 safe-area를 고려한 full-screen sheet가 적합하다. |
| drawer | full width에 가까운 단일 pane. space/settings가 drawer 안에 고정된 footer로 존재하지 않는다. |
| panel/inspector | 모바일에서 panel은 숨겨지고 inspector는 drawer로 열린다. 페이지 문맥 기능과 전역 기능의 구분이 약하다. |

승인 UX의 desktop tree도 space switcher를 activity bar의 **global actions**에 둔다. 현재 titlebar 배치는 desktop에서도 승인 tree와 어긋난다. 이 제안은 우선 mobile을 바로잡고, desktop titlebar space select는 별도 정리 대상으로 남긴다.

## 3. 제안 원칙

1. **빈도로 층을 나눈다.**
   - 매 세션 여러 번: floating nav.
   - 페이지를 다루는 중 가끔: top context bar.
   - 컨테이너/설정/구조 탐색: left drawer.
   - 선택한 대상의 세부: right inspector/sheet.
2. **space 선택은 상단에 두지 않는다.** 현재 space는 drawer footer의 space profile에서 바꾸고, 설정도 같은 곳에서 연다.
3. **상단은 “현재 문서”의 문맥만 소유한다.** back, title/breadcrumb, dirty/save, page overflow.
4. **하단은 “앱의 빈번한 행동”만 소유한다.** navigator, search/command, create, tasks, more.
5. **모바일에서 상태바를 유지하지 않는다.** path/space/dirty는 top bar와 drawer로 흡수하고, 하단은 floating nav에 양보한다.
6. **편집 중에는 하단 nav를 숨긴다.** 키보드 위에는 Save/Done 중심의 compact editor bar를 둔다.
7. **자주 쓰는 슬롯은 짧게 유지한다.** 모바일 bottom nav는 4개 슬롯으로 두고, sidebar toggle은 상단 QS 아이콘으로 분리한다.
8. **데스크톱 Workbench는 건드리지 않는다.** mobile tree는 `:mobile?` 분기와 drawer/footer 슬롯으로만 적용한다.

## 4. 제안 UX tree

```text
Mobile App (phone portrait, PWA)
│
├─ TopContextBar (낮은 빈도 / 문서 문맥)
│  ├─ Back (history)
│  ├─ Breadcrumb + Page title (space 이름은 표시만, selector 아님)
│  ├─ Dirty / Save indicator
│  └─ Page overflow
│     ├─ Rename
│     ├─ Move
│     ├─ Delete
│     ├─ Copy link
│     ├─ Page info / Inspector
│     └─ (space settings는 여기 두지 않음)
│
├─ Content
│  ├─ Reader / Markdown view
│  └─ Editor (textarea)
│     └─ Keyboard-adjacent editor bar (편집 중에만)
│        ├─ Done / Save
│        ├─ Undo / Redo (후속)
│        └─ Formatting (후속, mobile toolbar)
│
├─ FloatingNavigation (자주 쓰는 기능, 4슬롯)
│  ├─ Command palette  → unified palette
│  ├─ Create (+)       → create sheet
│  │  ├─ New page
│  │  └─ Capture
│  ├─ Objects          → object inbox sheet
│  └─ More             → feature sheet
│     ├─ Objects inbox
│     ├─ Calendar
│     ├─ Page info
│     └─ Install / Help
│
├─ LeftDrawer (modal, top QS icon or 32px edge swipe)
│  ├─ Header: current pane title + close
│  ├─ Body: active pane
│  │  ├─ Explorer (filter + tree)
│  │  ├─ Search
│  │  ├─ Calendar
│  │  └─ Objects
│  └─ Footer
│     ├─ Pane tabs [Explorer] [Search] [Calendar]
│     └─ Space profile
│        ├─ Current space + chevron → Space picker sheet
│        └─ Settings gear → Settings stack
│
├─ RightDrawer / InspectorSheet (page-level)
│  ├─ Page metadata
│  ├─ Task inspector
│  └─ Backlinks / provenance (후속)
│
└─ Overlays (z-axis)
   ├─ Unified palette (full-screen on phone)
   ├─ Space picker sheet
   ├─ Create sheet
   ├─ Page overflow sheet
   ├─ Settings stack
   └─ More sheet
```

### 4.1 TopContextBar

- 높이: 44–48px + top safe area.
- **왼쪽 끝: QS monogram button** — left drawer toggle. back은 그 오른쪽에 둔다.
- forward는 모바일에서 history gesture와 중복되므로 우선 제외.
- 가운데: `page title`, 아래 작은 `space/path`는 **표시만** 한다. space selector는 아니다.
- 오른쪽: dirty dot + save icon(저장 가능할 때만), `⋯` page overflow.
- navigation bar가 아니다. 문서/페이지 수준의 낮은 빈도 기능만 둔다.
- 읽기 스크롤 시 titlebar를 숨기고, 위로 스크롤/탭하면 다시 노출한다(Obsidian 1.11과 동일한 방향).

### 4.2 FloatingNavigation

- 위치: `position: fixed; bottom: calc(env(safe-area-inset-bottom) + 10px)`.
- 형태: 4슬롯 pill. Command palette / Create(primary) / Objects / More.
- 높이: 48–52px, 각 터치 영역 최소 44×44.
- 배경: 반투명 raised surface + blur; 콘텐츠 위에 떠 있되 본문 마지막 줄을 가리지 않도록 content bottom padding을 동적으로 확보.
- 자동 숨김: 읽기 모드에서 아래로 스크롤하면 opacity/translate로 숨김, 위로 스크롤/탭하면 복귀. 편집 중에는 숨김.
- drawer/palette/sheet가 열리면 nav를 inert 처리하고 backdrop 아래로 보낸다.
- Sidebar toggle은 bottom nav에 두지 않는다. 상단 QS 아이콘과 32px edge swipe가 이 역할을 맡는다.
- More sheet에서 Calendar/Page info/Objects를 노출한다.

권장 기본값:

| 슬롯 | action | 이유 |
| --- | --- | --- |
| 1 | `Command palette` | command 실행과 빠른 이동 |
| 2 | `Create (+)` | 새 page/capture의 단일 진입점 |
| 3 | `Objects` | QS object inbox |
| 4 | `More` | 낮은 빈도 feature의 안전한 배출구 |

Sidebar toggle은 상단 QS monogram이 담당한다.

### 4.3 LeftDrawer

- 폭: viewport의 약 86–92%, 오른쪽은 backdrop. full width보다 “content가 뒤에 남아 있다”는 맥락을 준다.
- 왼쪽 edge swipe로 열고, backdrop tap 또는 왼쪽 swipe로 닫는다.
- **activity rail을 기본으로 두지 않는다.** drawer body는 pane 하나가 전체 폭을 사용한다.
- 향후 Discord식 rail이 필요하면 mobile device config의 `:drawer :navigation`을 `:rail`로 바꾼다. 이때 rail은 body 왼쪽 44px에 나타나고, footer의 pane tabs는 숨겨진다. 기본값은 `:footer`.
- Footer는 두 줄이다.
  1. pane tabs: Explorer / Search / Calendar (가로 아이콘, 하단 정렬)
  2. space profile: current space name + chevron, Settings gear
- Search tab 선택 시 input autofocus.
- Scroll 위치는 pane별로 유지.
- drawer가 열리면 floating nav와 top bar는 backdrop 뒤로 간다.

### 4.4 Space 선택과 설정

```text
LeftDrawer footer
  [ docs ⌄ ]                    [⚙]
      │                            │
      ▼                            ▼
Space picker sheet             Settings stack
  ✓ docs                         Appearance
    monospace                    Mobile / navigation
    Manage spaces…               Spaces
                                 Plugins
                                 About / Install
```

- space selector는 top bar에서 완전히 제거한다.
- 현재 space는 drawer footer에 항상 보인다.
- space picker에서 선택하면 drawer를 닫고 해당 space의 index로 이동한다.
- “Manage spaces…”는 공간 관리가 구현되기 전까지 disabled/coming soon으로 둔다.
- Settings는 drawer 안에서 push되는 full-screen stack으로 연다. top bar나 bottom nav에 gear를 중복 배치하지 않는다.
- 공간별 설정과 앱 설정은 Settings stack 안에서 `Space` / `App` 섹션으로 분리한다.

### 4.5 Page overflow와 Inspector

- top bar `⋯`에 rename/move/delete/copy link/page info를 둔다.
- Inspector는 bottom nav가 아니라 **page-level action**이다. top overflow 또는 page info에서 right sheet로 연다.
- Tasks UI는 아직 제품 기능이 아니므로 bottom nav/drawer에 슬롯을 만들지 않는다.
- Overview/Console은 자주 쓰지 않으므로 More sheet로 내린다.

### 4.6 편집 상태

```text
Reading:  TopContextBar + content + FloatingNavigation
Editing:  TopContextBar + editor + EditorBar(keyboard)   ← nav 숨김
Drawer:   content + drawer + backdrop                    ← nav 숨김
Palette:  full-screen search/command                     ← nav 숨김
```

- 편집 진입: bottom nav hide, content에 `padding-bottom`을 keyboard inset만큼 준다.
- 편집 종료(blur/Done): nav 복귀.
- PWA keyboard: `visualViewport` 기반 inset + `interactive-widget=resizes-content` 검토.
- 초기 EditorBar는 `Done/Save`만. 서식/undo는 후속 mobile toolbar로 확장한다.

## 5. 빈도 배치표

| 기능 | 위치 | 근거 |
| --- | --- | --- |
| space 전환 | LeftDrawer footer → sheet | 컨테이너 변경은 문서 문맥이 아니라 workspace 문맥 |
| Settings | LeftDrawer footer | space와 같은 층 |
| Explorer/tree | LeftDrawer pane | space 내 탐색 |
| Command palette | Bottom nav | command 실행과 빠른 이동 |
| Page search | LeftDrawer Search tab | space 내 page 검색 |
| Command palette | Bottom nav Search에 통합 | 모바일에서 별도 top button은 낭비 |
| New page/Capture/Task | Bottom nav Create | 생성은 반복 행동 |
| Objects/Calendar | More sheet / drawer tab | 중간 빈도 |
| Rename/Move/Delete | Top overflow | 페이지 수준, 낮은 빈도 |
| Inspector/Page info | Top overflow → right sheet | 선택 대상의 세부 |
| Overview/Console | More sheet | 개발/운영 성격 |
| Save/Done | Top + editor bar | 편집 상태에서만 |

## 6. Desktop과의 관계

- Desktop은 현재 titlebar/toolbar/activity rail/right inspector 구조를 유지한다.
- Mobile은 `:mobile?`일 때만 다음을 바꾼다.
  - `space-switcher`를 titlebar items에서 제거
  - statusbar를 숨기고 top context bar로 정보 흡수
  - activity rail을 drawer footer pane tabs로 이동
  - drawer footer에 space profile/settings 추가
  - floating nav 추가
  - palette를 full-screen으로 전환
- Desktop space switcher를 승인 UX의 activity bar global actions로 옮기는 것은 별도 slice로 분리한다.

## 7. 구현 slice 제안

이 문서는 구현 승인이 아니다. 승인 시 다음 순서로 작게 나눈다.

1. **IA slice**
   - `space-switcher` 모바일 titlebar 제거
   - drawer footer에 space profile 추가, Space picker sheet 연결
   - Settings 진입점 drawer footer로 이동
2. **Drawer slice**
   - activity rail을 drawer footer pane tabs로 교체
   - drawer body full-width, footer 2단 구성
   - Search tab autofocus, pane scroll 유지
3. **Floating nav slice**
   - 상단 QS sidebar toggle + `Command / Create / Objects / More` 4슬롯
   - safe-area, content bottom inset, auto-hide
   - More sheet/feature inventory
4. **Top context slice**
   - back/title/dirty/save/overflow
   - mobile statusbar 제거
   - page overflow에 rename/move/delete/copy/inspector
5. **Editor state slice**
   - keyboard inset, nav hide/restore
   - Done/Save editor bar
6. **PWA/mobile verification**
   - 390×844, 360×800, landscape, safe-area
   - keyboard open, drawer, palette, offline shell
   - touch target/contrast/keyboard focus

## 8. 수용 기준

- top bar에 space selector가 없다.
- drawer footer에서 space 전환과 Settings 진입이 모두 가능하다.
- drawer를 열면 activity rail이 보이지 않고, pane 탭이 하단에 있다.
- 하단 floating nav가 항상 한 손 범위에 있고, 편집/drawer/palette 상태에서 숨거나 inert 된다.
- 하단 nav와 statusbar가 동시에 화면 하단을 차지하지 않는다.
- page rename/move/delete/copy/inspector는 top overflow에만 있다.
- 390px 폭에서 핵심 터치 영역이 44px 이상이고, keyboard가 열려도 editor/nav가 겹치지 않는다.
- PWA standalone에서도 safe-area와 offline shell이 유지된다.

## 9. 결정이 필요한 항목

1. ~~**4번째 슬롯 기본값**~~ — **Objects로 결정.**
2. ~~**Create(+)의 기본 동작**~~ — action sheet로 구현. New page/Capture는 현재 browser prompt 기반.
3. **Search와 Command 통합 방식**: 하나의 palette + `>` prefix(권장) vs 두 개의 별도 진입점.
4. **Space 전환 시 페이지 보존**: 현재 path가 대상 space에 있으면 유지(권장) vs 항상 index.
5. ~~**Settings 범위**~~ — Space/App을 별도 탭으로 분리.
6. **Tablet breakpoint**: 760px 이하만 mobile로 볼지, 작은 tablet까지 drawer+nav를 적용할지.
7. **모바일 offline 데이터**: 현재는 shell만. read cache/outbox는 별도 결정(권장: shell 유지 후 read-only snapshot).

## 9.5 구현 상태 (2026-12-09)

이번 branch에 구현된 slice:

- 모바일 titlebar에서 space selector 제거. back, page title/breadcrumb, save, page overflow만 유지.
- 상단 QS sidebar toggle, floating nav: `Command / Create / Objects / More` 4슬롯.
- LeftDrawer: activity rail 기본 제거(설정 시 `:navigation :rail`로 재도입 가능), full-width pane, 하단 pane tabs, space trigger, 원형 Settings gear.
- Space picker는 footer 위쪽으로 열리고 `index.md` 기준으로 전환.
- Settings는 Space/App 별도 탭. App theme toggle 동작.
- Objects slot은 `objects/open-inbox` effect를 받아 entry 통계와 최근 entry를 bottom sheet로 표시.
- Create sheet: New page / Capture, 기존 command에 prompt 인자를 전달.
- Top overflow: rename/move/copy link/page info/delete.
- 편집 중 nav 숨김 + Done/Save editor bar.
- PWA shell/safe-area 유지.

아직 구현하지 않은 것:

- Workbench composition snapshot 저장/복구([todo](todo.md)).
- 읽기/편집 완성, command form의 모바일화, offline PIM 데이터.
- 실제 기기(iOS/Android)에서의 제스처·safe-area 검증.

## 10. 참고

- [Obsidian Mobile app](https://obsidian.md/help/mobile) — navigation bar, mobile toolbar, Quick Action
- [Obsidian Sidebar](https://obsidian.md/help/sidebar) — mobile sidebar tabs, swipe/open behavior
- [Obsidian Vault switcher](https://obsidian.md/help/manage-vaults) — Vault profile at bottom of left sidebar
- [Obsidian Ribbon](https://obsidian.md/help/ribbon) — mobile menu/ribbon, vault/settings location
- [Obsidian 1.11.0 Mobile changelog](https://obsidian.md/changelog/2025-12-10-mobile-v1.11.0/) — auto-hide navigation, bottom-aligned sidebar navigation
- [Obsidian 1.11.6 Mobile changelog](https://obsidian.md/changelog/2026-01-26-mobile-v1.11.6/) — floating navigation, full screen, sliding sidebars
- [Obsidian 1.11.7 Mobile changelog](https://obsidian.md/changelog/2026-02-05-mobile-v1.11.7/) — public rollover of the 1.11 mobile refresh
