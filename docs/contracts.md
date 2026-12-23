# Quicksilver Core Contracts (M0–M3)

도메인·저장소·HTTP·CLI 경계를 오가는 **현재 구현의 계약**이다. 설계 정책은 [아키텍처](architecture.md), 인증 결정은 [ADR-0007](adr/ADR-0007-bearer-token-auth-and-capabilities.md), 기동·운영 세칙은 [운영 런북](operations.md)을 따른다.

## 1. 공간 및 경로 지도

| 경로 | 성격 | 메서드 | 계약 |
|---|---|---|---|
| `/q/*` | `:query` | `GET` | 부수효과 없는 조회 |
| `/cmd/*` | `:command` | `POST` | 상태 전이. 로그 재전송은 ID 기준 멱등 |
| `/sys/*` | 관측·진단·백업 | `GET` | 상태·신원·통계·관리자용 스냅샷 |
| `/home/user/*` | 사용자 공간 | — | 예약 경로만 고정. `DEFAULT_USER = "user"`; 미등록 |
| `/cal/*`, `/mcp` | 예약 어댑터 | — | 이름만 예약. 제공하는 HTTP 연산 없음 |

실제 등록 경로와 메서드는 [4.4 엔드포인트 일람](#44-엔드포인트-일람)을 따른다. 스냅샷 추출은 HTTP로도 제공하지만 복원은 로컬 저장소 도구에서만 수행한다.

<a name="2-이중-시간축-bitemporal-및-log-계약"></a>

## 2. 도메인 계약 (`components/log`)

`:log/*`는 추가 전용 사건 원장이다. 변경 가능한 일일 상태는 저장소의 `:day/*` 실체로 분리한다.

### 2.1 이중 시간축과 정렬

| 속성 | 타입 | 결정 규칙 |
|---|---|---|
| `:log/at` | UTC 절대 시점 | 발생 시각(Valid Time). 생략 시 정규화의 `:now` |
| `:log/sys-at` | UTC 절대 시점 | 적재 시각(System Time). 일반 쓰기는 입력값 대신 `:now`; `:preserve-sys-at? true`와 기존 값이 함께 있을 때만 보존 |
| `:log/tz` | IANA 시간대 ID | 입력 `:log/tz` → 옵션 `:zone-id` → `"Asia/Seoul"`. 서버 시간대는 사용하지 않음 |
| `:log/day` | `"YYYY-MM-DD"` | `:log/at`을 `:log/tz`로 해석한 날짜. 명시한 날짜가 다르면 `:qs/invalid-input` |

- 시점은 호스트의 `Date`와 EDN `#inst`로 표현한다. 현지 시각도 로그의 `:log/tz`를 기준으로 산출한다.
- 타임라인은 `:log/at` → `:log/sys-at` → `(str (:log/id entry))` 오름차순이다. UUID만으로 사건 순서를 추론하지 않는다.

### 2.2 입력과 정규화

[도메인 Malli 스키마](../components/log/src/quicksilver/log/schema.cljc)의 입력 형태:

```clojure
(def LogKind [:enum :entry :checkpoint])
(def LogEntryInput
  [:map
   [:log/id     {:optional true} :uuid]
   [:log/at     {:optional true} [:fn valid-instant?]]
   [:log/sys-at {:optional true} [:fn valid-instant?]]
   [:log/tz     {:optional true} [:string {:min 1}]]
   [:log/day    {:optional true} [:re #"^\d{4}-\d{2}-\d{2}$"]]
   [:log/kind   {:optional true :default :entry} LogKind]
   [:log/body   [:and :string [:fn (complement clojure.string/blank?)]]]
   [:log/tags   {:optional true} [:set :keyword]]
   [:log/props  {:optional true} [:map-of :keyword :any]]])
```

- `normalize-entry`는 `[input]` 또는 `[input {:now inst :zone-id tz :preserve-sys-at? bool}]`을 받아 `{:ok true :data LogEntry}` 또는 `:qs/invalid-input` 오류 봉투를 반환한다. `:now`를 생략하면 현재 시각을 쓴다. 잘못된 시간대·날짜와 빈 본문은 거부한다.
- 정규화 후 `:log/id`, `:log/at`, `:log/sys-at`, `:log/tz`, `:log/day`, `:log/kind`, `:log/body`가 필수다. `:log/tags`·`:log/props`는 선택이다.

### 2.3 식별자와 일일 포매터

- `:log/id`는 단일 UUID 타입(16바이트, EDN `#uuid`). ID를 생략하면 정규화에서 RFC 9562 UUIDv7을 생성하며, 재전송은 최초 ID를 재사용한다.
- `migration-id`는 고정 네임스페이스 `d7d802c6-08a9-4dac-ba4f-07f961bd5c88`에서 출처와 원본 키(또는 내용 해시)를 길이로 구분해 결정론적 UUIDv5를 만든다. 원본 메타는 `:log/props`의 `:import/source`, `:import/key`에 보존한다. 날짜 단위 기록은 현지 `00:00:00`과 `:valid/precision :day`로 표현한다.
- `day->view-model`의 EDN IR은 `:entries`·`:checkpoints`를 나누고 현지 시각(`HH:mm` 또는 `:day`), 기록 시간대·뷰와의 차이, 정렬된 태그, 소급 여부·적재 날짜를 보존한다. 소급 여부는 기록 시간대에서 발생일과 적재일이 다른지로 판정한다.
- `render-md`는 `- HH:mm 본문` 또는 `- [day] 본문`으로 렌더링하고 다른 시간대는 `(<tz>)`, 소급은 `(recorded YYYY-MM-DD)`를 붙인다. `format-day->md`는 위 두 단계를 합성한다.

## 3. 저장소 계약 (`components/store`)

| 속성 | Datalevin 타입 / 인덱스 | 규약 |
|---|---|---|
| `:log/id` | `:db.type/uuid`, `:db.unique/identity` | 불변 원장의 멱등 키 |
| `:log/at`, `:log/sys-at` | `:db.type/instant` | UTC 절대 시점 |
| `:log/tz`, `:log/day` | `:db.type/string` | 기록 시간대·발생일 |
| `:log/kind` | `:db.type/keyword` | `:entry` 또는 `:checkpoint` |
| `:log/body` | `:db.type/string`, `:db.fulltext true` | 비공백 본문·전문 검색 |
| `:log/tags` | `:db.type/keyword`, `:db.cardinality/many` | 태그 집합 |
| `:log/props` | 스키마 제한 없음 (`{}`) | 자유 확장 맵 |
| `:day/key` | `:db.type/string`, `:db.unique/identity` | 가변 실체의 `"YYYY-MM-DD"` 유일 키 |
| `:day/focus` | `:db.type/string` | 비공백만 유지. 생략·`nil`·공백이면 철회 |
| `:day/updated-at` | `:db.type/instant` | 마지막 갱신 시각 |
| `:day/tz` | `:db.type/string` | IANA 시간대. 생략 시 기존값, 없으면 `"Asia/Seoul"` |

```clojure
;; append-log! / append-logs!
{:ok true :data {:inserted N :skipped M :entries [...]} :meta {:tx-id tx}}
;; set-day-focus! — 철회하면 :data에서 :day/focus 생략
{:ok true :data {:day/key "YYYY-MM-DD" :day/updated-at inst :day/tz tz :day/focus "..."}
 :meta {:tx-id tx}}
;; get-day-view
{:day "YYYY-MM-DD" :zone-id tz :focus str-or-nil :day-entity map-or-nil
 :entries [...] :checkpoints [...] :retroactive-recorded [...]}
;; export-snapshot / export-all->edn! 파일 — 열린 최상위 맵
{:version 1 :exported-at inst :logs [...] :days [...]}
;; import-edn!
{:ok true :data {:logs {:inserted N :skipped M} :days {:restored K}} :meta {:tx-id tx}}
```

- 적재는 기존 ID와 같은 배치의 중복 ID를 덮어쓰지 않고 `:skipped`로 센다. `:entries`는 이번에 새로 적재한 정규화 로그만 담는다. 배치 검증 실패의 `:details`에는 첫 실패의 `:index`와 `:entry-error`가 들어간다.
- `set-day-focus!`는 `:day/key` 기준으로 제자리 갱신한다. 철회는 `:day/focus`만 제거하며 갱신을 `:log/*`에 기록하지 않는다.
- `get-day-view`는 해당 `:log/day`의 로그를 타임라인 순서로 나눈다. `:day-entity`는 해당 일자 실체 또는 `nil`이다. `:include-retroactive?`가 참이면 뷰 시간대 기준 적재일은 조회일과 같지만 `:log/day`는 다른 로그를 `:retroactive-recorded`에 담는다(기본 `[]`).
- 버전 `1` 스냅샷은 열린 최상위 EDN 맵이다. 현재 내보내는 정본은 정규화 로그와 일일 실체 전체이며, 기계 원장·신호·벡터 캐시는 포함하지 않는다. `:logs`는 §2.1 타임라인 순서, `:days`는 `:day/key` 오름차순이다.
- `import-edn!`은 `:log/sys-at`을 보존하고 이미 존재하는 `:log/id`를 덮어쓰지 않는다. 빈 DB 복원 도구는 비빈 대상 디렉터리를 거부하고, 제공된 `.sha256`이 일치하지 않으면 DB를 열기 전에 실패한다. 드릴은 `:exported-at`만 제외하고 원본과 재추출 맵을 비교한다.

<a name="7-http-관문-계약-basesserver"></a>

## 4. HTTP 관문 계약 (`bases/server`)

### 4.1 콘텐츠 협상

`Accept`로 응답 타입을 고르며 없거나 불일치하면 EDN을 사용한다. 요청 본문은 `Content-Type`을 따른다.

| 미디어 타입 | 표현 |
|---|---|
| `application/edn` | 기본. 키워드·집합·`#uuid`·`#inst` 보존 |
| `application/transit+json` | 동일 봉투를 Clojure 타입을 보존해 직렬화 |
| `application/json` | 키워드 키·값은 `"ns/name"`, 집합은 배열, UUID는 문자열, 시점은 UTC ISO-8601(밀리초 포함). 요청의 시점·UUID·키워드·태그는 도메인 타입으로 복원 |

### 4.2 응답 봉투와 표준 오류 코드

```clojure
{:ok true :data ... :meta {:tx-id 42}}
{:ok false :error {:code :qs/invalid-input :message "summary" :details {...}}}
```

| 코드 (4종) | HTTP | 헤더 및 `:details` |
|---|---|---|
| `:qs/invalid-input` | `400` | 잘못된 본문·경로·쿼리·도메인 입력. 배치 오류는 `:index`, `:entry-error` 포함 |
| `:qs/unauthorized` | `401` | `WWW-Authenticate: Bearer realm="quicksilver"`; `:reason`은 `:missing-token` 또는 `:invalid-token`(형식 오류·불일치) |
| `:qs/unauthorized` | `403` | `WWW-Authenticate` 없음; `:reason :insufficient-role`, `:required-role`, `:current-role` |
| `:qs/not-found` | `404` | 등록되지 않은 경로 또는 메서드 |
| `:qs/internal-error` | `500` | 서버·저장소 내부 예외. 스택트레이스 비노출 |

<a name="8-인증-및-권한-계약-m3"></a>

### 4.3 인증 헤더 및 권한 등급

- `Authorization: Bearer <token>`만 인정한다. 스킴은 대소문자를 구분하지 않는다. 인증 활성 상태의 보호 경로에서 헤더 없이 `?token=`만 보내면 `401`이다. 인증·권한은 등록된 엔드포인트에서 본문을 해석하기 전에 검사한다.
- `public`은 토큰 없이 허용, `authenticated`는 유효한 모든 역할 허용. `:read`는 `:read`·`:admin`, `:append`는 `:append`·`:admin`, `:admin`은 `:admin`만 허용한다.
- `:auth/mode`는 `:enabled` 또는 `:disabled`다. 무인증 개발 모드에서는 권한을 검사하지 않으며 `whoami`의 ID·역할은 `nil`이다. `health`와 `whoami`는 토큰 원문·해시를 반환하지 않는다. 기동 규칙은 [운영 런북](operations.md#2-서버-기동)을 따른다.

### 4.4 엔드포인트 일람

| 메서드 | 경로 | 요구 권한 | 요청 | 성공 | `:data`·동작 |
|---|---|---|---|---|---|
| `GET` | `/sys/health` | `public` | — | `200` | `:status :ok`, `:auth/mode`. `:meta :tx-id`는 저장소 최신 트랜잭션 ID |
| `GET` | `/sys/whoami` | `authenticated` | — | `200` | `:auth/mode`, `:token/id`, `:token/role`. 활성 모드에서는 유효 토큰의 ID·역할 |
| `GET` | `/sys/stats` | `:read` | — | `200` | `{:logs N :days N}` |
| `GET` | `/sys/export` | `:admin` | — | `200` | §3의 버전 `1` 스냅샷을 표준 봉투의 `:data`로 반환. `:meta :tx-id`는 스냅샷과 같은 읽기 시점 |
| `GET` | `/q/today` | `:read` | `tz`, `include-retroactive` | `200` | 지정 시간대 기준 오늘의 `get-day-view` |
| `GET` | `/q/day/:day` | `:read` | 경로 `YYYY-MM-DD`; `tz`, `include-retroactive` | `200` | 지정 일자의 `get-day-view` |
| `GET` | `/q/logs` | `:read` | `axis`, `from`, `to`, `tags`, `text`, `limit` | `200` | `query-logs` 결과 벡터 |
| `GET` | `/q/props` | `:read` | — | `200` | `inspect-props`의 키별 `{:count N :types {...}}` 맵 |
| `POST` | `/cmd/log` | `:append` | `LogEntryInput` 1건 | `201` / `200` | `append-log!`: 신규 `201`, 스킵 `200` |
| `POST` | `/cmd/logs` | `:append` | `LogEntryInput` 벡터 | `201` / `200` | `append-logs!`: 한 건 이상 신규 `201`, 전부 스킵 `200` |
| `POST` | `/cmd/day-focus` | `:admin` | 필수 `:day/key`; 선택 `:day/focus`, `:day/tz`, `:now` | `200` | `set-day-focus!`: 갱신된 일일 실체. 초점 철회 가능 |

- 하루 조회: `tz`는 IANA 시간대(기본 `"Asia/Seoul"`), `include-retroactive`는 `true`/`false` 문자열(기본 `false`).
- 로그 조회: `axis=valid`(`:log/at`, 기본) 또는 `axis=recorded`(`:log/sys-at`); `from`·`to`는 ISO-8601 양 끝 포함. `tags`는 쉼표로 구분하며 모두 일치해야 한다. `text`는 전문 검색, `limit`은 정렬 뒤 적용하는 양의 정수다.

## 5. CLI 경계 계약 (`bases/cli`)

| 항목 | 규약 |
|---|---|
| 토큰 우선순위 | `QS_TOKEN` → `config.edn`의 `:token` → 미설정(`nil`). `--token` 없음; `qs config init`은 주석 예시만 생성 |
| `qs config` / `qs config show` | 원문 비노출. 길이 12 이상은 앞 4자 + `...` + 뒤 4자, 12 미만은 `***`, 미설정은 `nil`. 값과 출처(`env`/`file`/`default`) 표시 |
| 인증 헤더·`qs whoami` | 토큰이 있으면 모든 HTTP 요청에 Bearer 헤더 부착. `GET /sys/whoami`의 신원을 `pretty`/`edn`으로 출력 |
| 인증 오류 안내 | `401`은 누락·불일치, `403`은 요구 역할·현재 역할을 안내한다. `QS_TOKEN`·`config.edn` 확인 메시지를 `stderr`에 출력 |
| `qs export` | `GET /sys/export`에 `Accept: application/edn`을 강제한다. 출력 포맷 설정과 관계없이 `:data`만 UTF-8 EDN으로 stdout에 출력한다. |
| `qs export -o` / `--out` | 출력과 `<파일>.sha256`을 각각 같은 디렉터리에서 원자적으로 게시한다(둘 다 권한 `600`). 기존 파일/사이드카는 `--force` 없이는 덮어쓰지 않으며, 지정해도 일반 파일만 교체한다. 파일 모드 성공 요약은 stderr에만 출력한다. |
| `qs add` 사전 값 | HTTP 전송 전에 `:log/id`(UUIDv7, 명시 `--id` 우선)와 `:log/at`(명시 `--at` 또는 현재 시각), `:log/tz`·`:log/kind`·`:log/body`를 확정한다. |
| 오프라인 스풀 | `QS_SPOOL_FILE` → `$XDG_STATE_HOME/quicksilver/spool.ednl` → `$HOME/.local/state/quicksilver/spool.ednl`. 줄마다 `LogEntryInput` EDN 1건, `#uuid`/`#inst` 보존, 파일 권한 `600`. 불변 `qs add`의 연결 실패·HTTP `5xx`에만 기록하고 종료 코드 `3`; `4xx`와 `qs focus`는 기록하지 않는다. |
| `qs sync` | `--status`는 네트워크 없이 스풀 경로와 대기 건수(`{:path ... :pending N}`)를 출력한다. 일반 실행은 모든 줄을 먼저 검증해 손상 시 파일을 보존하고 종료 `1`한다. 정상 스풀은 최대 100건씩 `POST /cmd/logs`(Bearer)로 보내고, 성공한 배치의 엔트리를 제거해 남은 미전송 엔트리만 원자적으로 재기록한다. 일부 실패 시 미확정 엔트리를 보존한다. 성공 출력은 `{:inserted N :skipped M :pending 0}`이다. |
| 종료 코드 | `0` 성공 · `1` 서버 오류(`4xx`/`5xx`), 연결·파일 작업 실패 · `2` 인자·설정 오류 또는 백업 경로 충돌(`--force` 없음) · `3` `qs add` 연결 실패/`5xx`로 오프라인 스풀에 적재 |

- 체크섬 사이드카의 한 줄은 `<소문자 64자리 SHA-256>  <파일 basename>\n`이다(공백 두 개, UTF-8, `sha256sum -c` 호환). 해시는 파일에 쓰인 정확한 바이트를 대상으로 한다. 복원은 사이드카가 있으면 항상 검증하며, `--require-checksum`으로 존재까지 요구할 수 있다. [백업·복원 절차](operations.md#6-라이브-백업과-복원)를 참고한다.
- 스풀은 append-only `.ednl`이지만 `qs sync`가 성공 배치를 확인한 뒤 남은 미확정 엔트리만 원자적으로 재기록한다. 이때 같은 `:log/id`를 재전송하므로 서버가 이미 커밋한 기록은 `:skipped`로 처리된다. 손상 라인은 자동 삭제·보정하지 않으며 [운영 런북](operations.md#7-오프라인-스풀과-qs-sync)의 수동 복구 절차를 따른다.
