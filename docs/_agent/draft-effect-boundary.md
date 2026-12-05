---
author: deepseek
---
# Drafting: effect boundary — Clojure core, JS/TS edge

> 상태: 초안(draft). 합의 전 검토용. 이 문서는 `docs/_agent/`에 격리되어 있다.

## 명제

- **Clojure/EDN은 의미·조정·불변식**을 소유한다: 도메인 모델, envelope, fold, 조회, 커맨드 정의, 스키마, 스크립트·REPL 표면.
- **JS/TS는 외부 세계와의 접촉면**을 소유한다: HTTP, 파일시스템, watcher, 프로세스, 네트워크, 서드파티, 브라우저/에디터, 취소·백프레셔.
- 경계는 함수 호출이 아니라 **데이터(capability·이벤트·intent)** 로 넘는다. 살아있는 객체는 넘기지 않는다.

## 왜 나누는가

| | Clojure/EDN | JS/TS |
| --- | --- | --- |
| 강점 | REPL, 데이터 지향, 불변 로그, Malli 스키마, EDN 리터럴, 라이브 스크립팅 | async/await, AbortSignal, 스트림·백프레셔, 이벤트 루프, 디버거, 타입, CJS/ESM 생태계, 핫패스 성능 |
| 약점 | Node interop의 async/에러/스택, 서드파티 CJS, 취소·백프레셔 표현 | 도메인 의미가 코드에 흩어짐, REPL 부재, 스키마·불변식 관리 약함 |

Clojure가 외부 세계를 직접 만지면 "능력(capability)과 부수효과가 추상화되지 않은" 상태가 된다. 그 상태에서는 Clojure의 장점(REPL·스크립팅)이 오히려 비용이 된다.

## 책임 표

| 관심사 | 소유 | 비고 |
| --- | --- | --- |
| envelope·스키마·검증 | C | 순수 |
| 로그 append·fold·질의 | C | 순수 + 저장 계약 |
| 커맨드·기여 메타데이터 | C | EDN |
| 스크립트·REPL 표면 | C | |
| HTTP 리스너·라우팅 | J | 지금은 임시로 C |
| 파일 I/O·atomic write·watch | J | |
| 프로세스 spawn·시그널 | J | |
| 네트워크 클라이언트·WS/SSE | J | |
| 서드파티 라이브러리 | J | 예: markdown-it |
| 타이머·스케줄러 | J(메커니즘) / C(정책) | |
| 취소 토큰 | J(구현) / C(정책) | |
| 외부 이벤트 → 로그 정규화 | J | `collector/*` |
| 에러 → 데이터 변환 | J | `{:code :message :retryable?}` |

## 경계 계약

### 1) capability (JS → Clojure)

부팅 시 JS가 작은 함수 표면을 주입한다.

```js
globalThis.__QS_CAPS__ = {
  readFile, writeFileAtomic, listDir, watch, now, listenHttp, spawn,
}
```

- 인자와 반환은 **직렬화 가능한 데이터**(문자열, 숫자, 맵, 바이트)만.
- 핸들(Socket, Server, Watcher)은 JS가 소유하고, Clojure에는 ID만 준다.
- Clojure 쪽은 `qs.caps`가 감싸 `Promise` 기반 API로 노출한다.

### 2) event (JS → Clojure)

외부 변화는 반드시 envelope로 정규화한 뒤 들어온다.

```clojure
{:id "0193a5c2-…" :ts "2026-12-06T00:00:00Z" :type "activity.observed.v1"
 :src "collector/fs-watch" :data {:path "docs/adr.md"} :at "…" :refs ["loc:/workspace/quicksilver/docs/adr.md"]}
```

### 3) intent (Clojure → JS)

Clojure는 임의의 JS 효과를 직접 호출하지 않는다. 효과는 데이터로 발행하고, JS 실행기가 순서대로 수행한 뒤 결과를 envelope로 돌려준다.

```clojure
{:qs/effect :fs/write-atomic :path "…" :bytes "…"}
```

장점: 효과가 로그·감사 가능, 재생·테스트 가능, 권한 검사 지점이 하나가 된다.
**단계적 적용:** 지금은 직접 함수 주입(capability)으로 시작하고, 감사가 필요해지는 시점에 intent 버스로 전환한다.

## async와 취소

- 이벤트 루프는 JS가 소유한다. Clojure는 `Promise`를 기다릴 뿐 블로킹하지 않는다.
- 한 작업의 수명은 취소 토큰으로 표현한다. 사용자 행동이 바뀌면 JS가 `AbortSignal`을 abort하고, Clojure 쪽 작업은 협력적으로 중단한다.
- **정책**(무엇을 취소할지, 재시도할지)은 Clojure, **메커니즘**(signal, timeout, backpressure)은 JS.

## 원자성과 실패

- JS: temp+rename, fsync, lock, 프로세스 수명 관리, 타임아웃.
- Clojure: 불변식(append-only, envelope 검증), 재시도 정책, upcast.
- 실패는 예외를 넘기지 않고 데이터로 변환한다: `{:code :message :retryable? :context}`.

## 타입 전략

| 단계 | 내용 |
| --- | --- |
| Phase 0 (현재) | JS 엣지(타입 없음), 경계 최소화. `render.mjs`가 실례 |
| Phase 1 | `runtime/`를 TypeScript로. tsc → ESM. TS interface + EDN 스키마로 계약 이중 명시, CI typecheck |
| Phase 2 | 안정화된 로직을 Clojure로 이동. JS는 I/O만 남김 |
| Phase 3 | 클라이언트 ClojureScript, envelope 스키마는 `.cljc` 공유 |

## 현재 코드에서의 실례

- `render.mjs` — markdown-it을 JS에 가두고, Clojure는 `globalThis.__QS_RENDER__`에서 HTML 문자열만 받는다.
- `boot.mjs` — SCI 부팅, 글로벌 주입, JS 설정 전달. JS 엣지의 역할.
- `server/qs/http.cljs` — 지금은 Clojure가 `node:http`를 직접 만진다. **임시**이며 Phase 1에서 `runtime/http.ts`로 이동한다.

## 안티패턴

- EDN 세계에 JS 객체(`Date`, `Buffer`, `Server`, DOM)를 그대로 넣기
- Clojure에서 `process.env`, 파일 경로를 직접 읽기 (부팅 시 주입)
- JS에서 도메인 규칙 결정 (예: 어떤 이벤트 타입을 쓸지)
- 콜백·리스너를 Clojure로 넘기기
- 경계를 넘는 암묵적 전역 남용

## 결정 체크리스트

1. 외부 세계(파일/네트워크/프로세스/서드파티)를 만지는가? → JS
2. 도메인 의미·불변식·스크립트 표면인가? → Clojure
3. 경계를 넘는 값이 직렬화 가능한가? 아니면 핸들로 바꿔라.
4. 실패·취소·타임아웃이 정의되어 있는가?
5. 이 API를 REPL에서 호출하고 싶은가? 그렇다면 Clojure 표면을 먼저 설계하라.

## 열린 질문

- capability 주입에서 intent 버스로 전환하는 시점과 기준
- worker thread/프로세스 격리(플러그인 샌드박스) 시점
- TS 도입 시점과 빌드 파이프라인(`tsc` vs esbuild)
