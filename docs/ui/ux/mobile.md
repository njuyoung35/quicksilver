---
title: Workbench UX — mobile
status: observed product, not approval
human_read_pct: null
---
# Workbench UX — mobile

[공통 컴포넌트와 주소](components.md)의 장치별 투영. 현재 제품과 Chromium 테스트를 설명한다. [승인 UX](../../approved/ux.md)는 desktop-first이며, [기존 mobile 제안](../../_agent/mobile-ux-proposal.md)은 조사·결정 이력이지 이 페이지를 통한 새 승인 표시가 아니다.

```text
MobileShell                        top → bottom
├─ MobileTopbar                    QS / back / page actions
├─ Editor                          same current page/editor
├─ FloatingNav                     Command · Create · Objects · More
└─ Transient surfaces
   ├─ Left drawer                   shared PrimaryPane + footer
   ├─ Right drawer                  shared Inspector
   └─ Palette / pickers / action sheets
```

- desktop의 `lhs`/`ilhs`는 왼쪽 drawer로 재구성된다. QS 토글/좌측 edge swipe로 열고, footer의 Explorer/Search/Calendar에서 같은 pane을 고른다. Space picker와 Space/App settings는 footer에서 열지만 `"ilhs"/:toolbar`에 등록된 범용 슬롯은 아니다. 오른쪽 drawer는 `rhs` Inspector를 재사용한다.
- 현재 정책은 기본 max-width `768px` 또는 모바일 UA. [장치 선언](../../../plugins/qs-workbench/features/mobile.cljc#L10-L20)은 edge `32px`, drawer `92%`, container 목록을 준다. `bhs`와 desktop `statusbar` 생략, 네 floating action은 Workbench의 직접 렌더링이다. 범용 기기 레이아웃 엔진은 아니다.
- 편집 중 floating nav 숨김·기존 dirty guard·page menu를 보존한다. Objects 슬롯이 있다고 해서 미선택 플러그인의 데이터가 있어야 한다는 뜻은 아니다. PWA도 [오프라인 shell만](../../architecture/pwa.md) 보장하며, 현재 테스트는 물리 iOS/Android 기기 인증이 아니다.

근거: [mobile shell/drawers](../../../apps/qs/src/qs/ui/workbench/view.cljc#L411-L467) · [mobile nav](../../../apps/qs/src/qs/ui/workbench/view.cljc#L567-L584) · [mobile Playwright](../../../apps/qs/test/browser/workbench.spec.mjs#L280-L401) · [Desktop](desktop.md)
