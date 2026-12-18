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

과거 기록의 소급 입력, 기존 아카이브 마이그레이션, 오프라인 지연 동기화를 예외 처리가 아닌 **동일한 기본 연산**으로 수용하기 위해 모든 로그는 두 개의 1급 시간축을 가진다.

### 2.1 시간 속성 규약
- **`:log/at` (Valid Time — 사건 발생 시각):** 사건이 현실에서 실제로 발생한 `Instant`. 실시간 기록 시 생략하면 서버가 현재 시각을 채우며, 소급 기록(`--at`)·오프라인 스풀·과거 마이그레이션 시에는 사건 당시 시각을 명시한다.
- **`:log/sys-at` (System Time — 시스템 적재 시각):** 해당 레코드가 Quicksilver에 실제 입력·적재된 `Instant`. 항상 서버 적재 시점의 시각으로 기록되며, `.edn` 백업 복원(`import-edn!`) 시에만 기존 값을 보존한다.
- **`:log/day` (`"YYYY-MM-DD"`):** 반드시 `:log/at`(사건 발생 시각)의 로컬 타임존 기준으로 산출한다. 2024년 5월 1일 사건을 2026년 12월 18일에 소급 입력하면 `:log/day`는 `"2024-05-01"`에 배치된다.
- **UUIDv7 정렬 금지 규칙:** UUIDv7의 상위 48비트는 ID 생성 시각을 인코딩한다. 오프라인에서는 ID 생성 시각이 서버 적재 시각(`:log/sys-at`)과 다를 수 있다. 도메인 타임라인은 `:log/id` 사전순이 아니라 항상 `:log/at`을 1차 정렬 키로 사용한다.

### 2.2 Malli 도메인 스키마 (`components/log`)

스키마에서 선택 속성으로 표기해도 일반 쓰기에서 `:log/sys-at`은 서버가 정하고 `:log/day`는 항상 `:log/at`을 기준으로 산출한다. `:log/sys-at`의 기존 값은 EDN 백업 복원에서만 보존한다.

```clojure
(def LogKind [:enum :entry :focus :close])

(def LogEntryInput
  [:map
   [:log/id     {:optional true} :uuid]                     ;; UUIDv7(실시간·오프라인) 또는 UUIDv5(마이그레이션)
   [:log/at     {:optional true} inst?]                     ;; 사건 발생 시각 (Valid Time, 미지정 시 now)
   [:log/sys-at {:optional true} inst?]                     ;; 서버 적재 시각 (System Time, 복원 시 보존)
   [:log/day    {:optional true} [:re #"^\d{4}-\d{2}-\d{2}$"]]
   [:log/kind   {:optional true :default :entry} LogKind]
   [:log/body   [:string {:min 1}]]
   [:log/tags   {:optional true} [:set :keyword]]
   [:log/props  {:optional true} [:map-of :keyword :any]]]) ;; 하이브리드 자유 확장 맵
```

### 2.3 멱등 식별자 및 과거 마이그레이션 규칙
- **단일 타입 통일:** `:log/id`는 Datalevin 네이티브 `:db.type/uuid`(16바이트 고정) 및 EDN `#uuid` 리터럴로 통일한다.
- **실시간·오프라인 기록:** RFC 9562 **UUIDv7**을 부여해 생성 시각 기반 키의 삽입 지역성을 활용한다. 오프라인 스풀을 재전송할 때는 처음 부여한 `:log/id`를 재사용한다.
- **과거 아카이브 마이그레이션:** 고정 네임스페이스 UUID와 `(원본 출처 + 원본 키/내용 해시)`로 생성한 결정론적 **UUIDv5**를 `:log/id`로 부여한다. 이를 통해 `POST /cmd/log/batch` 반복 실행 시 중복 오염 없이 멱등 스킵(`:skipped`)을 보장하며, 사람이 읽을 수 있는 원본 출처와 키는 `:log/props`의 `:import/source`, `:import/key`(예: `"obsidian:2024-05-01:a1b2c3"`)에 함께 보존한다.
- **날짜 단위 과거 기록:** 시·분 정보가 없는 옛 기록은 해당 날짜 로컬 `00:00:00`을 `:log/at`으로 채우고, 정밀도(`:valid/precision :day`)와 원본 출처(`:import/source :obsidian`)는 별도 정식 컬럼을 늘리지 않고 `:log/props`에 수용한다.
- **평문 복구 포매팅:** 일일 마크다운 익스포트 시 `:log/at` 일자와 `:log/sys-at` 일자가 다른 소급 기록에는 `(recorded YYYY-MM-DD)` 형식의 얇은 주석을 덧붙여 시간 맥락을 보존한다.

---

## 3. 메타 속성 등급 분류 (과잉 설계 방지 기준)

| 속성 | 판정 | 적용 위치 및 채택/보류 근거 |
|---|---|---|
| `:log/kind` 및 연산 종류 | **필수 (용도 한정)** | Log 종류는 `:entry`, `:focus`, `:close`로, 연산 계약은 `:query`, `:command`로 구분한다. VFS식 `:dir`/`:item` 구분은 쓰지 않는다. |
| `:log/at` / `:log/sys-at` | **필수 (1급 시간축)** | Valid Time과 System Time을 구분한다. 소급 입력·오프라인 지연 동기화·과거 마이그레이션도 두 축을 유지하며, `:log/day`는 `:log/at`에서 산출한다. |
| `:tx-id` / `:etag` | **조건부 권장** | 로그는 append-only + ID 멱등 구조이므로 초기 쓰기 충돌 검사가 불필요. 응답 메타 `:tx-id` 및 `GET /q/*`의 `ETag: "tx-{tx-id}"`만 노출하고, `If-Match` 강제 검증은 가변 리소스 도입 시 활성화 |
| `:caps` | **보류 (M5 이관)** | 단일 고정 사용자 단계의 리소스별 동적 권한 교차 검증은 과잉 설계. M3에서는 `read` / `write` 2등급 토큰 미들웨어로 충분하며, 세밀한 OCap은 다중 에이전트 시점(M5)으로 이관 |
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
| `:qs/invalid-input` | `400` | `2` | Malli 스키마 검증 실패, 잘못된 날짜·파라미터 |
| `:qs/unauthorized` | `401` / `403` | `3` | 토큰 누락 또는 권한 등급 부족 (`read`/`write`) |
| `:qs/not-found` | `404` | `2` | 존재하지 않는 리소스 또는 경로 |
| `:qs/internal` | `500` | `1` | 서버 내부 예외 또는 저장소 오류 |
| *(네트워크 도달 불가)* | - | `4` | CLI에서 서버 연결 실패 시 (오프라인 스풀 트리거) |

---

## 5. 점진적 형식화 및 승격 트리거

1. **하이브리드 속성 승격 (`:log/props` → 1급 속성):**
   - 모든 확장 필드는 우선 `:log/props` 맵에 자유롭게 적재한다.
   - `inspect-props`로 실제 축적 데이터의 키 빈도와 타입 분포를 확인한 뒤, 반복 조회가 입증된 상위 키만 Datalevin 1급 속성 및 Malli 스키마로 승격하고 일회성 백필한다.
2. **단일 EDN 계약 레지스트리 (보조로켓 승격 트리거):**
   - CLI·REST·MCP를 하나의 데이터 정의에서 자동 투영하는 중앙 계약 레지스트리는 **연산 수가 10개를 초과하거나 M5에서 MCP 서버를 연결하는 시점**에 도입한다. 그 전까지는 본 문서와 `components/log` Malli 스키마를 정본으로 유지한다.
3. **인프라 보류:**
   - NixOS 선언적 배포 모듈과 `sops-nix`는 M1–M3 안정화까지 보류한다. 이후 영구 배포·시크릿 자동화가 필요해지면 별도 TX로 검토한다.
