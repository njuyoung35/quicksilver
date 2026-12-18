---
title: Workbench UX — desktop
status: observed product and approval crosswalk
human_read_pct: null
---
# Workbench UX — desktop

이 문서는 [승인 원본](../../approved/ux.md)을 대체하지 않는다. 승인 문서의 `[X]`/`[D]`/`[R]`/`[I]`를 제품 구현 상태와 혼용하지 않는다. 화면 순서의 짧은 표준 어휘는 [공통 컴포넌트/주소](components.md)에 둔다.

```text
DesktopShell                        top → bottom
├─ Titlebar                        page / space / layout actions
├─ Body                            left → right
│  ├─ Activity + PrimaryPane?       lhs + ilhs, selected view
│  ├─ Editor                        main, current page
│  └─ Inspector?                    rhs
├─ Panel?                          bhs, Overview / Console
├─ Statusbar                       space / save status
└─ Transient surfaces              overlay, menus
```

- `ilhs`의 Explorer/Search/Calendar는 activity 선택을 공유한다. Calendar의 선언과 placeholder를 실제 calendar 도메인 기능으로 세지 않는다. 좌·우/패널 열림과 explorer 폭은 브라우저 local layout으로 저장된다. 이는 이름 붙인 composition snapshot 저장/복구가 아니다.
- 승인 원본의 활동바 Space Switcher는 `[R]`이다. **현재 데스크톱 space picker는 `titlebar` 선언**이므로 이를 `lhs`의 새 승인으로 읽지 않는다. 분할 editor groups, auxiliary window, graph, 전체 panel 후보도 승인지/실행 여부를 따로 확인한다.
- Editor/Inspector/Dock의 일부는 명시 렌더러다. “Registry에 기여하면 모든 slot에서 자동 렌더된다”는 설명은 제품과 맞지 않는다. 승인 원본의 table editor `[R]`는 별도 도구에 대한 판정이며, [Markdown 표 preview의 검토](../../features/markdown-objects.md)를 이미 승인했다는 뜻이 아니다.

근거: [shell 렌더](../../../apps/qs/src/qs/ui/workbench/view.cljc#L614-L644) · [titlebar/activity](../../../apps/qs/src/qs/ui/workbench/view.cljc#L169-L215) · [Playwright desktop](../../../apps/qs/test/browser/workbench.spec.mjs#L197-L278) · [Mobile](mobile.md)
