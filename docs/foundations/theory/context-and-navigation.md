---
title: Context, 격자 위치, ACE 탐색
status: foundation and open question
human_read_pct: null
---
# Context, 격자 위치, ACE 탐색

**D05는 미결정이다.** Context가 무엇을 소유하는지, Virtual Space가 필요한지 확정되지 않았다. 이 문서는 후보 경계와 검증 질문만 남긴다. 현재 QS에 Context 저장소·query 기반 가상 디렉터리·ACE pin 데이터는 없다.

## 후보 경계

- **Space** — 정본/권한/관리의 경계. 기존 `[space-id record-id]`를 존중하며 반드시 단일 DB와 일치하지 않는다.
- **Context** — 대상 선택, 지역 어휘/해석, query, 허용된 생성·조작 범위를 소유할 *수 있는* 정의. 정확한 소유 범위는 미정.
- **Virtual Space** — 같은 정본을 공유하는 Context(들)을 Space-like 경험으로 표현하는 가설. 데이터 복제나 ACL 상승을 자동 의미하지 않는다.
- **Workspace** — 현재 사용자/기기의 UI configuration과 active scope. 실제 Space와 분리한다.
- **Formal Context** — FCA의 `K=(G,M,I)`. 저장된 정의와 특정 데이터/어휘 snapshot으로 계산되는 **파생 값**이며 필수 저장 형식이 아니다.

후보 `C = (source-selection, vocabulary-view, query, creation-policy, operation-policy, presentation)`의 각 성분이 실제로 필요한지 사례별로 검증한다. Context가 여러 Space에서 읽어도 **쓰기는 대상 owner의 권한을 넘지 못한다.** `context/include` 순환의 의미(차단 또는 bounded traversal)를 정하고, 정의는 기존 Library의 읽을 수 있는 definition과 registry를 우선 사용하며 ID/version/export 가능성을 확보한다. `Library/Contexts/`는 후보 경로일 뿐이다.

## 위치와 생성

```text
Location = (space, context-ref, query, selection, view)
enter(location)        -> query result + eligible actions + view
create-at(location,args,ctx) -> Plan | NeedsInput | Conflict
```

조건을 추가하면 외연이 좁아지고 제거하면 넓어진다. 그러나 `duration >= 60`은 새 duration을 하나로 정하지 않고, `A OR B`는 초기화 분기를 정하지 않는다. `NOT`, 읽기 전용 내재 predicate, 권한 조건도 write fact로 번역되지 않는다. **검색 조건과 생성 기본값을 분리**하고 결정적인 부분만 자동 적용한다. 생성 결과가 같은 snapshot에서 해당 query를 만족하는지 검증하고, 복제 시 location/traits를 적용하되 새 ID·시간·소유권을 준다.

## ACE와 LHS

`D06`의 ACE는 **탐색 진입점**이며, 실제 저장이 **물리 partition이어도 된다.** 다만 시스템 코어는 그 경계를 규정하지 않는다. ACE 프레임워크는 플러그인 수준에서 지원될 수 있으므로 경계는 다소 **조작적(operational)**일 수 있다. LHS는 navigation entry point registry이고, Atlas(의미), Calendar(시간), Efforts(책임)는 흔한 기본 진입점이다. project Space, saved query, Context, collection, tool view, workspace preset을 pin/unpin/reorder할 수 있으며 **unpin은 삭제가 아니다.** 기존 lhs/ilhs/tbar/rhs/bhs/sbar 어휘를 보존한다.

- Explorer는 실제 파일/locator 탐색, Atlas는 semantic map, Calendar는 temporal orientation, Efforts는 intentional/responsibility orientation.
- 한 객체의 projection은 여러 곳에 나타날 수 있고, LHS에 보인다고 반드시 물리 하위 폴더인 것은 아니며, 반대로 실제 partition일 수도 있다.
- RHS는 관계/속성/출처/선택 상세, BHS는 diagnostics/transaction review, Sbar는 현재 Space와 선택적 active session.
- 정확한 배치는 [승인 UX](../../approved/ux.md)와 실제 사용에서 확정한다.

## Federation과 프로젝트

공동 프로젝트의 승인 정본은 Project Space에 두고, 개인 회고/시간 사용은 개인 Space에 두는 방향이다. 프로젝트에서 쓰는 일반 학술 개념을 복제해 새 정본으로 만들 의무는 없다. **Mount(진입점) ≠ Projection(조회 결과) ≠ Replica(데이터 복사) ≠ Workspace 전환(UI).** git submodule의 pinned revision은 의미론 참고 사례이지 채택이 아니다. load/unload, ACL, offline availability, unresolved ref는 서로 다른 상태다. Space 분리 시 IDs, alias, refs, authority, private data, export/rollback을 검토한다.

## 검증 질문

1. 저장된 Context가 실제로 반복 사용되는가, 아니면 palette/search/최근 항목으로 충분한가?
2. 같은 ref가 두 view/entry point에 보일 때 권한·정본이 바뀌지 않는가?
3. `create-at`이 NeedsInput/Conflict를 정직하게 반환하는가?
4. Virtual Space 없이 project Space + query로 해결되는 사례가 얼마나 되는가?

이 질문에 대한 증거 없이 `Context` 타입, 전역 격자, ACE 저장소를 먼저 만들지 않는다. 관련 결정: [ADR 후보](../../adr.md)의 Context & navigation.
