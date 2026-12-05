---
author: deepseek
---

> 업데이트(2026-12-06): 렌더러는 `:containers`(해석됨)와 `:views`(activation)를 받아 레이아웃 모드만 렌더한다.
# Drafting: 클라이언트 선언 방식 — SCI vs 서버 EDN → JS 레지스트리

> 상태: 초안. 열린 질문에 대한 설명과 권고. **DOM + daisyUI/Tailwind/Radix**는 확정.

## 문제

quicksilver의 UI는 "EDN/Clojure로 선언"하고 싶다. 그런데 브라우저는 JS만 실행한다. 선언을 Clojure로 한다는 말이 정확히 무엇을 뜻하는지 두 후보로 나눠 본다.

## 후보 A — 브라우저에서 Clojure 실행 (SCI/scittle)

**동작:** 클라이언트 번들에 SCI(작은 Clojure 인터프리터)와 Clojure 소스를 넣고, 브라우저에서 평가한다. Clojure 코드가 React 컴포넌트를 만들거나 JS 어댑터를 호출한다.

**장점**
- 언어 하나로 선언·로직·스크립트를 작성.
- 앱 안에서 코드를 고치고 즉시 반영하는 라이브 코딩(REPL)에 가깝다.
- 사용자 스크립트 기능과 같은 실행 모델을 공유.

**단점**
- SCI 런타임과 Clojure 소스를 번들에 포함해야 한다(수백 KB + 초기 평가 비용).
- React 훅 규칙과 평가 경계가 어긋난다. 컴포넌트 함수가 재평가되면 정체성이 바뀌고, 훅은 렌더 중에만 호출되어야 한다. SCI로 만든 컴포넌트는 안정적인 렌더 트리에 넣기 어렵다.
- CodeMirror 6·Radix 같은 JS API는 결국 JS 래퍼가 필요하다. "Clojure로 다 한다"가 성립하지 않는다.
- 디버깅·소스맵·HMR·정적 검사가 약하다.
- DSH 클라이언트 모듈은 JS 번들 규약을 따른다. SCI 런타임을 넣는 순간 번들·HMR 경로가 특수해진다.

**결론:** 지금 단계의 기본값으로는 부적합. 단, "스크립트 콘솔" 같은 특수 surface에서 나중에 검토할 수 있다.

## 후보 B — 서버 EDN 선언 → 클라이언트 JS 레지스트리 (권고)

**동작**
1. Clojure(서버 또는 빌드 타임)가 EDN 선언을 만든다. 화면 구조, 뷰, props, 커맨드 참조, 의미 토큰.
2. 클라이언트는 `:view` 키워드를 React 컴포넌트 레지스트리에 매핑해 그린다.
3. 상호작용은 `[:command id args]` EDN으로 발행되고, 코어/서버가 실행한다.
4. 상태는 이벤트(`activity.observed.v1` 등)로 돌아온다.

**장점**
- Clojure는 데이터·의미·커맨드 정의에서 강점을 발휘하고, 클라이언트는 React 생태계(CM6, Radix, daisyUI)를 그대로 쓴다.
- 선언이 EDN이므로 스키마 검증(Malli)·테스트·서버 로직과 공유가 쉽다.
- SCI가 필요 없어 번들이 작고 HMR·디버깅이 정상 동작한다.
- 플러그인이 선언을 기여하기 쉽다(`:contributes`에 EDN).

**단점**
- 선언과 렌더가 분리되므로 스키마와 어댑터 레지스트리가 필요하다.
- 선언을 서버에서 매번 받으면 왕복 비용. 정적 셸은 빌드 타임 EDN, 동적 패널만 서버 EDN으로 나눈다.
- 클라이언트에서 임의의 Clojure를 실행할 수 없다(그건 서버 SCI가 담당).

**결론:** B 채택. 선언 출처는 두 가지를 같은 스키마로 다룬다.
- **build-time EDN**: 셸·기본 레이아웃. 클라이언트 번들에 포함.
- **server EDN**: 동적 패널·데이터 기반 뷰. API/SSE로 전달.

## 구체적 그림

```clojure
;; 서버 또는 빌드 타임 EDN
{:command [:command :navigation/open-page {:space "docs" :path "adr.md"}]
 :view :workbench/region
 :props {:region :main
         :views [{:view :texteditor
                  :props {:space "docs" :path "adr.md"}}]}}
```

```js
// 클라이언트 레지스트리 (JS)
registry.set('workbench/region', RegionAdapter)
registry.set('texteditor', TextEditorAdapter)   // CodeMirror 6
registry.set('button', ButtonAdapter)           // Radix + daisyUI
```

- 모르는 `:view`는 placeholder + 경고로 렌더한다(플러그인 미설치 시 앱이 죽지 않게).
- 커맨드 실행: 클라이언트 → `POST /api/commands` 또는 코어 버스 → 결과 이벤트. (초기엔 동기 로컬 커맨드부터)

## 스택 (확정)

- **DOM**. 캔버스/WebGL은 필요해질 때 별도 surface로 검토.
- **daisyUI 5 + Tailwind 4**가 구체값(테마 변수·스케일)을 소유.
- **Radix UI**를 헤드리스 1차 선택. Ark UI/Zag는 상태머신이 필요해질 때 어댑터 교체로 도입 가능.

## CodeMirror 6의 위치

- 클라이언트 JS의 `TextEditor` 어댑터. Clojure 런타임 아님.
- 서버 역할은 페이지 읽기/쓰기(Clojure)이고, 에디터는 렌더링·입력만 담당.
- 편집 결과는 커맨드로 발행: `[:command :editor/save {:space … :path … :text …}]`.
- 커서/선택/스크롤 좌표는 서버로 보내지 않는다(로컬 상태).

## 패키징 (초안)

- 클라이언트 코드는 시각 플러그인의 클라이언트 하프로 번들한다(예: T1 `@qs/texteditor`).
- qs 코어 클라이언트는 셸·커맨드 버스·레지스트리·토큰만 가진다.
- 클라이언트 번들 빌더는 추후 결정(esbuild 우선 후보, Vite 대안).

## 열린 질문

- EDN 선언 API의 전송 방식(HTTP 폴링 vs SSE)과 캐시.
- 선언 스키마(Malli) 위치: 서버 검증 + 클라이언트 런타임 검증 중 어디까지.
- 클라이언트 로컬 상태(패널 열림 등)와 서버 상태의 경계.
- 브라우저 SCI는 "스크립트 콘솔" 이후 과제로 보류.
