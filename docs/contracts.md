# Quicksilver Core Contracts (M0–M3)

본 문서는 커스텀 경로 AST 파서나 메타 레지스트리 코드를 조기에 도입하지 않고, Quicksilver의 공간 경계·시간 모델·데이터 계약·HTTP 응답 규약을 단일 정본으로 고정하기 위한 규약서다.

---

## 1. 시스템 공간과 사용자 공간 분리

모든 연산은 파일 은유(`read`/`write`)에 억지로 구겨 넣지 않고 **순수 조회(`:query`)**와 **상태 전이(`:command`)**로 분리하며, 시스템 커널 영역과 사용자 자유 영역의 경로를 명시적으로 격리한다.

### 1.1 시스템 공간 (커널·서비스)
| 경로 프리픽스 | 성격 | HTTP 메서드 | 설명 |
|---|---|---|---|
| `/q/*` | `:query` | `GET` | 부수효과 없는 순수 조회 (멱등) |
| `/cmd/*` | `:command` | `POST` | 상태 전이 명령 (트랜잭션 발생) |
| `/sys/*` | 관측·진단 | `GET` | 헬스체크, 백업 상태, 내부 진단 (`/sys/health`) |
| `/cal/*` | 예약 어댑터 | - | M4 캘린더 브리지 예약 공간 |
| `/mcp` | 예약 어댑터 | - | M5 에이전트 MCP 엔드포인트 예약 공간 |

### 1.2 사용자 공간 (`/home/user/*`)
- 노트, 프로젝트, 작업대, 아카이브처럼 형태와 분류가 계속 진화할 사용자 생성 자산은 `/notes/` 같은 고정 도메인 이름으로 묶지 않고 `/home/user/*` 아래로 격리한다. M0–M3에서는 이 경계를 고정하고, 사용자 자산의 경로 제공은 M5에서 활성화한다.
- **단일 사용자 고정 상수 규율:** M0–M3에서는 `DEFAULT_USER = "user"`만 사용한다. 다중 사용자 테이블, 소유자 ACL, 테넌트 분기를 도입하지 않으며, 다른 사용자 경로는 이 계약에 포함하지 않는다.

---

## 2. 이중 시간축 (Bitemporal) 및 Log 계약

과거 기록의 소급 입력, 기존 아카이브 마이그레이션, 오프라인 지연 동기화를 예외 처리가 아닌 **동일한 기본 연산**으로 수용하기 위해 모든 로그는 두 개의 1급 시간축을 가진다. `:log/*`는 불변 사건 원장이며, `:entry`와 `:checkpoint`만 기록한다. 수시로 편집하는 일일 상태(예: `:day/focus`)는 M1에서 가변 실체로 분리한다.

### 2.1 시간 속성 규약

`:log/at`과 `:log/sys-at`은 모두 UTC 기준 절대 시점(`Instant`)으로 보존한다. 정규화 후에는 호스트 기본 `Date`(JVM의 `java.util.Date`, JS의 `Date`)로 표현하며, EDN에서는 `#inst`로 직렬화한다.

- **`:log/at` (Valid Time — 사건 발생 시각):** 사건이 발생한 시각이다. 실시간 기록 시 생략하면 정규화에 사용한 현재 시각으로 채우고, 소급 기록(`--at`)·오프라인 스풀·과거 마이그레이션 시에는 사건 당시 시각을 명시한다.
- **`:log/sys-at` (System Time — 시스템 적재 시각):** Quicksilver가 레코드를 입력·적재하는 시각이다. 일반 쓰기에서는 입력값 대신 서버의 현재 시각을 사용한다. EDN 백업 복원 시에는 기존 적재 시각을 명시적 복원 옵션으로만 보존할 수 있다.
- **`:log/tz` (기록 시간대):** 기록자의 몸체가 있던 곳의 IANA 타임존 ID(예: `"Asia/Seoul"`, `"Europe/Berlin"`)다. 선택 입력이지만 정규화된 로그에는 1급 속성으로 보존한다. 입력의 `:log/tz` → 옵션의 `:zone-id` → `"Asia/Seoul"` 순으로 결정하고, 홈서버의 시간대를 사용하지 않는다.
- **`:log/day` (`"YYYY-MM-DD"`):** 반드시 `:log/at`을 확정된 `:log/tz`로 해석한 날짜다. 현지 시각(`HH:mm`)도 같은 시간대로 산출한다. 예를 들어 `2026-12-19T21:00:00Z` 사건은 `"Asia/Seoul"`에서 `"2026-12-20"`, `"Europe/Berlin"`에서 `"2026-12-19"`에 속한다. 2024년 5월 1일 사건을 2026년 12월 19일에 소급 입력해도 사건 날짜는 `"2024-05-01"`이다.
- **타임라인 정렬:** `:log/at` → `:log/sys-at` 순으로 오름차순 정렬하고, 두 시각이 모두 같을 때만 `(str (:log/id e))`를 비교한다. 오프라인 UUIDv7의 생성 시각은 서버 적재 시각과 다를 수 있으므로 ID 사전순으로 사건의 순서를 추론하지 않는다.

### 2.2 Malli 도메인 스키마 (`components/log`)

```clojure
(def LogKind [:enum :entry :checkpoint])

(def LogEntryInput
  [:map
   [:log/id     {:optional true} :uuid]                     ;; UUIDv7(실시간·오프라인) 또는 UUIDv5(마이그레이션)
   [:log/at     {:optional true} inst?]                     ;; 사건 발생 시각 (Valid Time, 미지정 시 now)
   [:log/sys-at {:optional true} inst?]                     ;; 서버 적재 시각 (System Time, 복원 시 보존)
   [:log/tz     {:optional true} [:string {:min 1}]]        ;; 정규화 시 IANA 타임존 ID 검증
   [:log/day    {:optional true} [:re #"^\d{4}-\d{2}-\d{2}$"]]
   [:log/kind   {:optional true :default :entry} LogKind]
   [:log/body   [:and :string [:fn (complement clojure.string/blank?)]]]
   [:log/tags   {:optional true} [:set :keyword]]
   [:log/props  {:optional true} [:map-of :keyword :any]]]) ;; 하이브리드 자유 확장 맵
```

- `normalize-entry`는 `[input]` 또는 `[input {:now inst :zone-id string :preserve-sys-at? boolean}]`으로 호출한다. 입력을 검증하고, `:now`가 없으면 현재 시각을 사용한다. 일반 쓰기에서 서버는 적재 시각을 `:now`로 제공하고, 이 값이 `:log/sys-at`이 된다. 명시적 복원 옵션 `:preserve-sys-at? true`와 함께 입력에 기존 `:log/sys-at`이 있을 때만 그 값을 보존한다.
- 본문은 빈 문자열이거나 공백만으로 이루어질 수 없다. 유효하지 않은 IANA 타임존이나 확정된 `:log/tz` 기준 사건 날짜와 다른 명시적 `:log/day`를 포함한 잘못된 입력은 `{:ok false :error ...}`로 응답하며, `[:error :code]`는 `:qs/invalid-input`이다.
- 정상 결과는 `{:ok true :data ...}`다. 정규화된 `LogEntry`의 필수 속성은 `:log/id`, `:log/at`, `:log/sys-at`, `:log/tz`, `:log/day`, `:log/kind`, `:log/body`이며, `:log/tags`와 `:log/props`는 선택 속성이다.

### 2.3 멱등 식별자 및 과거 마이그레이션 규칙
- **단일 타입 통일:** `:log/id`는 Datalevin 네이티브 `:db.type/uuid`(16바이트 고정) 및 EDN `#uuid` 리터럴로 통일한다.
- **실시간·오프라인 기록:** RFC 9562 **UUIDv7**을 부여해 생성 시각 기반 키의 삽입 지역성을 활용한다. 오프라인 스풀을 재전송할 때는 처음 부여한 `:log/id`를 재사용한다.
- **과거 아카이브 마이그레이션:** 고정 네임스페이스 `d7d802c6-08a9-4dac-ba4f-07f961bd5c88`에서 원본 출처와 원본 키(또는 내용 해시)를 길이로 구분해 결정론적 **UUIDv5**를 만든다. 이 값을 `:log/id`로 사용해 `POST /cmd/log/batch`의 재실행에서도 동일 기록을 건너뛸 수 있다(`:skipped`). 사람이 읽을 수 있는 원본 출처와 키는 `:log/props`의 `:import/source`, `:import/key`(예: `"obsidian:2024-05-01:a1b2c3"`)에 함께 보존한다.
- **날짜 단위 과거 기록:** 시·분 정보가 없는 옛 기록은 해당 날짜를 `:log/tz` 기준 `00:00:00`으로 해석한 절대 시점으로 `:log/at`을 채운다. 정밀도(`:valid/precision :day`)와 원본 출처(`:import/source :obsidian`)는 별도 정식 컬럼을 늘리지 않고 `:log/props`에 수용한다.

### 2.4 일일 포매터 계약

- `day->view-model`은 타임라인 순서를 따르고 `:entries`와 `:checkpoints`로 나눈 순수 EDN 중간 표현(IR)을 만든다. 항목별 현지 시각(`HH:mm`, 날짜 단위 기록은 `:day`), `:log/tz`, 뷰 기준 시간대와 다른지 여부, 소급 메타데이터와 정렬된 태그를 보존한다. 소급 여부는 항목의 `:log/tz`에서 `:log/at`과 `:log/sys-at`의 날짜가 다른지로 판별한다.
- `render-md`는 IR을 받아 일반 기록을 `- HH:mm 본문`, 날짜 단위 기록을 `- [day] 본문`으로 렌더링한다. 뷰와 시간대가 다른 항목은 현지 시각을 바꾸지 않고 `(<tz>)`를 부기한다. 소급 기록은 같은 `:log/tz`에서 산출한 적재 날짜를 `(recorded YYYY-MM-DD)`로 표시한다.
- `format-day->md`는 두 함수를 합성한다. `components/log`는 위 도메인 규약만 구현하며 DB·HTTP·CLI 등 외부 어댑터는 포함하지 않는다.

---

## 3. 메타 속성 등급 분류 (과잉 설계 방지 기준)

| 속성 | 판정 | 적용 위치 및 채택/보류 근거 |
|---|---|---|
| `:log/kind` 및 연산 종류 | **필수 (용도 한정)** | Log 종류는 `:entry`, `:checkpoint`로, 연산 계약은 `:query`, `:command`로 구분한다. VFS식 `:dir`/`:item` 구분은 쓰지 않는다. |
| `:log/at` / `:log/sys-at` | **필수 (1급 시간축)** | Valid Time과 System Time을 구분한다. 소급 입력·오프라인 지연 동기화·과거 마이그레이션도 두 축을 유지하며, `:log/day`는 `:log/at`에서 산출한다. |
| `:tx-id` / `:etag` | **조건부 권장** | 로그는 append-only + ID 멱등 구조이므로 초기 쓰기 충돌 검사가 불필요. 응답 메타 `:tx-id` 및 `GET /q/*`의 `ETag: "tx-{tx-id}"`만 노출하고, `If-Match` 강제 검증은 가변 리소스 도입 시 활성화 |
| `:caps` | **보류 (M5 이관)** | 단일 고정 사용자 단계의 리소스별 동적 권한 교차 검증은 과잉 설계. M3에서는 `read` / `append` / `admin` 3등급 토큰 미들웨어로 충분하며, 세밀한 OCap은 다중 에이전트 시점(M5)으로 이관 |
| `:media-type` | **코어 제외 (위임)** | 도메인 코어와 DB는 순수 EDN만 취급. HTTP 포맷 협상(`edn`/`json`/`transit+json`/`text/plain`)은 Reitit + Muuntaja에 위임하고, 향후 바이너리(`:blob`) 저장 시에만 `:blob/media-type` 도입 |

---

## 4. 응답 봉투 및 오류 규약

### 4.1 응답 봉투 (EDN / JSON 공통 구조)
- **성공:**
  ```clojure
  {:ok   true
   :data ...
   :meta {:tx-id 42}}
  ```
- **실패:**
  ```clojure
  {:ok    false
   :error {:code    :qs/invalid-input
           :message "human-readable summary"
           :details {...}}}
  ```

### 4.2 표준 오류 코드 (4종 고정)
| 코드 | HTTP 상태 | CLI 종료 코드 | 의미 |
|---|---|---|---|
| `:qs/invalid-input` | `400` | `1` | Malli 스키마 검증 실패, 잘못된 날짜·파라미터 |
| `:qs/unauthorized` | `401` / `403` | `1` | 토큰 누락·불일치(`401`) 또는 권한 등급 부족(`403`) (`read`/`append`/`admin`) |
| `:qs/not-found` | `404` | `1` | 등록되지 않은 경로 또는 메서드 |
| `:qs/internal-error` | `500` | `1` | 서버 내부 예외 또는 저장소 오류 (스택트레이스 비노출) |
| *(네트워크 도달 불가)* | - | `1` | CLI에서 서버 연결 실패 시 |

CLI가 요청을 보내기 전에 발견한 인자·설정 오류의 종료 코드는 `2`다. 오프라인 스풀용 확장 종료 코드는 후속 TX에서 다룬다.

---

## 5. 점진적 형식화 및 승격 트리거

1. **하이브리드 속성 승격 (`:log/props` → 1급 속성):**
   - 모든 확장 필드는 우선 `:log/props` 맵에 자유롭게 적재한다.
   - `inspect-props`로 실제 축적 데이터의 키 빈도와 타입 분포를 확인한 뒤, 반복 조회가 입증된 상위 키만 Datalevin 1급 속성 및 Malli 스키마로 승격하고 일회성 백필한다.
2. **단일 EDN 계약 레지스트리 (보조로켓 승격 트리거):**
   - CLI·REST·MCP를 하나의 데이터 정의에서 자동 투영하는 중앙 계약 레지스트리는 **연산 수가 10개를 초과하거나 M5에서 MCP 서버를 연결하는 시점**에 도입한다. 그 전까지는 본 문서와 `components/log` Malli 스키마를 정본으로 유지한다.
3. **인프라 보류:**
   - NixOS 선언적 배포 모듈과 `sops-nix`는 M1–M3 안정화까지 보류한다. 이후 영구 배포·시크릿 자동화가 필요해지면 별도 TX로 검토한다.

---

## 6. 저장소 계약 (`components/store`)

### 6.1 가변 일일 실체 (`:day/*`)
`components/log`의 불변 사건 원장과 별도로, 그날의 상태처럼 계속 편집하는 값은 Datalevin의 `:day/*` 실체에 보존한다. 가변 갱신은 `:log/*` 타임라인에 기록하지 않는다.

| 속성 | 타입 | 규약 |
|---|---|---|
| `:day/key` | `:db.type/string`, `:db.unique/identity` | `"YYYY-MM-DD"` 일자 유일 키 |
| `:day/focus` | `:db.type/string` | 그날의 집중 항목. 비어 있지 않은 문자열만 유지하며 `nil` 또는 공백은 철회 |
| `:day/updated-at` | `:db.type/instant` | 마지막 가변 갱신 시각 |
| `:day/tz` | `:db.type/string` | 기록자의 IANA 타임존 ID. 생략 시 기존 값, 없으면 `"Asia/Seoul"` |

- `set-day-focus!`는 `:day/key` 기준 제자리 upsert다. `:day/focus`가 `nil`이거나 공백 문자열이면 기존 `:day/focus`만 retract한다.
- `get-day-view`는 `{:day :zone-id :focus :day-entity :entries :checkpoints :retroactive-recorded}`를 반환한다. `:day-entity`는 위 네 속성의 맵(없으면 `nil`)이고, `:entries`/`:checkpoints`는 `:log/day`가 `day`인 로그를 `:log/at` 오름차순으로 나눈 것이다. `:retroactive-recorded`는 `include-retroactive?`가 참일 때 뷰 `:zone-id` 기준 `:log/sys-at`의 날짜가 `day`이면서 `:log/day`는 다른 로그다.

### 6.2 멱등 쓰기와 복원 결과

스토어의 쓰기 응답은 공통 봉투를 쓴다.

- `append-log!`/`append-logs!` 성공: `{:ok true :data {:inserted N :skipped M :entries [...]} :meta {:tx-id <tx>}}`. `:entries`는 이번 호출에서 실제로 새로 넣은 정규화 로그만 담는다. 이미 있는 `:log/id`와 같은 배치의 중복 ID는 덮어쓰지 않고 `:skipped`로 센다.
- 검증 실패: `{:ok false :error {:code :qs/invalid-input :message <문자열> :details {...}}}`. 배치의 `:details`에는 첫 번째 실패 위치 `:index`와 `:entry-error`가 들어간다.
- `set-day-focus!` 성공: `{:ok true :data {:day/key ... :day/updated-at ... :day/tz ... :day/focus ...} :meta {:tx-id <tx>}}`. 철회 시 `:day/focus`는 생략된다.
- `import-edn!` 성공: `{:ok true :data {:logs {:inserted N :skipped M} :days {:restored K}} :meta {:tx-id <tx>}}`.

`.edn` 백업 포맷은 `{:version 1 :exported-at <inst> :logs [...] :days [...]}`이다. `:logs`는 정규화된 로그 전체, `:days`는 `:day/*` 실체 전체다. 복원은 `:log/sys-at`을 보존해야 하며, 기존 `:log/id`는 다시 쓰지 않는다.

### 6.3 Datalevin 스키마 요약

`:log/id`는 `:db.type/uuid` + `:db.unique/identity`, `:log/at`·`:log/sys-at`·`:day/updated-at`은 `:db.type/instant`, `:log/body`는 `:db.fulltext true`, `:log/tags`는 `:db.type/keyword` + `:db.cardinality/many`, `:log/props`는 스키마 없는 맵(`{}`)이다. `:day/focus`·`:day/tz`·`:day/key`는 `:db.type/string`이다.

---

## 7. HTTP 관문 계약 (`bases/server`)

### 7.1 공통 사항

- **콘텐츠 협상:** 기본 미디어 타입은 `application/edn`이다. `application/json`과 `application/transit+json`을 병행 지원한다. `Accept`가 없거나 일치하는 타입이 없으면 EDN을 사용한다. 요청 본문의 해석은 `Content-Type`을 따른다.
- **타입 표현:** EDN은 키워드·집합·UUID(`#uuid`)·시점(`#inst`)을 그대로 보존한다. JSON은 키워드 키/값을 문자열로(네임스페이스 포함, 예: `"log/body"`), UUID를 문자열로, 집합을 배열로, `java.util.Date`/`java.time.Instant`를 UTC ISO-8601 문자열(밀리초 포함, 예: `2026-12-19T01:15:00.000Z`)로 표현한다. JSON 요청의 ISO-8601 시점 문자열, UUID 문자열, 키워드·태그 문자열은 서버가 도메인 타입으로 복원한다.
- **응답 봉투:** 성공은 `{:ok true :data ... :meta {:tx-id <tx>}}`, 실패는 `{:ok false :error {:code <keyword> :message <문자열> :details <맵>}}`다. 저장소 쓰기 응답은 이 봉투를 그대로 사용한다.
- **상태 코드:** 잘못된 요청 본문·쿼리·경로 파라미터 또는 도메인 검증 실패는 `400` + `:qs/invalid-input`, 인증 실패·권한 부족은 `401`/`403` + `:qs/unauthorized`, 미등록 경로·메서드는 `404` + `:qs/not-found`, 예기치 못한 내부 예외는 `500` + `:qs/internal-error`다. 인증 실패 응답에는 `WWW-Authenticate: Bearer realm="quicksilver"` 헤더를 포함한다. 내부 예외 응답에 스택트레이스를 노출하지 않는다. `POST /cmd/log`·`POST /cmd/logs`는 적어도 하나를 새로 적재하면 `201`, 모두 멱등 스킵이면 `200`이며 `POST /cmd/day-focus`는 `200`이다.

### 7.2 엔드포인트

| 메서드 | 경로 | 요청 | 성공 | 설명 |
|---|---|---|---|---|
| `GET` | `/sys/health` | - | `200` | `:data`는 `:status :ok`와 `:auth/mode`(`:enabled` 또는 `:disabled`)를 담는다. `:meta :tx-id`는 저장소의 최신 tx-id이며 공개 엔드포인트다 |
| `GET` | `/sys/whoami` | 인증 모드에서 `Authorization: Bearer <token>` | `200` | `:data`는 `:auth/mode`, `:token/id`, `:token/role`을 담는다. 무인증 모드에서는 신원 필드가 `nil`이다 |
| `GET` | `/sys/stats` | - | `200` | `:data`는 `{:logs N :days N}`, `:meta :tx-id` |
| `GET` | `/q/today` | 쿼리 `tz`, `include-retroactive` | `200` | `tz` 기본 `"Asia/Seoul"`. 그 타임존의 오늘 날짜로 `get-day-view` 수행 |
| `GET` | `/q/day/:day` | 경로 `day`(`YYYY-MM-DD`), 쿼리 `tz`, `include-retroactive` | `200` | `get-day-view` 결과를 `:data`에 담는다 |
| `GET` | `/q/logs` | 쿼리 `axis`, `from`, `to`, `tags`, `text`, `limit` | `200` | `query-logs` 결과 배열을 `:data`에 담는다 |
| `GET` | `/q/props` | - | `200` | `inspect-props` 결과를 `:data`에 담는다 |
| `POST` | `/cmd/log` | 로그 엔트리 하나 | `200`/`201` | `append-log!` 응답 봉투 |
| `POST` | `/cmd/logs` | 로그 엔트리 배열 | `200`/`201` | `append-logs!` 응답 봉투 |
| `POST` | `/cmd/day-focus` | `{:day/key ... :day/focus ... :day/tz ...}` | `200` | `set-day-focus!` 응답 봉투. `:day/focus` 철회 가능 |

- 엔드포인트별 요구 권한과 인증 헤더 규칙은 [8. 인증 및 권한 계약](#8-인증-및-권한-계약-m3)을 따른다.
- `/q/today`와 `/q/day/:day`에서 `tz`는 IANA 타임존 ID이며 생략 시 `"Asia/Seoul"`이다. `include-retroactive`는 `true`/`false` 문자열이며 기본 `false`다.
- `/q/logs`의 `axis`는 `valid`(기본, `:log/at` 기준) 또는 `recorded`(`:log/sys-at` 기준)다. `from`·`to`는 ISO-8601 시점 문자열이며 양 끝을 포함한다. `tags`는 쉼표로 구분한 키워드 목록이고 지정한 태그를 모두 포함하는 로그만 반환한다. `text`는 `:log/body` 전문 검색어, `limit`은 정렬 후 최대 건수(양의 정수)다.
- `POST /cmd/log`·`POST /cmd/logs`·`POST /cmd/day-focus`의 본문은 EDN/JSON 객체(또는 로그 배열)다. 본문 검증 실패 시 `400` 오류 봉투를 반환한다.

---

## 8. 인증 및 권한 계약 (M3)

### 8.1 토큰 설정 소스와 Fail-Closed

- 설정 소스 우선순위는 `QS_AUTH_TOKENS_FILE`(EDN 파일 경로) > `QS_AUTH_TOKENS_EDN`(인라인 EDN 문자열)이다. 두 환경변수(및 코드 주입 설정)가 모두 없을 때만 `:auth/mode :disabled`로 기동하고, 서버 기동 로그에 루프백 외 노출 금지 `WARN`을 출력한다.
- 파일과 인라인 EDN은 토큰 엔트리 벡터 하나만 포함한다. 각 엔트리의 허용 키는 `:token/id`(고유한 비공백 문자열), `:token/role`(`:read`, `:append`, `:admin`), 그리고 `:token/secret`(비공백 문자열) 또는 `:token/sha256`(소문자 64자 hex) 중 정확히 하나다. `:token/id`는 벡터 안에서 중복될 수 없고 `whoami`에 표시되므로 비밀값을 넣지 않는다.
- 설정 소스가 하나라도 주어졌는데 파일 미존재·읽기 실패·EDN 파싱 오류·스키마 위반·빈 벡터라면 서버 기동을 즉시 중단한다. 무인증 모드로 폴백하지 않는다. `QS_AUTH_TOKENS_FILE`과 `QS_AUTH_TOKENS_EDN`이 모두 있으면 파일만 사용하며, 파일 오류 시 인라인으로 폴백하지 않는다.
- `system/build-config`·`system/start!`의 `:auth` 또는 Integrant의 `:qs.server/handler`에 속한 `:auth`에 토큰 벡터나 `{:tokens [...]}`·`{:tokens-file "..."}`·`{:tokens-edn "..."}`를 직접 주입할 수 있다. 코드 주입은 환경변수보다 우선한다. 내부에서 해석된 런타임을 전달할 때는 `:auth/mode :enabled`만 허용한다. `:disabled`를 설정값으로 주입할 수는 없다.
- 기동 시 `:token/secret`은 UTF-8 바이트의 SHA-256 32바이트 다이제스트로 정규화하고 `:token/sha256`은 hex 디코드한다. 요청 토큰도 SHA-256한 뒤 모든 엔트리에 대해 `java.security.MessageDigest/isEqual`로 비교하며 조기 종료하지 않는다. 토큰 원문과 해시는 서버 로그·오류 응답·`whoami` 어디에도 출력하지 않는다.

### 8.2 Authorization 헤더와 오류

- 인증은 오직 `Authorization: Bearer <token>` 헤더로만 받는다. 스킴(`Bearer`)은 대소문자를 구분하지 않는다. `?token=...` 쿼리 파라미터는 인정하지 않으며, 헤더 없이 쿼리에만 토큰이 있으면 `401`이다.
- 토큰 누락·형식 오류·불일치: `401` + `WWW-Authenticate: Bearer realm="quicksilver"`, 오류 봉투 `{:ok false :error {:code :qs/unauthorized :message "..." :details {:reason :missing-token|:invalid-token}}}`.
- 유효한 토큰이지만 요구 권한 부족: `403` + 오류 봉투 `{:ok false :error {:code :qs/unauthorized :message "..." :details {:reason :insufficient-role :required-role <role> :current-role <role>}}}`. `WWW-Authenticate`는 붙이지 않는다.
- 인증·권한은 등록된 엔드포인트에서 요청 본문을 해석하기 전에 검사한다. 오류 응답은 EDN·JSON·Transit+JSON 모두 같은 봉투와 상태 코드·헤더를 사용한다. 무인증 개발 모드에서는 권한 검사를 적용하지 않으며, `whoami`는 `:auth/mode :disabled`와 `nil` 신원을 반환한다.

### 8.3 권한 등급 매트릭스

| 요구 등급 | 허용 역할 | 엔드포인트 |
|---|---|---|
| `public` | 없음 | `GET /sys/health` |
| `authenticated` | `:read`, `:append`, `:admin` 중 아무나 | `GET /sys/whoami` |
| `:read` | `:read`, `:admin` | `GET /q/*`, `GET /sys/stats` |
| `:append` | `:append`, `:admin` | `POST /cmd/log`, `POST /cmd/logs` |
| `:admin` | `:admin` | `POST /cmd/day-focus` |

### 8.4 Health와 whoami 스키마

- `GET /sys/health` 성공 `:data`는 `{:status :ok :auth/mode (:enabled | :disabled)}`다. 토큰 없이도 접근 가능하며 민감 정보를 포함하지 않는다.
- `GET /sys/whoami` 성공 `:data`는 `{:auth/mode (:enabled | :disabled), :token/id <id-or-nil>, :token/role <role-or-nil>}`다. 인증 모드에서는 유효한 토큰이 필요하고, `:enabled`일 때 신원이 채워진다. 두 응답 모두 표준 성공 봉투 `{:ok true :data ... :meta {:tx-id ...}}`로 감싼다.

### 8.5 CLI 토큰 계약

- CLI 설정 우선순위는 `QS_TOKEN` 환경변수 > `config.edn`의 `:token` > 미설정(`nil`)이다. `qs config init` 템플릿은 `:token`을 주석 예시로만 안내한다.
- `qs config`/`qs config show`는 토큰 원문을 절대 출력하지 않는다. 길이가 12 이상이면 앞 4자 + `...` + 뒤 4자, 12 미만이면 `***`, 미설정이면 `nil`로 마스킹하며 `env`/`file`/`default` 출처만 함께 표시한다.
- 토큰이 설정되면 CLI의 모든 HTTP 요청에 `Authorization: Bearer <token>` 헤더를 붙인다. 프로세스 목록·셸 히스토리 노출을 막기 위해 CLI 플래그 `--token`은 제공하지 않는다.
- `qs whoami`는 `GET /sys/whoami`를 호출하고 `pretty`/`edn` 출력을 지원한다.
- CLI가 서버로부터 `401`/`403`을 받으면 원인(토큰 누락·불일치 또는 권한 부족과 요구/현재 역할)과 `QS_TOKEN`·`config.edn` 점검 안내를 `stderr`에 출력하고 종료 코드 `1`로 끝낸다.
