---
author: deepseek
---
# Drafting: 경로 해석기 (resolver)

> 상태: 초안. SilverBullet의 `Library` 같은 특수 경로 해석을 space별로 선언하는 방식.

## 지금의 동작

현재 `/spaces/<name>/<path>`는 파일 경로와 1:1이다. 디렉토리는 404(또는 이후 index 규칙), 확장자는 마크다운만 페이지로 취급한다.

## 해석기가 필요한 이유

- `+`(inbox), `x`(archive), `calendar`(일지), `effort`, `atlas` 같은 **ACE 구조**는 단순 디렉토리 이상의 의미를 갖는다.
- `Library`처럼 **읽기 전용**이거나 생성되는 경로가 있다.
- 날짜 기반 페이지(`/calendar/2026-12-06`)처럼 **계산되는** 이름이 있다.
- 플러그인이 제공하는 가상 페이지(대시보드, 쿼리 결과)가 있다.

## 스키마 (초안)

```clojure
{:version 1
 :spaces
 [{:name "monospace"
   :path "monospace"
   :kind "space"
   :resolvers
   [{:prefix "/"        :kind :files}
    {:prefix "/+"       :kind :inbox}
    {:prefix "/x"       :kind :archive}
    {:prefix "/atlas"   :kind :files}
    {:prefix "/calendar" :kind :journal :params {:format "yyyy-MM-dd"}}
    {:prefix "/effort"  :kind :files}
    {:prefix "/Library" :kind :mount :params {:read-only true}}]}]}
```

- `:resolvers`는 **순서 있는 벡터**다. URL 경로와 가장 길게 일치하는 prefix를 먼저 시도하고, 처리하지 않으면 다음으로 넘어간다.
- `:kind`는 해석기 종류. 구현은 플러그인이 등록한다(내장 `files`는 코어).
- `:params`는 해석기별 옵션(읽기 전용, 날짜 포맷 등).

## 반환 계약 (초안)

```clojure
;; 페이지
{:kind :page :path "adr.md" :frontmatter {...} :body "..."}

;; 목록
{:kind :listing :items [{:name "+/2026-12-06.md" :title "..."} ...]}

;; 리다이렉트
{:kind :redirect :to "/spaces/monospace/atlas/index.md"}

;; 처리 안 함 → 다음 해석기
nil
```

- 해석기는 **space 루트 밖으로 나갈 수 없다**. `mount`/`provider`만 명시적으로 예외.
- URL 인코딩·`..` 차단은 현재처럼 공통 경로 검사에서 처리한다.
- 순환 리다이렉트 금지(깊이 제한).

## 해석기 구현 위치

| 해석기 | 제공 | 비고 |
| --- | --- | --- |
| `:files` | 코어(T0) | 기본 |
| `:inbox`, `:archive` | T1 `@qs/ace`(가칭) | 디렉토리 + 목록 뷰 |
| `:journal` | T1 `@qs/calendar` | 날짜 계산 |
| `:mount` | T2 | 읽기 전용 외부 경로 |
| `:query` | T2 | 로그/인덱스 쿼리 결과 |

플러그인은 `plugin.edn`의 `:contributes`에 해석기를 선언한다.

```clojure
:contributes {:resolvers [{:kind :journal :title "Journal" :command [:command :journal/open {}]}]}
```

## API

- `GET /spaces/:name/<resolved>` — 해석기를 거친 결과 렌더
- `GET /api/spaces/:name/pages` — 물리 페이지 목록(해석기 결과는 별도 엔드포인트로)
- `GET /api/spaces/:name/resolve?path=...` — 해석 결과를 JSON으로(디버깅용)
- qs 내부: `qs.spaces/resolve` (CLJS)

## 열린 질문

- prefix 일치 규칙(가장 긴 prefix 우선 vs 선언 순서 우선). 초안은 "선언 순서 + longest prefix" 혼합.
- 물리 페이지와 가상 페이지의 목록 통합(`:listing` vs `/pages`).
- 읽기 전용·권한 모델.
- 캐시/무효화(날짜 기반 페이지).
- ACE 구조를 기본값으로 삼을지, space마다 선택할지.
