---
author: deepseek
---
# Drafting: 플러그인 티어, 에디터 위치, 경로 해석

> 상태: 초안. 세 결정(티어·에디터 위치·경로 해석)을 한 문서에서 다룬다.
>
> **확정:** 에디터 기능 플러그인은 T1. 패키지 이름은 [naming draft](draft-naming.md)의 제안(`@qs/texteditor`)을 따른다. 의존성은 [dependency draft](draft-plugin-dependencies.md), 해석기 스키마는 [resolver draft](draft-resolvers.md) 참조.

## 1. 플러그인 티어

DSH에서 번들은 다른 패키지의 행(row)을 마운트할 수 없다. 따라서 "미리 활성화"는 **프로필의 직접 의존성 + 활성화 상태**로 표현한다.

| 티어 | 이름 | 예 | 배포 | 활성화 | 설치 |
| --- | --- | --- | --- | --- | --- |
| T0 | builtin | 커맨드 버스, spaces API, 스토리지 | qs 패키지 내부 행 | 항상 | qs 설치 |
| T1 | builtin pre-activated | `qs-editor`, `qs-workbench` | qs 저장소의 별도 번들 | 기본 켜짐, 끌 수 있음 | qs 설치 시 "권장 세트"로 프로필에 추가 |
| T2 | official optional | `qs-tasks`, `qs-calendar` | 공식 레지스트리 | 기본 꺼짐 | 레지스트리에서 사용자 설치 |
| T3 | official latent | 실험/특수 배포 | 공식이지만 기본 레지스트리에 미노출 | URL/플래그로만 | 명시 설치 |
| T4 | community / personal | 개인 배포 플러그인 | npm/GitHub tag (`github:user/repo#tag&path:/…`) | 사용자 설치 | 레지스트리/수동 |

- 공식 레지스트리 항목에는 `tier`, `visibility`(`listed`/`hidden`), `recommended` 플래그를 둔다.
- T1은 `install_bundle` + `setBundleEnabled`로 프로필에 직접 추가한다(권장 세트 설치 커맨드).
- qs는 설치·활성화를 `ctx.pluginManager`에 위임한다. 프로필 패치를 직접 고치지 않는다.

## 2. CodeMirror 6의 위치

- **클라이언트 JS.** 브라우저에서만 동작하며 Clojure(nbb)나 서버에서 실행되지 않는다.
- **`server/qs`가 아니라 `plugins/qs-editor`** (T1 시각 플러그인)이 소유한다. qs 코어 클라이언트는 셸·커맨드 버스·surface 등록·테마 토큰만 가진다.
- 서버의 역할은 페이지 읽기/쓰기(Clojure, 이후 push/fold)이고, 에디터는 렌더링만 한다.
- 단계적 경로: 초기 MVP는 코어 클라이언트 하프에 최소 에디터를 두고, 기능이 굳으면 `plugins/qs-editor`로 추출한다. (코어를 "슴슴"하게 유지한다는 원칙과 타협하지 않도록 추출 일정을 정한다.)

### 편집기 경계

```
[EDN 선언: 화면/버퍼/커맨드]  →  [JS 어댑터: CM6 EditorView]
                                  ↓ 커맨드(EDN)
[Clojure 서버: 페이지 읽기/쓰기, 이후 로그]  ←  [커맨드 버스]
```

- 버퍼 내용은 CM6 어댑터가 소유하고, 저장은 `[:command :editor/save {:space … :path … :text …}]`로 발행한다.
- 커서/선택/스크롤 같은 좌표는 서버로 보내지 않는다. 저장 시에만 판본·해시를 기록한다.
- 마크다운 파싱은 CM6의 `@codemirror/lang-markdown`(Lezer)을 쓴다.

## 3. 경로 해석기 (SilverBullet의 `Library`)

SilverBullet은 일부 경로를 특별 취급한다(예: `Library`). quicksilver도 space별 경로 해석기를 선언적으로 둔다.

```clojure
;; spaces.edn (확장안)
{:version 1
 :spaces
 [{:name "monospace"
   :path "monospace"
   :kind "space"
   :resolvers
   {"/"     {:kind :files}
    "+"     {:kind :inbox}
    "x"     {:kind :archive}
    "atlas" {:kind :files}
    "calendar" {:kind :journal}
    "effort" {:kind :files}}}]}
```

- 해석기 인터페이스(초안): `resolve(space, name) → {:kind :page|:listing|:virtual :path …}`.
- 내장 해석기는 T0/T1 플러그인이 제공하고, space는 EDN으로 선택한다. 코어에 하드코딩하지 않는다.
- ACE 구조(`+` inbox, `atlas`, `calendar`, `effort`, `x` archive)는 monospace space의 실제 레이아웃이며, 해석기 실험대다.
- URL·페이지 이름 규칙, 읽기 전용 마운트, 원격 Provider(TERM-027/028)는 미정.

## 4. 마크다운 우선

`arch.md`의 저장 모델(envelope, tier, fold)은 이상이며, 초기 구현은 **마크다운 파일 + 파일시스템**이 실물이다. 이벤트 로그는 페이지 쓰기 경로가 안정된 뒤 도입한다.

## 결정 요청

1. `plugins/qs-editor`를 T1로 확정할지, MVP 동안 코어 클라이언트에 둘지.
2. 헤드리스 라이브러리 1차 선택(Radix UI vs Ark UI vs React Aria).
3. 해석기 스키마(`:resolvers` in `spaces.edn`)와 내장 해석기 목록.
4. T1 "권장 세트" 설치 UX(설치 시 자동 vs 첫 실행 온보딩).
