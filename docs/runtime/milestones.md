---
author: deepseek
---
# 마일스톤 현황

## 완료

| 마일스톤 | 상태 | 내용 |
| --- | --- | --- |
| P0 Runtime Foundation | 완료 | shadow-cljs, Replicant, Zag Vanilla, 수명주기·세대·Props 경계 |
| P1 Single Machine PoC | 완료 | Collapsible 생성·조회·제어, controlled/uncontrolled, REPL/브라우저 진입점 |
| P1.5 선언 데이터·디자인 | 완료 | EDN 9개 조립·참조 검증, 토큰/레시피 CSS, 테마·밀도 |
| 호스팅 전환 | 완료 | `just use legacy\|declarative`, 상태 바 `LEGACY`/`UI-RUNTIME` |
| **M2.1 데이터 부트스트랩** | 완료 | `/api/spaces` → `navigation/switch-space` → `store/patch` 효과 적용, URL/기본 space fallback |
| **M2.2 UX Tree 셸** | 완료 | titlebar·activity·explorer·editor·inspector·panel·statusbar, activity 전환, 루트 topology |
| **M2.3 Explorer·Editor·명령** | 완료 | 서버 tree, 페이지 열기, 텍스트 편집, 저장, dirty guard, history push/replace |
| **M2.4 레이아웃·Palette** | 완료(기본형) | native resizer, 패널 탭, command palette, layout localStorage 복원 |
| **M2.6 아이콘** | 완료 | Lucide 패키지를 순수 Hiccup SVG 어댑터로 사용 |
| **M2.5 모바일** | 완료 | `devices.mobile` drawer, menu/close, edge swipe open/close, 모바일 titlebar |

## M2.4에서 의도적으로 미룬 것

- Zag Splitter/Tabs/Dialog/Combobox를 실제 머신으로 구동하는 것. 현재는 native resizer와 native palette를 사용한다.
- Context menu, keybinding resolver, `when` 기반 메뉴 노출.
- CodeMirror 편집기와 재귀 EditorGroupLayout(다중 탭/분할/병합).
- `file:*` argument form, space picker dialog, Objects overlay.
- 다중 창, SCI, contribution 런타임.

## 다음 후보

1. **M3.1** 재귀 EditorGroupLayout과 CodeMirror host. 탭/분할/에디터 상태 보존까지.
2. **M3.2** Context menu·keybinding·`when`을 현재 command metadata와 연결.
3. **M3.3** file form과 palette picker를 Dialog/Combobox로 교체.

## 검증

- `npm test`: 19 tests, 171 assertions.
- `npm run test:browser`: 18 tests (9 lab lifecycle + 9 real-server workbench, including 2 mobile).
- workbench 브라우저 테스트는 임시 QS 루트에서 실제 `boot.mjs` 서버를 띄워 space 전환·열기·저장·URL 복원·dirty guard·palette·layout reload·mobile drawer/swipe를 확인한다.
