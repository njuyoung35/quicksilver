---
author: deepseek
---
# 모바일 화면 구성과 swipe

## 데이터 출처

새 워크벤치는 화면 구성을 새로 하드코딩하지 않고 기존 `qs-mobile` module의 선언을 소비한다. 서버는 `workbench.devices.mobile`을 payload에 포함한다.

```clojure
{:breakpoint 768
 :hide-containers ["lhs" "ilhs" "bhs" "rhs"]
 :drawer {:containers ["lhs" "ilhs"]
          :right-containers ["rhs"]
          :edge :left
          :edge-width 28
          :width "100%"
          :toggle true}}
```

원본은 [qs-mobile module](../../plugins/qs-mobile/modules/qs-mobile.mod.cljc)이다. payload에 `:devices`가 없을 때만 [model.cljc](../../apps/workbench/src/qs/ui/workbench/model.cljc)의 같은 기본값을 사용한다. `breakpoint` 이하 viewport이거나 모바일 UA이면 drawer layout을 쓴다.

## 매핑

- `hide-containers`는 **일반 흐름에서 숨길** 컨테이너다. drawer에 속한 `lhs`·`ilhs`·`rhs`는 숨김 대상이어도 drawer 안에서는 계속 렌더한다.
- `drawer.containers`는 왼쪽 drawer, `right-containers`는 오른쪽 drawer에 넣는다.
- `bhs`는 모바일에서 렌더하지 않는다. status bar와 titlebar는 유지한다.
- `width`는 CSS `--qs-wb-drawer-w`로 전달한다. 현재 기본값은 `100%`라 drawer가 본문을 덮는다. 이 경우 닫기는 close button, 메뉴 button, swipe로 한다.
- `edge-width`는 화면 가장자리 hit 영역이다. 기본 28px.
- titlebar의 메뉴(왼쪽 drawer), Inspector, Save 아이콘은 모바일 전용 동작이다. 데스크톱 toolbar는 모바일에서 숨긴다.

## Swipe 동작

레거시 `startEdgeSwipe`/`resolveEdgeSwipe`와 같은 정책을 순수 함수로 옮겼다.

- drawer가 닫힌 상태: 왼쪽 가장자리에서 오른쪽으로 48px 이상 → 왼쪽 drawer, 오른쪽 가장자리에서 왼쪽으로 48px 이상 → 오른쪽 drawer.
- drawer가 열린 상태: 왼쪽 drawer에서 왼쪽으로 48px 이상 → 닫기, 오른쪽 drawer에서 오른쪽으로 48px 이상 → 닫기.
- 수평 이동이 수직 이동보다 커야 한다. palette가 열려 있으면 시작하지 않는다.
- 브라우저는 pointer event를 `window` capture로 받는다. CSS `touch-action: pan-y`로 세로 스크롤을 유지한다.
- space/page 이동 시 drawer를 닫는다. `Escape`도 drawer를 닫는다.

## 검증

- [workbench.spec.mjs](../../ui-runtime/test/browser/workbench.spec.mjs)의 mobile describe: menu/close button, 왼쪽 가장자리 swipe open, 열린 drawer swipe close, 오른쪽 가장자리 swipe open, inspector 내용.
- [workbench_test.cljs](../../apps/workbench/test/qs/ui/workbench_test.cljs): `devices.mobile` 병합, hide/drawer 집합, 48px threshold, 수평 우선, close/open 방향.
- 실제 scroll/터치 감도와 안전 영역은 자동 테스트가 아니라 사용자 기기 검토 항목이다.
