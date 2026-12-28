# Quicksilver Core Contracts (M0–M4)

도메인·저장소·HTTP·CLI 경계를 오가는 **현재 구현의 계약**이다. 설계 정책은 [아키텍처](architecture.md), 인증 결정은 [ADR-0007](adr/ADR-0007-bearer-token-auth-and-capabilities.md), 기동·운영 세칙은 [운영 런북](operations.md)을 따른다.

## 1. 공간 및 경로 지도

| 경로 | 성격 | 메서드 | 계약 |
|---|---|---|---|
| `/q/*` | `:query` | `GET` | 부수효과 없는 조회 |
| `/cmd/*` | `:command` | `POST` | 상태 전이. 로그 재전송은 ID 기준 멱등 |
| `/sys/*` | 관측·진단·백업 | `GET`/`POST` | 상태·신원·통계·관리자용 스냅샷·재구축·Janitor |
| `/home/user/*` | 사용자 공간 | — | 예약 경로만 고정. `DEFAULT_USER = "user"`; 미등록 |
| `/cal/*`, `/mcp` | 예약 어댑터 | — | 이름만 예약. 제공하는 HTTP 연산 없음 |

실제 등록 경로와 메서드는 [4.4 엔드포인트 일람](#44-엔드포인트-일람)을 따른다. 스냅샷 추출은 HTTP로도 제공하지만 복원은 로컬 저장소 도구에서만 수행한다.

<a name="2-이중-시간축-bitemporal-및-log-계약"></a>
<a name="2-도메인-계약-componentslog"></a>

## 2. 도메인 계약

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

### 2.2.1 M5 후보 실행·재개 props (`TX-034`)

기존 `:log/props` 자유 맵을 확장 계약 없이 사용하는 M5 언어다. 새 DB 속성·엔티티·HTTP 경로를 만들지 않는다. 값이 미상이면 키를 만들지 않는다.

| Key | 값 | 의미 |
|---|---|---|
| `:planning/spent-min` | 양의 정수 | 사용자가 명시한 실제 소요 분. 계획/예상 소요는 넣지 않는다. |
| `:planning/outcome` | `:completed`·`:incomplete`·`:not-started` | 사용자가 명시한 결과. 기록 아님 상태를 자동으로 만들지 않는다. |
| `:planning/resume` | 비공백 문자열 | 다음에 이어서 볼 지점. 없으면 키 없음. |
| `:planning/action-kind` | `:main`·`:precheck` | 선택한 후보 행동 문맥. 사전 점검 완료가 본 검사 완료를 뜻하지 않는다. |
| `:planning/action` | 문자열 | 선택한 행동의 표시 이름. |

- 위 props는 기존 `POST /cmd/log`의 Capture로만 기록한다. 자격은 기존 `:append` 토큰이다.
- 관측 요약은 `:planning/outcome`·`:planning/spent-min`이 있는 기록 중 사용자가 직접 고른 집합만 사용한다. 선택 집합은 하나의 비교 조건으로 간주하며, 별도 비교 키를 영속화하지 않는다. 완료·근거·실제 소요가 없는 관측은 제외하고 표본이 없으면 추정하지 않는다.
- Resume은 `:planning/resume`·실행 결과·소요가 있는 로그에서 파생한다. 기록 부재는 미수행의 증거가 아니다.

### 2.2.2 Pocket Capture 로컬 대기열 (`TX-036`)

PWA 설치형 Capture가 오프라인에서도 한 건을 잃지 않도록 유지하는 클라이언트 계약이다. 서버·DB·HTTP 계약은 바꾸지 않고 기존 `POST /cmd/log`의 UUID 멱등성을 사용한다. TUI의 자체 오프라인 스풀은 없다.

- **로컬 저장:** `quicksilver-outbox` IndexedDB 저장소에 origin별 항목을 둔다. 키는 `server|log-id`이고, 항목은 제출 시 고정한 정확한 payload EDN·서버 origin·날짜·상태·시도 횟수·마지막 오류·시각을 담는다. payload는 UUIDv7·`at`·`tz`·`kind`·`body`·선택 props를 포함해 다시 쓰지 않는다.
- **제출 순서:** 한 줄 제출은 payload를 먼저 고정하고 IndexedDB 트랜잭션을 완료한다. 그 전에는 "저장됨"을 표시하지 않는다. 완료 뒤 정확한 EDN을 `POST /cmd/log`로 보내고, 201 inserted 또는 동일 UUID의 200 skipped를 서버 확인으로 받은 뒤 대기열에서 제거한다. `entries`는 비어 있어도 되지만 `inserted + skipped > 0`이어야 한다.
- **실패:** 로컬 저장 실패는 원문을 유지하고 오류를 표시하며 성공으로 표시하지 않는다. 네트워크 단절·타임아웃·5xx는 자동 3회 제한 재시도와 수동 재시도를 제공한다. 401/403은 자동 재시도를 멈추고 재인증 뒤 같은 항목을 재시도한다. 다른 4xx와 malformed 응답은 원문과 오류를 보존하고 자동 재시도하지 않는다.
- **서버 격리·자격:** 현재 origin의 대기열만 읽고 전송한다. 다른 서버로 항목을 자동 전송하지 않는다. 토큰·API 응답·인증 헤더는 IndexedDB·서비스 워커 캐시·대기열 payload에 넣지 않는다.
- **다중 탭·업데이트:** 같은 origin의 탭은 대기열을 공유한다. Web Locks로 flush를 직렬화하고 BroadcastChannel로 변경·ACK를 전파한다. ACK를 받은 다른 탭은 자신의 같은 항목 초안만 정리한다. 앱 재시작·서비스 워커 갱신 뒤에도 IndexedDB 항목은 유지한다. **초안은 서버 ACK 전까지 유지**하며, ACK는 현재 초안이 아직 같은 제출일 때만 비운다. 앱이 닫히면 초안 입력값은 사라질 수 있지만 대기열 항목의 원문은 남는다.
- **정적 셸:** 서비스 워커는 버전별 정적 셸(HTML, 버전 쿼리가 붙은 CSS/JS, manifest, 아이콘, 정적 지식)만 캐시한다. `/sys`·`/q`·`/cmd`, `Authorization` 요청, POST는 캐시하지 않는다. 탐색 요청은 정적 셸로 폴백한다. 오프라인 Today/Resume 조회는 제공하지 않는다.
- **설치 자산:** manifest의 `start_url`은 Today, Capture 바로가기는 `/?view=capture`다. 앱 시작 뒤 Capture 입력에 포커스한다. 설치·오프라인 기록·대기열·재인증·기기 데이터 삭제 경고·확인 화면은 [운영](operations.md#13-웹-워크벤치-미리보기검증tls-same-origin)을 따른다.

### 2.2.3 Calendar·Effort·Horizon 읽기 (`TX-037`)

M5 탐색은 M4의 읽기 API를 그대로 소비하는 클라이언트 계약이다. 새 HTTP 경로·DB 스키마·admin 권한을 추가하지 않으며 웹은 admin 토큰을 받지 않는다.

- **Calendar:** Day는 `GET /q/day/:day?tz=<zone>&include-retroactive=true`, Week는 선택한 현지 날짜가 속한 월요일–일요일 일곱 날짜의 같은 day view를 조회한다. 주 경계는 현지 날짜이고 날짜 키로 합친다. 응답은 요청 ID가 현재 요청과 같을 때만 적용하며, 일부 날짜 실패는 성공한 날짜를 보존하고 실패 날짜·오류를 따로 표시한다. 비어 있는 날짜는 가용 시간·미수행의 증거가 아니다.
- **선택·복귀:** Calendar는 날짜·Day/Week·선택한 `:log/id`를 세션에 유지한다. 기록 선택은 본문·시간·기록일·적재일·원본 `:log/tz`·출처 기록 ID와 본문에서 파생한 앵커 지칭을 보여준다. Effort로 이동할 때 원래 날짜·선택을 세션의 `:calendar/return`에 두고, Effort에서 관련 기록을 열거나 "원래 날짜로 돌아가기"를 선택하면 같은 날짜·기록을 다시 불러와 선택 행으로 스크롤·포커스한다.
- **Effort:** `GET /q/anchors?status=all&limit=200`, `GET /q/anchors/:id`, `GET /q/resolve`, `GET /q/refs?id=…&include-absorbed=true&limit=200`만 읽는다. 모든 앵커를 프로젝트로 분류하지 않으며 상태·태그·병합 대상·대표·퇴역·병합 이전 지칭을 그대로 표시한다. `/q/resolve`가 모호하면 자동 선택하지 않고 `/q/refs`의 후보를 표시하며, 사용자가 고른 뒤에만 상세를 읽는다. 해석 출처와 리다이렉트 체인을 보여주고 병합·보관·퇴역·분류 명령은 제공하지 않는다.
- **Horizon:** `GET /q/horizon?lens=work|review|all`과 `GET /q/ttt/queue`의 서버 투영만 표시한다. tier·rank·state·rule·flags·due-at을 바꾸지 않으며 admin 명령·TTT 전이·외부 캘린더 연동을 노출하지 않는다.
- **Resume:** 기존 `/q/logs`의 `:planning/resume`·`:planning/outcome`·`:planning/spent-min`·`:planning/action-kind`·`:planning/action`만 파생한다. 출처·시각·대상·조회 범위를 보여주고 재개 메모와 미완료/미착수 기록을 구분하며 자동 완료·이월을 하지 않는다.
- **자격·내비게이션:** 탐색 읽기는 `:read` 자격이 필요하다. 읽기 토큰이 없으면 API를 호출하지 않고 모드별 안내와 연결 설정만 표시한다. 데스크톱은 48px 활동 막대의 여섯 목적지와 260px 보조 사이드바, 모바일은 상단 Calendar/Effort/Horizon 44px 전환과 하단 Today/Capture/Resume 세 동작을 쓴다. Timeline은 Today 안에 머물며 Atlas는 M5에서 숨김·보류다.
- **테스트 경계:** 브라우저 테스트가 disposable 서버에 앵커·TTT 사실을 준비할 때만 임시 디렉터리의 fixture 전용 admin 토큰을 사용한다. 웹 앱·브라우저 저장소·사용자 입력에는 admin 토큰이 들어가지 않는다.

### 2.3 식별자와 일일 포매터

- `:log/id`는 단일 UUID 타입(16바이트, EDN `#uuid`). ID를 생략하면 정규화에서 RFC 9562 UUIDv7을 생성하며, 재전송은 최초 ID를 재사용한다.
- `migration-id`는 고정 네임스페이스 `d7d802c6-08a9-4dac-ba4f-07f961bd5c88`에서 출처와 원본 키(또는 내용 해시)를 길이로 구분해 결정론적 UUIDv5를 만든다. 원본 메타는 `:log/props`의 `:import/source`, `:import/key`에 보존한다. 날짜 단위 기록은 현지 `00:00:00`과 `:valid/precision :day`로 표현한다.
- `day->view-model`의 EDN IR은 `:entries`·`:checkpoints`를 나누고 현지 시각(`HH:mm` 또는 `:day`), 기록 시간대·뷰와의 차이, 정렬된 태그, 소급 여부·적재 날짜를 보존한다. 소급 여부는 기록 시간대에서 발생일과 적재일이 다른지로 판정한다.
- `render-md`는 `- HH:mm 본문` 또는 `- [day] 본문`으로 렌더링하고 다른 시간대는 `(<tz>)`, 소급은 `(recorded YYYY-MM-DD)`를 붙인다. `format-day->md`는 위 두 단계를 합성한다.

### 2.4 공통 규약 (`components/proto`)

[`quicksilver.proto.api`](../components/proto/src/quicksilver/proto/api.cljc)는 Malli만 의존하는 `.cljc` 경계다. `non-blank-string`, `iso-day`, `iana-tz`, `timestamp`, `tags`, `props-schema`는 각각 비공백 문자열, `YYYY-MM-DD` 형태, IANA 시간대, 유효 시점, 키워드 집합, 키워드 기반 자유 속성 맵의 스키마다. `iana-tz?`, `zoned-day`, `local-hm`은 호스트의 기본 시간대에 의존하지 않는다. 기존 로그의 공개 API와 일일 IR/렌더링 위치는 그대로 유지한다.

- `ok`는 `{:ok true :data ...}`(선택 `:meta`), `err`는 `{:ok false :error {:code ... :message ... :details {...}}}`를 만든다. `result-envelope`는 데이터 스키마를 받아 봉투 스키마를 조립한다. 도메인 `error-code`는 `:qs/invalid-input`, `:qs/not-found`, `:qs/conflict`, `:qs/internal`이며 HTTP의 오류 코드와는 별개다.
- `normalize-props`는 `nil`을 빈 맵으로 바꾸고 유효한 맵의 값을 그대로 보존한다. 잘못된 값의 `:error :details :validation`에는 Malli 메시지가 담긴다. `summarize-props`는 맵 모음에서 키별 `{:count N :types {...}}`를 계산한다.

### 2.5 지시체와 지칭 (`components/entity`)

[`quicksilver.entity.api`](../components/entity/src/quicksilver/entity/api.cljc)의 `anchor`(`Anchor`)와 `desig`(`Desig`)는 정체성과 이름을 분리한다. 정체성은 RFC 9562 UUIDv7이며 여러 기호가 같은 지시체를 가리킬 수 있다. `:anchor/kind`는 1급 속성으로 도입하지 않는다.

| 형식 | 필수 및 선택 필드 |
|---|---|
| `Anchor` | `:anchor/id`, `:anchor/status`(`:active`/`:merged`/`:archived`), `:anchor/created-at`, `:anchor/updated-at`. `:anchor/merged-into`는 `:merged`일 때만 필수이며 자기 ID와 달라야 한다. `:anchor/tags`, `:anchor/props`는 선택. |
| `AnchorInput` | 선택 `:anchor/id`, `:anchor/tags`, `:anchor/props`. `normalize-anchor`는 받은 `now`로 두 시점을 설정하고 `:active`에서 시작한다. ID는 생략 시 생성한다. |
| `Desig` | `:desig/id`·`:desig/target`(UUIDv7), `:desig/scheme`, `:desig/value`(원문), `:desig/norm`(정규화 비교 키), `:desig/primary?`, `:desig/valid-from`. `:desig/retired-at`, `:desig/props`는 선택이며, 퇴역 지칭은 대표일 수 없다. |
| `DesigInput` | 필수 `:desig/target`, `:desig/scheme`, `:desig/value`; 선택 `:desig/id`, `:desig/primary?`(기본 `false`), `:desig/props`. `normalize-desig`는 비교 키와 `now` 기준 유효 시작 시각을 확정한다. ID는 생략 시 생성한다. |

| 스킴 | `:desig/norm` | 유일성 |
|---|---|---|
| `:code` | `trim` → 대문자. 2~64자, `^[A-Z][A-Z0-9]*(?:[-_][A-Z0-9]+)*$`이며 숫자나 `-`/`_`가 하나 이상 필요하다. `AL-0014`, `QS-1`, `ROBO-2027-A1`, `Q42`, `P101`, `QS-CORE`는 허용하고, 일반 영문 단어·표준 UUID·내부 공백은 거부한다. | 활성·퇴역 모두 전역 유일 |
| `:handle` | `trim` → 선행 `@` 하나 제거 → 소문자. `^[a-z0-9][a-z0-9._-]{0,62}$` | 활성만 전역 유일 |
| `:uri` | `trim` → 스킴·호스트만 소문자. `^[a-z][a-z0-9+.-]*://\S+$`; 경로·쿼리는 원문을 유지한다. 외부 약포인터로만 취급한다. | 활성만 전역 유일 |
| `:label`, `:nick` | `trim` → 연속 공백 축약 → 소문자, 비공백 필수 | 비유일 |

- UUID는 직접 ID, `@...`는 핸들, `scheme://...`는 URI로 해석한다. 구분자가 있는 코드 또는 영문자+숫자는 코드 → 핸들 → 레이블 → 별명 순서, 나머지는 핸들 → 코드 → 레이블 → 별명 순서로 찾는다. 각 스킴에서 활성 매칭이 먼저이고, 없으면 최신 퇴역 매칭을 사용한다. 동시각 다중 매칭이나 선택 범위 내 다중 레이블·별명은 `:ambiguous`다.
- `resolve-sign`의 `ResolveResult`는 `{:status ... :anchor ... :matched-desig ... :redirect-chain [...] :via ...}`다. `:resolved`/`:redirected`의 체인은 원소속에서 최종 비병합 앵커까지의 UUID들을 담는다. `:via`는 `:direct-id`, `:active`, `:retired-desig`, `:merged-anchor` 중 하나다. `:ambiguous`/`:not-found`에는 빈 체인과 `nil` 필드를 반환한다. 순환·끊어진 병합·16홉 초과는 `:qs/internal`이다.
- `extract-mentions`는 본문 문자열에서 파생 언급 키 집합을 계산하는 순수 함수다. URL을 먼저 마스킹하고 이메일을 배제하며, 활성 `@handle`과 **원문 대문자**의 유연한 `:code`만 `"handle:<norm>"`·`"code:<norm>"`으로 수집한다. 한국어 조사와 문장부호는 경계에서 분리하고 소문자 산문·UUID는 수집하지 않는다. 이 결과는 저장소의 Derived 인덱스이며 로그 입력 계약·Primary 스냅샷의 필드가 아니다.

### 2.6 확정 시간 전이 (`components/ttt`)

[`quicksilver.ttt.api`](../components/ttt/src/quicksilver/ttt/api.cljc)는 `proto`만 참조하는 순수 `.cljc` 계약이다. 모든 계획 함수에 `now`와 규칙표를 주입하며 전역 시각 호출이나 I/O를 하지 않는다.

- `TttState`는 `:inbox`, `:active`, `:snoozed`, `:sealed`, `:archived`다. `TttFact`의 필수 필드는 `:ttt/target`(UUID), `:ttt/state`, `:ttt/rule`(키워드), `:ttt/entered-at`, `:ttt/touched-at`이다. 선택 필드는 `:ttt/props`(`proto/Props`)와 `:ttt/until`(시점)이다. `:snoozed`에는 `:ttt/until`이 필수이고 두 종단 상태에는 금지된다. `TttRecord`만 선택 Derived `:ttt/due-at`을 더 가질 수 있다. `:paused`와 `:dwell-ms`는 보류한다.
- `TttRuleSet`은 `{rule-id {state StateRule}}`이다. `StateRule`은 선택 `:on-idle-days`·`:on-age-days`(1–3650), `:on-until?`·`:immutable?`(불리언), `:to`(활성 트리거가 있으면 필수)를 갖는다. `compute-due-at`은 `touched-at + idle`, `entered-at + age`, 명시 `until` 중 적용 가능한 최솟값을 계산한다(1일 = 24시간). 후보나 목적 상태가 없거나 종단 상태이면 `nil`이다.

| 기본 규칙 | `:inbox` | `:active` | `:snoozed` | `:sealed` | `:archived` |
|---|---|---|---|---|---|
| `:rule/effort` | 30일 유휴 → `:archived` | 90일 유휴 → `:archived` | `until` → `:active` | `:immutable? true` | 전이 없음 |
| `:rule/manual` | 전이 없음 | 전이 없음 | `until` → `:active` | `:immutable? true` | 전이 없음 |

- `plan-set`은 `{:state ... :rule ... :until ... :props ...}`를 검증하고 정본 시각 두 개를 `now`로 초기화한다. `plan-transition`은 `{:to ... :rule ... :until ... :unseal? ... :props ...}`를 받으며 생략한 규칙과 속성은 보존한다. `:sealed`에서 `:unseal? true` 없이 전이하면 `:qs/conflict`; 종단 진입은 `:ttt/until`을 제거한다. 신규·전이 `:snoozed`는 `until > now`가 필수지만 복원하는 정본의 만료된 스누즈는 유효하다. `plan-touch`는 `:inbox`·`:active`에서만 `:ttt/touched-at`을 바꾼다. 세 계획 함수는 `proto/ok`로 감싼 `TttRecord` 또는 `proto/err`를 반환한다.
- `plan-janitor-tick`은 각 `{:record TttRecord :last-mention-at ...}`의 현재 규칙을 다시 평가해 0 또는 1홉을 계획한다. 동일 마감의 우선순위는 `until` → `age` → `idle`이다. 유휴 만료가 원인이고 최신 언급이 더 최근이며 언급 기준 유휴 만료가 `now`를 넘으면 `:extend`(`:recent-mention`)로 `touched-at`만 끌어올린다. 다른 트리거의 마감은 움직이지 않는다. 일반 전이는 `:transition`, `:from`, `:to`, `:reason`(`:idle-expired`/`:age-expired`/`:until-reached`)을 담는다. 두 계획 모두 `:next-record`가 있다.

### 2.7 읽기 시야 투영 (`components/horizon`)

[`quicksilver.horizon.api`](../components/horizon/src/quicksilver/horizon/api.cljc)는 저장소에 쓰지 않는 순수 `.cljc` 렌즈다. `EntityFacts`에는 `:entity/id`, `:ttt/state`·`:ttt/entered-at`·`:ttt/touched-at`이 필수이고, `:ttt/rule`·`:ttt/until`·`:ttt/due-at`, `:facts/tags`·`:facts/last-mention-at`·`:facts/mention-count-30d`·`:facts/display-sign`은 선택이다.

- `project-entity facts now policy`는 `effective-touched-at = max(touched-at, last-mention-at)`을 사용한다. `idle-days`와 `age-days`는 24시간 단위의 경과 일수(소수점 버림, 최소 0)이고 `due-in-days`는 부호 있는 소수 일수(마감 없음은 `nil`)이다. 산출 행은 사실과 이 메트릭에 `:tier`, `:rank`, `:visible?`, `:flags`를 더한다. 순위는 `:focus` → `:surface` → `:horizon` → `:reference` → `:deep`(1–5)이다.
- `LensPolicy`는 `:lens/id`, `:lens/desc`, `:lens/rules`, `:lens/default`, `:lens/show`, 선택 `:lens/wip-max`를 갖는다. `LensRule`의 `:when`은 `:states`, `:rule`, `:tags-all`, 그리고 `:idle-days`·`:age-days`·`:due-in-days`·`:mention-count-30d`의 양 끝 포함 `{:min n :max n}` 범위를 AND로 결합한다. 처음 일치한 규칙의 `:tier`·`:flags`를 사용하며, 불일치 시 기본 tier·빈 플래그 집합을 쓴다. `:lens/show`가 가시성을 정한다.
- 내장 `:lens/work`는 WIP 3, 활성 14일 유휴 `:cooling`, 최근 30일 언급 0건인 유휴 활성 `:zombie`, 3일 이상 머무른 inbox `:stale`을 제공한다. `:lens/review`는 지금부터 7일 이내 마감 `:expiring-soon`을 우선하고 inbox `:needs-triage`와 활성 10일 유휴 `:cooling`/`:zombie`를 표시한다. `:lens/all`은 다섯 계층을 모두 보여 준다.
- `project-horizon`은 `{:items [...] :summary {...}}`를 반환한다. 항목은 `[rank idle-days (str entity-id)]` 오름차순이다. 기본은 가시 항목만 반환하며 `:include-hidden? true`는 숨겨진 행도 보인다. 요약(`:lens-id`, `:total`, `:visible`, `:counts-by-tier`, `:focus-wip`, `:wip-max`, `:wip-overflow?`, `:flagged-count`)은 항상 전체 투영을 센다. WIP 한도를 초과할 때만 `:wip-overflow?`가 참이다.

### 2.8 비인간 Aux 원장 (`components/evt`)

[`quicksilver.evt.api`](../components/evt/src/quicksilver/evt/api.cljc)는 `id`·`proto`만 의존하는 순수 `.cljc` 계약이다. I/O·DB·전역 시각 호출을 포함하지 않는다.

- `EvtKind`는 네임스페이스가 있는 키워드다(`:ops/ttt-tick`, `:sim/run-finished`, `:ingest/git-commit`, `:diag/sil-crash`). `Evt`는 `:evt/id`(UUID), `:evt/at`·`:evt/sys-at`(시점), `:evt/kind`, `:evt/source`·`:evt/summary`(비공백 문자열)가 필수이며 `:evt/refs`(UUID 집합), `:evt/run`(UUID), `:evt/pinned?`(불리언), `:evt/props`(`proto/Props`)는 선택이다.
- `EvtInput`은 위 입력 필드에 선택 `:evt/id`·`:evt/dedupe-key`(비공백, 저장 금지)·`:evt/at`을 더하지만 `:evt/sys-at`은 받지 않는다. `normalize-evt input {:keys [now new-id]}`는 `now`를 주입받아 `:evt/at` 기본값과 `:evt/sys-at`을 설정하고, 누락된 ID를 `new-id`/UUIDv7로 보완한다. `:evt/dedupe-key`가 있으면 전용 네임스페이스 `3bbf0279-cfc9-5719-b82f-e57e9525af21`의 UUIDv5(`<ns>/<name>|<source>|<dedupe-key>`)를 사용한다. 결과는 `proto/result-envelope`의 `Evt` 또는 `proto/err`다.
- `sort-events`는 `:evt/at` → `:evt/sys-at` → `(str :evt/id)` 오름차순이다. 기본 정책표는 `:ops/*` → `{:archive :zst :retain-days 365}`, `:sim/*` → `{:archive :zst :retain-days nil}`, `:ingest/*` → `{:archive :none :retain-days 180}`, `:diag/*` → 30일, `:default` → 90일이다. `resolve-policy`는 정확한 종류 → `:ns/*` → `:default` 순이다.
- `plan-evt-gc`는 `{:now :scanned :keep-count :protected-by-pin :protected-by-ref :archive-required :delete-ids :items}`를 반환한다. 각 항목은 `{:evt-id :kind :disposition :expires-at}`이며 `:disposition`은 `:protected-pin`, `:protected-ref`, `:keep`, `:archive-required`, `:delete` 중 하나다. 만료는 `:evt/at + retain-days×24h ≤ now`이며 `retain-days nil`은 만료되지 않는다. 핀·참조가 우선이고, 만료된 `:zst` 이벤트는 `:allow-purge-archived? true` 없이는 `:archive-required`, `:none`은 `:delete`다. 모든 수치는 이벤트를 정확히 한 번 분류한다.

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
| `:log/mention-keys` | `:db.type/string`, `:db.cardinality/many` | Derived 언급 인덱스. `append-log!`·`append-logs!`·`import-edn!`에서 본문으로 계산하고 공개 조회·Primary 스냅샷에서는 제외한다. |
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
{:version 1 :exported-at inst :logs [...] :days [...] :anchors [...] :desigs [...] :ttts [...]}
;; import-edn! — 기존 로그/일일 실체 처리 요약 유지
{:ok true :data {:logs {:inserted N :skipped M} :days {:restored K}} :meta {:tx-id tx}}
```

- 적재는 기존 ID와 같은 배치의 중복 ID를 덮어쓰지 않고 `:skipped`로 센다. `:entries`는 이번에 새로 적재한 정규화 로그만 담는다. 배치 검증 실패의 `:details`에는 첫 실패의 `:index`와 `:entry-error`가 들어간다.
- `set-day-focus!`는 `:day/key` 기준으로 제자리 갱신한다. 철회는 `:day/focus`만 제거하며 갱신을 `:log/*`에 기록하지 않는다.
- `get-day-view`는 해당 `:log/day`의 로그를 타임라인 순서로 나눈다. `:day-entity`는 해당 일자 실체 또는 `nil`이다. `:include-retroactive?`가 참이면 뷰 시간대 기준 적재일은 조회일과 같지만 `:log/day`는 다른 로그를 `:retroactive-recorded`에 담는다(기본 `[]`).

### 3.1 앵커·지칭 영속과 전이

| 속성 | Datalevin 타입·규약 |
|---|---|
| `:anchor/id`, `:desig/id` | `:db.type/uuid`, `:db.unique/identity` |
| `:anchor/merged-into`, `:desig/target` | `:db.type/uuid` 값(비-ref). 복원은 참조의 적재 순서에 의존하지 않는다. |
| `:anchor/status`, `:desig/scheme` | `:db.type/keyword`; 도메인 열거형 준수 |
| `:anchor/created-at`, `:anchor/updated-at`, `:desig/valid-from`, `:desig/retired-at` | `:db.type/instant` |
| `:anchor/tags`, `:anchor/props`, `:desig/props` | EDN 값. 태그가 없을 때와 명시된 빈 집합을 구분한다. |
| `:desig/value`, `:desig/norm`, `:desig/primary?` | 원문·비교 키는 문자열(`:desig/value`는 `:db/fulltext true`), 대표 속성은 불리언. |
| `:desig/unique-key` | `:db.type/string`, `:db.unique/value`. `code:<norm>`은 퇴역 뒤에도 유지하고 `handle:<norm>`·`uri:<norm>`은 활성일 때만 둔다. 레이블·별명에는 없다. |

- `create-anchor!`는 `AnchorInput`에 선택 `:desigs` 벡터를 받아 한 트랜잭션에서 원자 생성한다. 초기 지칭의 대상은 새 앵커다. 유효성·유일성 실패 시 앵커와 모든 초기 지칭을 남기지 않는다. 스킴별 첫 지칭은 대표를 명시하지 않으면 자동 승격하며, 명시 `false`는 유지한다.
- `add-desig!`에 `DesigInput`을 넘긴다. 대상이 없으면 `:qs/not-found`, 병합된 앵커이거나 예약 키가 충돌하면 `:qs/conflict`다. `:desig/primary? true` 추가 및 `set-primary-desig!`는 같은 `(target, scheme)`의 기존 활성 대표를 원자적으로 강등한다. `retire-desig!`는 퇴역 시각을 기록하고 대표를 해제하며 핸들·URI 예약만 철회한다. 퇴역 지칭을 재승격할 수 없다.
- `archive-anchor!` / `unarchive-anchor!`는 `:active` ↔ `:archived`만 전이한다. 보관된 앵커의 지칭은 **활성**을 유지한다. `merge-anchor!`는 서로 다른 두 활성 앵커만 받으며, 소스 상태·병합 포인터 갱신과 소스의 활성 지칭 퇴역을 한 트랜잭션에 묶는다. 지칭의 원래 `:desig/target`, 기존 퇴역 이력, 대상 앵커의 태그·속성은 그대로 보존한다.
- 쓰기 성공은 해당 앵커 또는 지칭을 `:data`에, `:tx-id`를 `:meta`에 담는다. `get-anchor`는 원본 앵커 또는 `nil`, `list-anchors`는 생성 시각·ID 순 벡터를 반환한다. `get-anchor-with-desigs`는 `{:anchor ... :desigs [...] :absorbed-desigs [...]}`로 원소속과 직접·간접 흡수 이력을 구분한다. `resolve-sign`은 §2.5 규칙을 적용한다. 파생 유일 키는 공개 레코드에 포함하지 않는다.

### 3.2 Primary 스냅샷과 복원

- 버전 `1`은 열린 최상위 EDN 맵이다. 정규화 로그·일일 실체·앵커·지칭·확정 시간 전이 사실을 동일 읽기 시점에서 내보낸다. `:logs`는 §2.1 타임라인, `:days`는 `:day/key`, `:anchors`는 `:anchor/created-at` → 문자열 ID, `:desigs`는 `:desig/valid-from` → 문자열 ID 순으로 정렬한다. 최상위 `:ttts`는 `(str :ttt/target)` 순의 `TttFact` 벡터다. 파생 `:desig/unique-key`·`:log/mention-keys`·`:ttt/due-at`, 검색 인덱스, Aux `:evt/*` 원장은 포함하지 않는다.
- `import-edn!`은 `:log/sys-at`을 보존하고 기존 `:log/id`를 건너뛴다. 동일 앵커·지칭·TTT 사실은 재적재해도 중복되지 않으며 같은 ID에 내용이 다르면 거부한다. 일일 실체의 선택 `:day/props`도 스냅샷과 복원에서 보존한다. `:ttts`는 대상 존재와 상태 정합성을 확인한 후 동일 트랜잭션에 적재한다. `:desig/unique-key`·`:log/mention-keys`·`:ttt/due-at`은 원본 사실에서 재계산한다. 큐 복원에는 기본 규칙을 쓰며, 별도 정책은 `import-edn!`·`restore-edn-to-empty-dir!`·`drill-backup-edn!`의 `:rules` 옵션으로 주입할 수 있다. 해당 규칙이 없더라도 사실은 보존되며, 정책을 확보한 뒤 마감만 재계산할 수 있다.
- 빈 DB 복원 도구는 비빈 대상 디렉터리를 거부하고, 제공된 `.sha256`이 일치하지 않으면 DB를 열기 전에 실패한다. 드릴은 `:exported-at`을 제외한 맵 전체를 비교한다. `TX-021`의 미포함 `:anchors`·`:desigs`와 `TX-021`~`TX-026`의 미포함 `:ttts`는 빈 벡터 `[]`로 복원하고 동치 비교에서도 빈 벡터로 취급한다.

### 3.3 언급 역추적과 Derived 재구축

- `append-log!`·`append-logs!`·`import-edn!`은 `:log/body`의 `extract-mentions` 결과를 `:log/mention-keys`에 저장한다. 응답 로그·`query-logs`·`get-day-view`·Primary 스냅샷에는 이 파생 속성을 노출하지 않는다. 복원된 DB는 각 `:logs` 본문에서 인덱스를 다시 계산한다.
- `rebuild-mentions!`는 전체 로그를 스캔해 기존 인덱스와 현재 계산 결과의 차분만 트랜잭션으로 반영하고 `{:scanned N :updated M}`을 반환한다. 변경이 없으면 M은 0이다.
- `find-refs-for-anchor`는 `id` 또는 `sign`·`scheme`으로 최종 정본 앵커를 찾고, `include-absorbed?`가 기본 `true`일 때 흡수된 과거 앵커의 `:code`·`:handle` 지칭도 수집한다. `:not-found`는 `:qs/not-found`, 모호함은 후보를 `:details :candidates`에 담은 `:qs/conflict`다. 성공 반환은 `{:resolution ResolveResult :keys [...] :logs [...] :count N}`이다.
- `:code` 키는 영구 유일하므로 전 기간 매칭한다. `:handle` 키의 역사적 소유 앵커가 하나이면 전 기간 매칭하고, 둘 이상이면 소유 구간(최초 소유자 `(-∞, retired-at)`, 후속 소유자 `[valid-from, retired-at 또는 +∞)`)으로 `:log/at`을 필터링한다. 결과는 타임라인 순 중복 제거 뒤 선택적 `:day`·`:limit`을 적용한다.

### 3.4 TTT 영속·AVET 글로벌 큐·Janitor

- TTT는 별도 자원 ID를 만들지 않고 기존 앵커 행에 직교 부착된다. `:ttt/state`·`:ttt/rule`은 키워드, `:ttt/entered-at`·`:ttt/touched-at`·`:ttt/until`·`:ttt/due-at`은 Datalevin 시점, `:ttt/props`는 EDN 값이다. `:ttt/target`은 해당 앵커 UUID를 값으로 읽어 구성한다. 앵커 공개 레코드에는 TTT 필드가 섞이지 않는다.
- `set-ttt!`·`transition-ttt!`·`touch-ttt!` 성공은 `TttRecord`와 `:meta :tx-id`를 반환한다. 대상 앵커가 없으면 `:qs/not-found`, 병합된 앵커는 `:qs/conflict`이고, 부착 사실이 없는 전이·터치도 `:qs/not-found`다. 봉인된 사실은 `set-ttt!`로 덮어쓰지 못하고 명시 전이해야 한다. `get-ttt`는 해당 `TttRecord` 또는 `nil`을 반환한다.
- 앵커 보관은 부착 TTT를 `:archived`로 바꾸고, 보관 해제는 `:active`로 되돌린다. 양쪽 모두 두 TTT 시각을 갱신하고 마감을 철회하거나 다시 계산한다. 병합은 대상 행을 건드리지 않고 소스 지칭 전이와 함께 소스의 부착 일정을 종단화하여 `:ttt/until`·`:ttt/due-at`을 물리 철회한다. 역방향으로 TTT가 `:archived`에 진입하면 앵커를 보관하고, `:inbox`·`:active`·`:snoozed`로 재개하면 앵커를 활성화한다. `:sealed` 자체는 앵커 보관 여부를 바꾸지 않는다. 상태 전이와 `:anchor/updated-at`은 같은 트랜잭션에 들어간다.
- `query-ttt-queue`는 `:ttt/due-at`의 AVET 범위를 사용한다. `:as-of`가 있으면 그 시점까지(동일 시각 포함), 없으면 예정된 마감 전체를 조회한다. 마감·문자열 대상 UUID 순서로 정렬한 뒤 선택적 `:limit`을 적용한다. 종단·병합 상태는 마감 다톰을 남기지 않는다. `recompute-due-at!`은 `{:rules ...}`로 전체 부착 사실의 마감 차분만 쓰거나 철회하고 `{:scanned N :updated M}`을 반환한다.
- `run-ttt-tick!`은 `{:now ... :rules ... :dry-run? ... :limit ...}`를 받는다. 기본 `:dry-run? true`는 읽기만 하며 **명시 `false`만** 도래 조회·언급 보호 평가·전이/연장 커밋을 한 쓰기 트랜잭션에서 수행한다. `TickReport`는 `{:mode :dry-run|:apply :now ... :checked N :transitioned M :extended K :items [...]}`이며 미리보기에서도 계획 수를 센다. 명시 적용에서 `transitioned + extended > 0`이면 같은 트랜잭션에 `:ops/ttt-tick` 이벤트 1건을 기록하고 `:evt-id`를 더한다. 미리보기·변경 0건은 `:evt-id`와 이벤트를 만들지 않는다. 추출된 언급의 `:log/at`을 기준으로 보호하되 `now` 이후는 제외한다. 로그 적재는 `:ttt/touched-at`을 쓰지 않는다.
- `collect-entity-facts`는 `{:now ... :include-archived? ...}`로 비병합 앵커의 순수 EDN 벡터를 읽는다. 보관 포함은 명시 `true`이며, 미부착 앵커는 상태·생성/갱신 시각으로 대체한다. 표시 기호는 활성 `@handle` → `:code` → `:label` → UUID 순이고 스킴 내 대표가 우선이다. 태그와 TX-026 역추적(흡수 이력·핸들 소유 구간)을 사용한 최신 언급 및 `[now−30일, now]`의 중복 없는 로그 건수를 담는다. 저장소는 이 값을 투영하지 않으며 `components/horizon`을 참조하지 않는다.

### 3.5 Aux EVT 영속·GC 보호·분리 아카이브

- `:evt/*`는 별도 Aux 엔티티이며 Primary의 `.edn` 스냅샷에는 들어가지 않는다. Datalevin 속성은 `:evt/id`(UUID, 유일), `:evt/at`·`:evt/sys-at`(instant), `:evt/kind`(keyword), `:evt/source`·`:evt/summary`(문자열, 요약은 fulltext), `:evt/refs`(UUID cardinality-many), `:evt/run`(UUID), `:evt/pinned?`(boolean), `:evt/props`(EDN)이다. `:evt/dedupe-key`는 저장하지 않는다. `:day/props`는 GC 참조 스캔을 위한 선택 EDN 속성이다.
- `append-evt!`·`append-evts!`는 `EvtInput`을 정규화하고 같은 ID의 기존·배치 내 중복을 `:skipped`로 세어 `{:inserted N :skipped M :events [...]}`를 `proto/ok` 봉투로 반환한다. 검증된 `Evt`를 받으면 `:evt/sys-at`을 보존해 아카이브 복원에 쓴다. `get-evt`는 이벤트 또는 `nil`, `query-evts`는 `:kind`·`:kind-ns`·`:source`·`:ref`·`:run`·`:pinned?`·`:from`·`:to`·`:limit`을 AND로 적용해 정렬 벡터를 반환한다. `:from`/`:to`는 `:evt/at` 양 끝 포함이다.
- `set-evt-pinned!`은 이벤트의 `:evt/pinned?`를 승격·해제하고 갱신된 `Evt`와 `:meta :tx-id`를 반환한다. 미존재 이벤트는 `:qs/not-found`다.
- `run-evt-gc!`는 `{:now :policy :dry-run? :allow-purge-archived?}`를 받는다. `:dry-run?` 기본 `true`, `:allow-purge-archived?` 기본 `false`이며, dry-run은 DB를 변경하지 않는다. 먼저 `plan-evt-gc`로 만료 후보를 만들고, 후보가 있을 때만 Primary의 `:log/body` UUID 문자열과 `:log/props`·`:anchor/props`·`:day/props`·`:ttt/props`의 재귀 UUID/UUID 문자열을 스캔해 후보 ID와 교집합을 `protected-ids`로 넘긴다. 후보가 없으면 스캔하지 않는다. 반환은 계획의 `:now`·`:scanned`·`:keep-count`·`:protected-by-pin`·`:protected-by-ref`·`:archive-required`·`:delete-ids`·`:items`에 `:mode :dry-run|:apply`와 `:deleted N`을 더한다. Apply는 `:delete-ids`만 삭제하고 pin·참조·`:zst` 미승인 이벤트는 남긴다.
- `.edn.zst` 아카이브는 `export-evt-archive!`·`verify-evt-archive!`·`import-evt-archive!`가 담당한다. Export는 `:now`·`:kinds`·`:kind-ns`·`:from`/`:to`·`:force?` 필터를 적용하고 `{:version 1 :format :quicksilver/evt-archive :exported-at :filter {...} :count :events}`를 Zstandard(streaming)로 압축해 `<path>`와 `<path>.sha256`를 같은 디렉터리의 임시 파일에서 원자 게시한다. 두 파일은 POSIX `600`이며 기존 대상은 `:force? true` 없이 거부한다. 체크섬은 압축 파일 바이트의 SHA-256을 `<hex>  <basename>\n` 형식으로 기록한다.
- Verify는 선택 `.sha256`을 항상 검증하고 `:require-checksum? true`이면 사이드카를 요구하며, 압축을 풀어 EDN 1폼을 읽어 `:count`와 각 `Evt`를 검증한다. 1바이트 변조·사이드카 불일치·잘못된 봉투는 쓰기 전에 `:qs/invalid-input`으로 거부된다. Import는 검증 후 `append-evts!`로 멱등 적재하고 `{:inserted :skipped :count :sha256}`를 반환한다. Primary `export-snapshot`과 `drill-backup-edn!`은 EVT를 포함하지 않는다.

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

| 코드 | HTTP | 헤더 및 `:details` |
|---|---|---|
| `:qs/invalid-input` | `400` | 잘못된 본문·경로·쿼리·도메인 입력. 배치 오류는 `:index`, `:entry-error` 포함 |
| `:qs/unauthorized` | `401` | `WWW-Authenticate: Bearer realm="quicksilver"`; `:reason`은 `:missing-token` 또는 `:invalid-token`(형식 오류·불일치) |
| `:qs/unauthorized` | `403` | `WWW-Authenticate` 없음; `:reason :insufficient-role`, `:required-role`, `:current-role` |
| `:qs/not-found` | `404` | 리소스가 없거나 `GET /q/refs` 대상 해석 결과가 `:not-found` |
| `:qs/conflict` | `409` | 지칭 유일성·병합·상태 전이 충돌 또는 `/q/refs`의 `:ambiguous`; 후자는 `:details :candidates`를 포함 |
| `:qs/internal-error` | `500` | 서버·저장소 내부 예외. 스택트레이스 비노출 |

<a name="8-인증-및-권한-계약-m3"></a>

### 4.3 인증 헤더 및 권한 등급

- `Authorization: Bearer <token>`만 인정한다. 스킴은 대소문자를 구분하지 않는다. 인증 활성 상태의 보호 경로에서 헤더 없이 `?token=`만 보내면 `401`이다. 인증·권한은 등록된 엔드포인트에서 본문을 해석하기 전에 검사한다.
- `public`은 토큰 없이 허용, `authenticated`는 유효한 모든 역할 허용. `:read`는 `:read`·`:admin`, `:append`는 `:append`·`:admin`, `:admin`은 `:admin`만 허용한다.
- `:auth/mode`는 `:enabled` 또는 `:disabled`다. 무인증 개발 모드에서는 권한을 검사하지 않으며 `whoami`의 ID·역할은 `nil`이다. `health`와 `whoami`는 토큰 원문·해시를 반환하지 않는다. 기동 규칙은 [운영 런북](operations.md#2-서버-기동)을 따른다.

### 4.4 엔드포인트 일람

현재 서버가 등록하는 **37개** 경로다. TTT·시야 8경로는 `bases/server/routes_ttt.clj`, Aux EVT 6경로는 `bases/server/routes_evt.clj`에 분리되어 `routes.clj`가 합류시킨다.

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
| `GET` | `/q/resolve` | `:read` | 필수 `sign`; 선택 `scheme`(`code`/`handle`/`label`/`nick`/`uri`) | `200` | `resolve-sign`의 `ResolveResult`. `:not-found`·`:ambiguous`도 200 도메인 결과 |
| `GET` | `/q/anchors` | `:read` | 선택 `status`(`active`/`archived`/`merged`/`all`), `tag`, `limit` | `200` | 앵커 목록(생성 시각·ID 순). 기본 상태는 `all` |
| `GET` | `/q/anchors/:id` | `:read` | 경로 UUID | `200` / `404` | `get-anchor-with-desigs`의 `{:anchor :desigs :absorbed-desigs}` |
| `GET` | `/q/refs` | `:read` | `sign` 또는 `id` 중 정확히 하나; `scheme`, `day`, `limit`, `include-absorbed` | `200` / `400` / `404` / `409` | `find-refs-for-anchor`; 대상 없음은 404, 모호함은 후보와 함께 409 |
| `GET` | `/q/evts` | `:read` | 선택 `kind`, `kind-ns`, `source`, `ref`, `run`, `pinned=true|false`, `from`·`to`(RFC3339), `limit` | `200` / `400` | `query-evts`의 `{:events [...] :count N}` |
| `GET` | `/q/evts/:id` | `:read` | 경로 UUID | `200` / `400` / `404` | `get-evt`의 `Evt`. 미존재는 404 |
| `GET` | `/q/horizon` | `:read` | 선택 `lens`(`work`/`review`/`all`, 기본 `work`), `include-hidden`(기본 `false`), `include-archived`(기본 `true`), `as-of`(RFC3339) | `200` / `400` | `collect-entity-facts`와 `project-horizon`을 서버에서 조립한 `{:lens {:lens/id :lens/desc} :as-of :summary :items}` |
| `GET` | `/q/ttt/queue` | `:read` | 선택 `as-of`(RFC3339), `limit` | `200` / `400` | 도래 TTT 레코드와 `{:as-of :items :count}` |
| `GET` | `/q/ttt/:id` | `:read` | 경로 UUID | `200` / `400` / `404` | 부착된 `TttRecord`. 미부착·미존재는 404 |
| `POST` | `/cmd/log` | `:append` | `LogEntryInput` 1건 | `201` / `200` | `append-log!`: 신규 `201`, 스킵 `200` |
| `POST` | `/cmd/logs` | `:append` | `LogEntryInput` 벡터 | `201` / `200` | `append-logs!`: 한 건 이상 신규 `201`, 전부 스킵 `200` |
| `POST` | `/cmd/evt` | `:append` | `EvtInput` 1건 | `201` / `200` | `append-evt!`: 신규 `201`, 기존 ID 스킵 `200` (`{:inserted N :skipped M :events [...]}`) |
| `POST` | `/cmd/evts` | `:append` | `EvtInput` 벡터 | `201` / `200` | `append-evts!`: 신규가 있으면 `201`, 전부 스킵 `200` |
| `POST` | `/cmd/day-focus` | `:admin` | 필수 `:day/key`; 선택 `:day/focus`, `:day/tz`, `:now` | `200` | `set-day-focus!`: 갱신된 일일 실체. 초점 철회 가능 |
| `POST` | `/cmd/anchor` | `:admin` | `AnchorInput`과 선택 `:desigs` | `201` / `400` | 앵커·초기 지칭 원자 생성 |
| `POST` | `/cmd/anchor/archive` | `:admin` | `{:anchor/id ...}` | `200` / `400` / `404` / `409` | `archive-anchor!`; 지칭 활성 유지 |
| `POST` | `/cmd/anchor/unarchive` | `:admin` | `{:anchor/id ...}` | `200` / `400` / `404` / `409` | `unarchive-anchor!` |
| `POST` | `/cmd/anchor/merge` | `:admin` | `{:source-id ... :target-id ...}` | `200` / `400` / `404` / `409` | `merge-anchor!`; 원소속 지칭 퇴역 |
| `POST` | `/cmd/desig` | `:admin` | `DesigInput` | `201` / `400` / `404` / `409` | `add-desig!`; 대표 승격 시 기존 대표 강등 |
| `POST` | `/cmd/desig/retire` | `:admin` | `{:desig/id ...}` | `200` / `400` / `404` / `409` | `retire-desig!` |
| `POST` | `/cmd/desig/primary` | `:admin` | `{:desig/id ...}` | `200` / `400` / `404` / `409` | `set-primary-desig!` |
| `POST` | `/sys/rebuild-mentions` | `:admin` | — | `200` | `rebuild-mentions!`의 `{:scanned N :updated M}` |
| `POST` | `/cmd/ttt/set` | `:admin` | `:ttt/target`; `:ttt/state`, 선택 `:ttt/rule`(기본 `:rule/effort`), `:ttt/until`, `:ttt/props` | `200` / `400` / `404` / `409` | `set-ttt!`의 `TttRecord` |
| `POST` | `/cmd/ttt/transition` | `:admin` | `:ttt/target`; `:to`, 선택 `:rule`, `:until`, `:unseal?`, `:props` | `200` / `400` / `404` / `409` | `transition-ttt!`의 `TttRecord`. 봉인 보호 위반은 409 |
| `POST` | `/cmd/ttt/touch` | `:admin` | `:ttt/target` | `200` / `400` / `404` / `409` | `touch-ttt!`의 `TttRecord` |
| `POST` | `/sys/ttt/tick` | `:admin` | 선택 `{:dry-run? ... :as-of ... :limit ...}`; 바디 생략 시 미리보기 | `200` / `400` | `run-ttt-tick!`의 `TickReport`. `:dry-run?`은 명시 불리언이며 **미지정 기본 `true`** |
| `POST` | `/sys/ttt/recompute` | `:admin` | — | `200` | `recompute-due-at!`의 `{:scanned N :updated M}` |
| `POST` | `/cmd/evt/pin` | `:admin` | `{:evt/id uuid :pinned? boolean}` | `200` / `400` / `404` | `set-evt-pinned!`의 `Evt`. 미존재는 404 |
| `POST` | `/sys/evt/gc` | `:admin` | 바디 생략 가능; `{:dry-run? boolean :allow-purge-archived? boolean :as-of inst}` | `200` / `400` | `run-evt-gc!`의 `GcReport`. `:dry-run?`·`:allow-purge-archived?` 생략 시 각각 `true`·`false` |

- 하루 조회: `tz`는 IANA 시간대(기본 `"Asia/Seoul"`), `include-retroactive`는 `true`/`false` 문자열(기본 `false`).
- 로그 조회: `axis=valid`(`:log/at`, 기본) 또는 `axis=recorded`(`:log/sys-at`); `from`·`to`는 ISO-8601 양 끝 포함. `tags`는 쉼표로 구분하며 모두 일치해야 한다. `text`는 전문 검색, `limit`은 정렬 뒤 적용하는 양의 정수다.
- 지칭 조회: `GET /q/resolve`는 `sign` 없이 요청하면 400이며 `scheme`을 명시하면 그 스킴만 사용한다. `GET /q/refs`는 정확히 하나의 `sign`/`id`를 요구하고 `include-absorbed` 기본값은 `true`다. 변이형 `/q/resolve/:sign`은 존재하지 않는다.
- 시야·전이 조회: `GET /q/horizon`의 불리언 쿼리는 문자열 `true`/`false`만 허용하며 `"false"`를 truthy로 취급하지 않는다. `include-hidden=false`, `include-archived=true`가 기본이다. `POST /sys/ttt/tick`은 `:admin`만 호출할 수 있고 `:dry-run?` 생략·바디 생략 시 `true`다. 허용된 `:as-of`는 큐 조회와 미리보기·적용 모두에 같은 기준 시각을 쓴다. 응답의 `TickReport`는 `{:mode :dry-run|:apply :now :checked :transitioned :extended :items}`에 선택 `:evt-id`를 더한다.
- EVT 조회: `/q/evts`의 `pinned`는 문자열 `true`/`false`만 허용하고 잘못된 값은 400이다. `ref`·`run`은 UUID, `from`·`to`는 RFC3339이며 `from`/`to`는 `:evt/at` 양 끝 포함이다. `limit`은 정렬 후 적용하는 양의 정수다.
- EVT 변경: `/cmd/evt`·`/cmd/evts`는 불변 append-only이므로 `:append`가 허용된다. `/cmd/evt/pin`·`/sys/evt/gc`는 `:admin` 전용이다. `/sys/evt/gc`의 바디·필드 생략은 **Fail-Safe**로 각각 `:dry-run? true`, `:allow-purge-archived? false`이며, `:as-of`는 선택이다. `:zst` 이벤트는 `:allow-purge-archived? true` 없이 삭제되지 않는다.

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
| `qs anchor` | `new`는 `@...` 포지셔널을 핸들, 그 외를 코드로 해석하고 `--code`/`--handle`/`--label`/`--nick`/`--uri`/`--tag`를 지원한다. `new`·`archive`·`unarchive`·`merge`·`desig add|primary|retire`는 `:admin` 전용이며 비-UUID 대상은 먼저 `GET /q/resolve`로 해소한다. 해소 실패 시 `/cmd/*`를 호출하지 않고 종료 `1`; 가변 명령은 스풀을 사용하지 않는다. |
| `qs ref` | `GET /q/refs` 역추적. `--scheme`/`--day`/`--limit`/`--include-absorbed`와 `--resolve-only`를 지원한다. `--resolve-only`는 `GET /q/resolve`만 호출하고 실패 시 종료 `1`이다. `pretty`는 `:retired-desig`/`:merged-anchor`에서 리다이렉트 배너를 먼저 출력하고, `tsv`와 `edn`은 응답 데이터만 출력한다. |
| `qs horizon` | `GET /q/horizon`. `--lens work|review|all`(기본 `work`), `--all`(숨김 포함), `--include-archived true|false`(기본 `true`), `--as-of`(RFC3339)와 `pretty`/`edn`/`tsv`를 지원한다. `tsv`는 `tier`, `display_sign`, `state`, `idle_days`, `due_in_days`(`Locale/ROOT` 기준 `%.2f`, 마감 없음 `-`), `flags`(쉼표 연결), `entity_id`의 **7열 고정**이다. |
| `qs ttt` | 조회(`:read`): `show <sign-or-id>`, `queue [--as-of] [--limit]`. 변경(`:admin`): `set`, `move`, `touch`, `snooze`, `seal`, `unseal`, `tick`, `recompute`. 비-UUID 대상은 `GET /q/resolve`로 먼저 해소하며 실패 시 `/cmd/*` 호출 없이 종료 `1`, 가변 명령은 스풀에 적재하지 않는다. `--until YYYY-MM-DD`는 설정 `:tz`(미설정 시 시스템 TZ)의 로컬 자정을 UTC Instant로 확장하며 RFC3339는 그대로 검증·전달한다. `snooze`는 `--until`이 필수이고 `move`·`set`에서 `:snoozed`를 선택하면 같은 규칙을 적용한다. `tick`은 기본 미리보기이며 `[DRY-RUN]` 배너를 출력하고, `--apply`일 때만 `:dry-run? false`를 보낸다. |
| `qs evt` | `add`(`:append`): `--kind`, `--source`, `--summary`와 선택 `--at`, `--dedupe-key`, 반복 `--ref`, `--run`, `--pinned`, `--props`. UUID `--ref`는 `/q/resolve` 없이 직통 전송하고 비-UUID는 선해소한다. `ls`(`:read`): `--kind`, `--kind-ns`, `--source`, `--ref`, `--run`, `--pinned`, `--from`, `--to`, `--limit`, `--format pretty|edn|tsv`; `tsv`는 `at`, `kind`, `source`, `pinned`, `summary`, `evt_id`의 **6열 고정**이다. `show`·`pin`·`unpin`·`gc`는 UUID와 `pretty`/`edn`을 지원한다. `gc`는 기본 `[DRY-RUN]`이며 `--apply`일 때만 `:dry-run? false`, `--purge-archived`일 때만 `:allow-purge-archived? true`를 보낸다. 오프라인 스풀을 사용하지 않는다. |
| 종료 코드 | `0` 성공 · `1` 서버 오류(`4xx`/`5xx`), 연결·파일 작업 실패, 지칭 해소 실패 · `2` 인자·설정 오류 또는 백업 경로 충돌(`--force` 없음) · `3` `qs add` 연결 실패/`5xx`로 오프라인 스풀에 적재 |

- 체크섬 사이드카의 한 줄은 `<소문자 64자리 SHA-256>  <파일 basename>\n`이다(공백 두 개, UTF-8, `sha256sum -c` 호환). 해시는 파일에 쓰인 정확한 바이트를 대상으로 한다. 복원은 사이드카가 있으면 항상 검증하며, `--require-checksum`으로 존재까지 요구할 수 있다. [백업·복원 절차](operations.md#6-라이브-백업과-복원)를 참고한다.
- 스풀은 append-only `.ednl`이지만 `qs sync`가 성공 배치를 확인한 뒤 남은 미확정 엔트리만 원자적으로 재기록한다. 이때 같은 `:log/id`를 재전송하므로 서버가 이미 커밋한 기록은 `:skipped`로 처리된다. 손상 라인은 자동 삭제·보정하지 않으며 [운영 런북](operations.md#7-오프라인-스풀과-qs-sync)의 수동 복구 절차를 따른다.
