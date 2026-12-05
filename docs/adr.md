---
author: deepseek
---
# ADR

초기 결정을 기록한다. 번호는 고정하고, 뒤집힐 때는 새 ADR로 대체한다.

## ADR-0001 — envelope-first 이벤트 모델

**맥락.** 모든 기록은 포맷과 런타임보다 오래 살아야 한다. JSON 도구 생태계에 종속되지 않으면서, 사람과 기계가 같은 로그를 읽어야 한다.

**결정.** 최소 envelope를 둔다.

| 필드 | 의미 |
| --- | --- |
| `id` | UUIDv7 (시간 정렬) |
| `ts` | RFC 3339 |
| `type` | 이벤트 타입 + 스키마 버전, 예: `note.writen.v1` |
| `src` | 출처 클래스 (`human/*`, `collector/*`, `derived/*`) |
| `data` | payload |
| `at` | `occurred_at`, 실제 발생 시각 |
| `refs` | 단방향 포인터 배열 |

**결과.** 로그는 append-only. 수정은 새 이벤트다. 뷰는 로그를 해석한 투영이다.

## ADR-0002 — 포맷보다 오래 사는 네 가지 규약

1. **자기 서술적 포인터 스킴 강제**: `ev:`, `sha256:`, `loc:`, `https:`, `ext:` 접두사 의무화.
2. **단위는 필드명에 고정**: `duration: 30` 대신 `duration_sec: 30`.
3. **필드 의미 재사용 금지**: append-only 스키마 관리 + upcaster. 같은 이름을 다른 의미로 쓰지 않는다.
4. **아카이브 옆 평문 명세**: `SPEC.txt`를 데이터와 함께 보존한다.

## ADR-0003 — 네 개의 tier와 `push` + `incremental fold`

| tier | 이름 | 성격 |
| --- | --- | --- |
| 0 | canonical asset storage `blobs/` | 불변 바이트. MIME만. 생명주기 개념 없음 |
| 1 | shared log `logs/YYYY-MM/<device_id>.edn` | 커밋된 사실(이벤트). append-only |
| 2 | variable workspace / staging | 미확정 편집, 동기화 이전 상태 |
| 3 | disposable projection & local state `.local/` | 언제든 재생성 가능한 뷰 |

**결정.** 첫 연산 추상화는 `push`(tier 1에 이벤트 추가)와 `incremental fold`(tier 3 투영 갱신) 두 개다.

## ADR-0004 — 저장 모델의 세 축 분리

양식·매체·역할·관리 연산을 한 필드에 욱여넣지 않는다.

- **매체·형식 축**: 바이트와 MIME, tier 0.
- **사건·전이 축**: `ev`, tier 1. "무슨 일이 일어났는가"만.
- **역할·생명주기 축**: tier 3 투영이 해석해 씌우는 facet. 저장소의 고정 클래스가 아니다.

## ADR-0005 — 출처 클래스

- `human/*`: 의도적 선언. 저빈도·고밀도·고신뢰.
- `collector/*`: 기계 관측. 고빈도·저밀도·노이즈.
- `derived/*`: 기계 해석. 알고리즘 교체 시 재생성 가능.

## ADR-0006 — 생명주기 소유권의 LoD 위임

| 영역 | 인지 모드 | 소유 주체 | ev 해상도 |
| --- | --- | --- | --- |
| 스트림·캡처·텔레메트리 | free & unorganized | 소유 안 함 (방임) | 발생 사실·롤업만. 망각과 확률적 검색에 위임 |
| 작업 파일·외부 플랫폼 | 작업 실행 생태계 | 외부 도구·OS·Git에 위임 | 내부 편집 추적 금지. 세션 경계·마일스톤만 |
| 시간 블록·핵심 결정 | organized & controlled | 시스템이 완전 소유 | 계획 → 실행 → 종료/폐기 상태 머신 |

모든 생명주기를 제어하려는 시도는 엔트로피와의 무모한 싸움이다.

## ADR-0007 — 서버 우선, `docs/`를 첫 space로

클라이언트보다 서버를 먼저 만든다. SilverBullet처럼 `docs/` 폴더 자체를 space로 호스팅해 초기 실험과 디버깅에 쓴다. 언어 경계는 [Drafting](_agent/draft-effect-boundary.md)을 따른다: 의미·조정은 Clojure/EDN, 외부 세계 접촉은 JS/TS.

## ADR-0008 — VS Code extension API를 참조한 플러그인 모델

세 기둥을 차용한다: **activation events**, **contribution points**, **API namespaces**. 단, 선언은 `package.json`이 아니라 `plugin.edn`에 둔다. JSON 중심 선언을 EDN/Clojure 중심으로 옮기는 것이 이 프로젝트의 의의다. 상세는 [Extension](extension.md).

## 미결

- 플러그인 capability 협상과 버전 규약
- 로그 병합(envelope compaction)의 경계
- 인덱서와 `search/indexes/` 계약
