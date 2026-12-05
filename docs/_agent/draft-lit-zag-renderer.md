---
author: deepseek
---

> 업데이트(2026-12-06): EDN 단위는 view container와 view로 분리되었다(`contract-module-v0.md`).
# Drafting: Lit + Zag 렌더러

> 상태: 확정. Preact/React/Radix를 쓰지 않고 **Lit 3 + Zag vanilla + Tailwind 4 + daisyUI 5**로 EDN workbench를 렌더한다. module 저자는 여전히 EDN만 쓴다.
>
> **확정 (2026-12-06):** ① 앱 셸은 light DOM ② `client/`를 Lit 렌더러로 교체 ③ React/Radix/Preact 의존성은 첫 슬라이스 동등성 이후 제거.

## 왜 이 조합인가

| 요소 | 역할 |
| --- | --- |
| **Lit 3.3.3** | EDN이 가리키는 `:type`을 실제 DOM 컴포넌트로 구현. 작은 런타임, 표준 Web Components |
| **Zag vanilla 1.49.0** | 메뉴·다이얼로그·탭·툴팁 등 인터랙션을 프레임워크 독립 상태머신으로 |
| **Tailwind 4.3.5 + daisyUI 5.8.3** | 스타일 값과 컴포넌트 클래스. qs는 의미 토큰만 참조 |
| **CodeMirror 6** | 에디터. 프레임워크 독립이라 그대로 유지 |

React/Radix/Preact 의존성이 사라진다. 렌더러는 "EDN → custom elements" 변환기이고, 상태머신이 행동을 소유한다.

## 렌더러 구조

```text
<qs-workbench>                     # 루트 (store, context, command bus)
  <qs-region region="titlebar">    # 컨테이너: items + toolbar
  <qs-region region="lhs">
  <qs-region region="ilhs">
  <qs-region region="rhs">
  <qs-region region="bhs">
  <qs-region region="statusbar">
```

- `:type` → 태그 이름 매핑 레지스트리:
  - `:titlebar/page-name` → `<qs-titlebar-page-name>`
  - `:view/texteditor` → `<qs-texteditor>`
  - `:view/console` → `<qs-console>`
  - `:ui/button` → `<qs-button>`
- `<qs-region>`은 조립된 EDN을 받아 item/toolbar를 순서대로 렌더한다. 모르는 `:type`은 `<qs-unknown>` + 경고.
- 각 요소는 `props`를 Lit reactive property로 받고, 액션은 `qs-command` CustomEvent로 발행한다:
  ```js
  this.dispatchEvent(new CustomEvent('qs-command', {
    bubbles: true, composed: true,
    detail: { command: 'editor/save', args: {} },
  }))
  ```

## Zustand과 저장소

프레임워크가 없으므로 작은 스토어를 둔다.

- `QsStore`: workbench EDN, effective config, 현재 space/page, dirty 상태. Lit reactive controller 또는 `EventTarget` 기반.
- `@lit/context 1.1.6`로 store와 command dispatcher를 주입.
- 서버가 정본(config 조립)이고, 클라이언트는 기기/로컬·실행 오버레이만 적용해 store에 반영한다.
- 명령은 `qs-command` → 루트 핸들러 → (클라이언트 명령 | 서버 API). 이후 서버 이벤트는 SSE로.

## Zag 연결

```js
import * as menu from '@zag-js/menu'
import { VanillaMachine, normalizeProps, spreadProps } from '@zag-js/vanilla'

const machine = new VanillaMachine(menu.machine, { id: 'page-menu' })
machine.start()
const unsubscribe = machine.subscribe((service) => {
  const api = menu.connect(service, normalizeProps)
  spreadProps(this.triggerEl, api.getTriggerProps())
  spreadProps(this.contentEl, api.getContentProps())
})
```

- LitElement `connectedCallback`에서 `start()`, `disconnectedCallback`에서 `unsubscribe()` + `stop()`.
- 속성/이벤트 적용은 Lit directive 하나(`zagProps`)로 감싸 재사용한다.
- 컴포넌트별로 머신을 소유하므로 전역 상태와 분리된다. 열림/포커스 같은 일시 상태는 머신 안에 둔다.

## Tailwind/daisyUI와 Lit — Shadow DOM 주의

- **권고: 앱 셸은 light DOM**(`createRenderRoot() { return this }`)으로 렌더한다. 전역 `app.css`의 Tailwind/daisyUI 클래스가 그대로 적용된다.
- Shadow DOM을 쓰면:
  - CSS 변수(`--color-*`)는 상속되지만 **유틸리티 클래스 규칙은 경계를 넘지 않는다.**
  - 빌드한 `app.css`를 `adoptedStyleSheets`로 모든 shadow root에 주입해야 한다(공유 CSSStyleSheet 하나로 비용은 작다).
  - 테마 셀렉터(`[data-theme]`)는 호스트에서 상속되는 변수로 처리.
- 임베디드/격리 위젯이 필요해질 때만 shadow DOM을 선택한다.

## 마이그레이션

1. 현재 React workbench는 **첫 그림/참조**로 태그(`first-picture`)해 둔다.
2. module 스키마·조립·config 계약을 먼저 확정한다(이 문서의 전제).
3. `client/`를 Lit 렌더러로 교체한다. 서버는 같은 `client/dist` 경로를 서빙하므로 전환은 빌드 교체로 끝난다.
4. 첫 슬라이스: `titlebar`, `bhs`(tabs/console), `statusbar`, `texteditor` → 이후 `lhs-tree`, `palette`, `picker`, `notifications`, `context-menu`.
5. React/Radix/Preact 의존성은 Lit 렌더러가 첫 슬라이스와 동등해진 뒤 제거한다.

## 리스크와 완화

| 리스크 | 완화 |
| --- | --- |
| Zag vanilla 배선이 길다 | `zagProps` directive + 컴포넌트 1개 스파이크(메뉴) |
| Lit light DOM의 스타일 격리 부재 | 앱은 전역 테마 토큰, 격리는 이후 shadow 위젯에만 |
| 프레임워크 없는 상태 동기화 | QsStore 하나로 제한, 컴포넌트는 selector 구독 |
| Web Components 테스트 | happy-dom/jsdom 스모크 + 서버 API 통합 테스트 |
| Tailwind 4 + Web Components 도구 | esbuild + Tailwind CLI 그대로, CSS는 전역 1장 |

## 결정 (확정)

1. **light DOM**으로 앱 셸을 렌더한다.
2. `client/`를 Lit으로 **교체**한다. 이전 React 셸은 `first-picture` 태그로 참조한다.
3. React/Radix/Preact 의존성은 첫 슬라이스 동등성 이후 제거한다.
