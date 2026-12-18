# Architecture Decision Records

되돌리기 비싼 구조적 결정과 그 근거를 기록하는 추가 전용(Append-only) 문서입니다.
- **불변 원칙:** 과거 결정을 덮어쓰지 않습니다. 결정이 바뀌면 기존 항목의 상태를 `Superseded by ADR-XXX`로 바꾸고 새 번호를 추가합니다.
- **에이전트 규칙:** 작업 시작 시 상단 인덱스 표를 먼저 확인하고, 현재 `Active` 상태인 결정을 명시적 `TX` 지시 없이 임의로 번복하지 않습니다.

## Index

| ID | 날짜 | 제목 | 상태 | 관련 TX |
|---|---|---|---|---|
| [ADR-001](#adr-001) | 2026-12-18 | Polylith(`api` 경계) + mise 기반 기판 채택 | `Active` | `TX-001` |

---

## Template

```markdown
## ADR-XXX | YYYY-MM-DD | 결정 제목 (동사/명사구로 간결하게)
- **Status:** `Proposed` | `Active` | `Superseded by ADR-YYY` | `Deprecated`
- **TX:** `TX-XXX`
- **Context:** 어떤 제약이나 문제 때문에 선택이 필요했는가 (2~3줄)
- **Decision:** 무엇을 선택했는가 (단정적 문장 1~2줄)
- **Rejected:** 진지하게 고려했으나 버린 대안과 버린 이유 (1~2줄)
- **Consequences:** 이 결정으로 얻는 것과 감수해야 하는 비용/제약
- **Revisit-if:** 어떤 조건이 깨지거나 나타나면 이 결정을 다시 검토할 것인가

```

---

## ADR-001

### ADR-001 | 2026-12-18 | Polylith(`api` 경계)와 mise 선언형 기판 채택

- **Status:** `Active`
- **TX:** `TX-001`
- **Context:** 웹 타깃 코어를 에이전트와 협업해 구축할 때, 도구 버전 드리프트와 컴포넌트 간 내부 구현 침범이 가장 큰 정합성 파괴 요인임.
- **Decision:** 도구 버전 정본은 `mise.toml`로 고정하고, 코드 모듈 경계는 Polylith(`:top-namespace "quicksilver"`, `:interface-ns "api"`)로 강제함.
- **Rejected:**
  - 단일 `src/` 평면 구조: 초기엔 빠르나 에이전트가 도메인 내부 네임스페이스를 무단 참조하기 쉬움.
  - JetBrains MPS / 그래프 정본: 텍스트 기반 에이전트 협업 및 표준 Git 워크플로우와 충돌함.
- **Consequences:**
  - 장점: `api` 네임스페이스만 공개 계약으로 유지되며 `poly check`와 `clj-kondo`로 경계 위반을 기계적으로 차단 가능.
  - 비용: 초기 스캐폴딩 파일이 늘어나고, 모든 명령을 `mise x --`로 감싸는 규율이 필요함.
- **Revisit-if:** Polylith 구조가 `shadow-cljs` 멀티 타깃 빌드나 브라우저 번들링과 심각하게 충돌해 우회 코드가 본질보다 커질 때.