# ADR-0003 | 2026-12-20 | store 브릭과 단일 Datalevin 스키마

- **상태:** `Active`
- **관련 TX:** [TX-011](../tx/2026-12.md)
- **관련 설계:** [4계층 구조와 호스트 경계](../architecture.md#4계층-구조와-호스트-경계), [이중 시간축 및 Log 계약](../contracts.md#2-이중-시간축-bitemporal-및-log-계약)

## 맥락

M1에서는 순수 `.cljc` 도메인 계약을 유지한 채 영속 저장소가 필요하다. `components/log`는 JVM과 JS에서 공유하고 Malli·형식화만 의존하므로, Datalevin과 LMDB를 이 컴포넌트 안에 들이면 정적 린트 넘어 런타임 클래스패스와 호스트 경계까지 JVM 전용 구현에 묶인다. 동시에 불변 사건 원장(`:log/*`)과 수시로 편집하는 일일 상태(`:day/*`)를 같은 Datalevin DB에서 다뤄야 하며, `:db.unique/identity`의 기본 upsert는 로그 멱등 스킵 요구와 충돌한다.

## 결정

### 1. 저장소를 JVM 전용 `components/store` 브릭으로 분리한다

`components/store`는 `.clj`만 사용하고 `quicksilver.log.api`를 통해서만 `components/log`를 참조한다. Datalevin·LMDB·파일 입출력은 이 브릭 안에 가둔다. 로그의 정규화·정렬·EDN 중간 표현·렌더링은 `components/log`의 공개 API에 남겨 두고, 저장소는 결과를 저장·복원하는 일에 집중한다. Datalevin이 `with-transaction`을 라이브러리 매크로로 재수출하므로, clj-kondo가 트랜잭션 연결과 본문 바인딩을 해석하도록 `.clj-kondo/config.edn`에 `:lint-as` 매크로 매핑만 추가한다. 어떤 린트 규칙도 끄지 않는다.

### 2. 단일 Datalevin DB에 불변 원장과 가변 실체를 공존시킨다

`:log/*` 속성은 추가만 하고 기존 값을 갱신하지 않는다. `:day/*`는 `:day/key`를 유일 키로 upsert하며, `:day/focus`가 `nil`이거나 공백이면 `:day/focus`만 retract한다. Datalevin은 트랜잭션 데이터에 `nil` 값을 허용하지 않으므로 철회는 `[:db/retract ...]` 데이텀으로 표현한다. 철회·갱신은 `:day/updated-at`과 `:day/tz`를 남기되 `:log/*` 타임라인에는 아무 기록도 추가하지 않는다.

### 3. 로그 멱등 스킵은 트랜잭션 안에서 직접 판정한다

`:log/id`의 `:db.unique/identity`는 upsert를 기본 동작으로 삼으므로 그대로 쓰면 재적재가 원문과 `:log/sys-at`을 덮어쓴다. `append-logs!`와 `import-edn!`은 `d/with-transaction` 안에서 기존 `:log/id` 존재 여부와 같은 배치의 중복 ID를 먼저 확인하고, 새 ID만 트랜잭션으로 기록한다. 그 결과가 `{:inserted N :skipped M :entries [...]}`이며, skip된 로그의 원본 값은 그대로 남는다.

### 4. 백업은 버전 1 EDN으로 보정 없이 왕복한다

`export-all->edn!`은 `{:version 1 :exported-at <inst> :logs [...] :days [...]}`를 순수 EDN으로 쓴다. 로그는 `:log/at`, `:log/sys-at`, `:log/tz`, `:log/day`, `:log/id`, `:log/kind`, `:log/body`, `:log/tags`, `:log/props`를 포함한다. `import-edn!`은 `quicksilver.log.api/normalize-entry`를 `:preserve-sys-at? true`로 호출해 기존 적재 시각을 보존하고, 로그는 같은 스킵 규칙으로 멱등 적재하며 `:day/*`는 복원한다. 결과는 `{:ok true :data {:logs {:inserted N :skipped M} :days {:restored K}} :meta {:tx-id ...}}`다. 평문 일일 마크다운 내보내기는 같은 뷰를 사용하고, `:day/focus`가 있으면 `## Focus` 섹션을 덧붙인다.

### 5. JDK 21+ LMDB 접근을 실행 alias에 선언한다

Datalevin 1.2.13은 LMDB mmap 사용 시 JDK 21+에서 `java.nio`와 `sun.nio.ch`를 열어야 한다. 루트 `deps.edn`의 `:dev`, `:test`, `:poly` alias에 `--add-opens=java.base/java.nio=ALL-UNNAMED`, `--add-opens=java.base/sun.nio.ch=ALL-UNNAMED`를 선언해 `just repl`과 `just check`가 같은 JVM 옵션을 상속하도록 한다. `components/log`와 `components/store`의 프로덕션 `deps.edn`에는 별도 외부 의존성을 늘리지 않는다.

## 영향과 검증 범위

- `:log/*`의 불변성은 애플리케이션 경로에서 지켜지며, Datalevin의 물리 저장소 차원의 불변 트리거를 추가하지 않는다. 로그 스킵과 복원은 `components/store` API를 통해 수행해야 한다.
- `:log/props`는 EDN으로 왕복 가능한 값만 백업에 담는다. 비EDN 값은 Datalevin에 저장되더라도 백업 EDN에서 판독할 수 없다.
- 검증 범위는 JVM 테스트로 한정한다. 같은 날짜의 이중 시간대 뷰, 원본 `:log/sys-at` 보존, 빈 DB로의 100% 무손실 복원, 2회차 멱등 스킵, `get-day-view`·`query-logs`·`inspect-props`·마크다운/EDN 내보내기를 확인한다. HTTP 서버·Integrant·외부 배포는 이 결정에 포함하지 않는다.
