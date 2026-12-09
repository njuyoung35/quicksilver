---
author: deepseek
---
# 선언형 QS UI Runtime

선언형 제품은 [Workbench 진입점](../../apps/workbench/src/qs/ui/workbench.cljs), 실험은 [Lab 진입점](../../apps/lab/src/qs/ui/browser.cljs)에 있다. 같은 [Shadow 빌드 설정](../../ui-runtime/shadow-cljs.edn)을 사용하되 별도 아티팩트를 만들며, 제품은 Lab의 시드나 EDN 콘솔을 import하지 않는다. 기존 Lit 워크벤치는 `just use legacy`로 참조·비교할 수 있다.

## 출처

- [UI Runtime 설계 보고서 v0.2](https://chatgpt.com/s/t_6b1640681de08191ba06b01c5291204c): Replicant, Zag Vanilla, 의미 상태/라이브 객체 분리와 P0–P1 검증.
- [Declarative Data Model v0.1](https://chatgpt.com/s/t_6b1648b88f4c819186e2897d6121b186): 컴포넌트, 토폴로지, 기여, 명령·연산, 상태 차원, 토큰·레시피의 EDN 모델.
- [시드 보관 내역](../../apps/lab/README.md): ZIP SHA-256 `38ce23e4218f2c11adbfcdc86de5508cb166410ccdcb7df1ce951c5b22ede348`. 파일 내용과 ID는 유지했다. Lab 고유 자료와 공용 token/recipe는 각 소유 경로에 있다. [실행용 기여](../../apps/lab/resources/qs/ui/demo.edn)와 [임시 테마 값](../../plugins/ui/resources/qs/ui/design/themes/qs-provisional.edn)은 원문과 별도다.

## 켜 보기

Node 22 이상과 JDK 21, npm이 필요하다. `just`는 선택 사항이다. 아래는 이 워크트리의 루트에서 실행한다.

데이터 워크벤치는 QS 서버의 API가 필요하므로 루트에서 실행한다.

```sh
just use declarative
just dev                 # 선택한 UI를 빌드하고 http://127.0.0.1:18081/
```

`ui-runtime/`만으로 UI 상태와 Zag 브리지를 보려면 정적 lab을 사용한다.

```sh
cd ui-runtime
npm ci
npm run dev              # http://127.0.0.1:8765/?surface=lab
```

`npm run dev`와 `npm run preview`는 정적 서버이므로 `/api/*`가 없다. 따라서 workbench가 아니라 `?surface=lab`에서 lab을 연다. release를 보려면 `npm run build` 후 `npm run preview`를 사용한다.

## 호스팅 전환

루트에서는 기존 Lit 셸과 선언형 런타임 중 **하나를 골라 같은 서버가 서빙**한다. 전환은 페이지 토글이 아니라 로컬 프로파일 파일(`.qs-ui-mode`, gitignored)을 바꾸는 방식이다.

```sh
just ui                    # 현재 모드와 빌드 준비 상태
just use legacy            # 기존 Lit 워크벤치
just use declarative       # Zag + Replicant 런타임
just dev                   # 선택한 모드를 빌드한 뒤 같은 서버로 실행
```

`just dev`는 선택한 빌드만 만든다. 이미 실행 중인 서버에는 반영되지 않으므로 재시작한다. DSH 행도 시작할 때 같은 파일을 읽으므로 행을 재시작하면 적용된다. `QS_UI_MODE=legacy|declarative|headless` 환경 변수가 파일보다 우선한다.

`declarative`의 `/`는 제품 셸과 `/js/*`, `/ui-base.css`, `/workbench.css`를 서빙한다. Lab은 개발 실행 또는 `labDir`를 명시한 조합에서만 `/?surface=lab`과 `/lab/*`를 사용한다. `npm run build:workbench`로 제품만 빌드할 수 있으며 배포물에는 Lab을 넣지 않는다. 기본 호스팅 값은 여전히 `legacy`이고, `headless`는 UI 자산을 빌드하거나 제공하지 않는다.

기본 표면은 **데이터에 연결된 워크벤치**다. 실제 QS 서버의 space를 읽어 Explorer 트리를 그리고, 페이지를 열어 편집·저장하며, URL과 레이아웃을 복원한다. 기존 P1 lab은 `?surface=lab`로 남아 있다. lab에서는 uncontrolled Workspace Disclosure와 controlled Disclosure, light/dark 및 compact/comfortable, `qsRuntimeLab` EDN 진입점을 그대로 사용할 수 있다.

개발 빌드의 shadow-cljs 브라우저 REPL에서:

```clojure
(require '[qs.ui.browser :as qs])
(qs/create! {:id :demo/explorer :type :zag/collapsible :props {:defaultOpen true}})
;; 첫 DOM 커밋 후
(qs/inspect :demo/explorer)
(qs/dispatch! [:disclosure/close :demo/explorer]) ;; :dispatched, 아직 완료가 아님
;; 관측 뒤 :disclosure/open false 및 :presentation/visible false 확인
(qs/inspect :demo/explorer)
(qs/dispose! :demo/explorer)
```

동일 표면을 브라우저 콘솔에서 실행할 수도 있다. `qsRuntimeLab`은 이 검토용 앱에서만 제공하는 이름이며, 문자열 EDN을 주고받는다. 임의 코드 실행·라이브 머신·DOM 핸들을 공개하지 않는다.

```js
qsRuntimeLab.inspect(":widget/explorer-disclosure")
qsRuntimeLab.dispatch("[:cmd/lab-close-disclosure {}]")
qsRuntimeLab.viewTree()
```

## 이번 범위

- 9개 시드 레지스트리 조립과 참조 검증, 안전한 문맥 조건, 선언형 기여 및 Command→Operation→Effect 경로.
- Collapsible의 실제 Zag 동작, 폐기·재장착, controlled/uncontrolled 상태 소유권. 나머지 시드 컴포넌트 타입은 설계 데이터이지 실행 가능 목록이 아니다.
- 타입 있는 토큰 해석, 별칭·간격 파생과 색상쌍 검사, scoped 슬롯 레시피 CSS. 외부 테마·디자인 시스템의 코드는 가져오지 않는다.
- 아이콘은 레거시와 같은 `lucide` 패키지를 쓰고, [qs.ui.icons](../../plugins/ui/src/qs/ui/icons.cljs)가 순수 Hiccup SVG로 변환한다.
- 기존 QS API를 소비하는 데이터 워크벤치: space 전환, Explorer tree, 페이지 열기/편집/저장, dirty guard, URL history, native resizer, 패널 탭, command palette, layout 복원.
- 모바일: `workbench.devices.mobile`을 소비하는 edge drawer와 swipe open/close. 상세는 [mobile](mobile.md).
- 아직 없는 것: CodeMirror, 재귀 EditorGroupLayout, Zag Splitter/Tabs/Dialog/Combobox, context menu/keybinding, `file:*` form, Objects overlay, 원격 플러그인 로딩·SCI·Tauri.

현재 마일스톤과 미룬 항목은 [milestones](milestones.md)에, 모바일 구성·swipe는 [mobile](mobile.md)에 정리했다. 다음으로 [아키텍처와 명명](architecture.md), [UX 하위 추상화](ux-components.md), [자동 테스트 및 사람 검토 항목](verification.md)을 참고한다.
