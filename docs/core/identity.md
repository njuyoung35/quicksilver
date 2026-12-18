---
title: 식별자, 리비전, locator
status: current inventory and design boundary
human_read_pct: null
---
# 식별자, 리비전, locator

**같은 것을 다시 가리키기**, **그것의 특정 판을 읽기**, **원문에서 위치 찾기**는 서로 다른 계약이다. Quicksilver가 지금 전 영역의 identity나 사실에 일률적인 모델을 제공하는 것은 아니다. EAV 기반 재편과 `rel`/`kind` 최소 진입점은 [EAV와 ref](eav-and-refs.md)에서 다룬다.

| 질문 | 현재 답 | 사례 |
| --- | --- | --- |
| 어느 선언인가? | `qs.core.registry`의 reference는 `[point id]`. 선택된 composition 안에서 검증한다. | `[:view "explorer"]`는 View 정의를 가리킨다. 이 정의를 재배치한다고 ID를 바꾸지 않는다. |
| 어느 Space/페이지를 열까? | host에 등록된 **space 이름 + 상대 경로**. [`qs.page/read-one`](../../packages/qs-base/src/qs/page.cljc#L5-L9)은 reader에게 이 locator를 준다. | `{:space "notes" :path "plan.md"}`. rename하면 locator는 달라진다. |
| 어느 PIM 레코드의 어느 판인가? | [v1](../architecture/api-v1.md)의 `[space-id record-id]`와 별도의 불투명 `:revision`. URL의 space 이름과 데이터의 `:space/id`는 다르다. | 같은 ref를 최신판으로 열거나 이전 revision을 요청한다. 빠른 편집으로 그사이 바뀌면 Task 완료는 `:revision-conflict`. |
| 어느 Markdown 요소인가? | 현재 블록-수준 영속 ID 없음. Objects MVP의 페이지 ref는 `[space-id "page:<path>"]`라 rename에 안정적이지 않다. | 앞으로는 `source + revision + range`를 클릭/이동 locator로 쓰고, revision을 넘어 꼭 필요한 ref에만 별도 anchor를 검토한다. |
| 어느 동작이 진행됐나? | command request ID는 transient 상관관계, `/v1` transaction ID/receipt와 별개. | 취소 요청의 `requestId`로 영속 Task나 커밋을 읽을 수 없다. |
| 같은 첨부 바이트인가? | `/v1` blob digest는 내용 식별. 페이지/레코드의 정체성이나 발생 시각이 아니다. | 동일 파일을 여러 레코드가 참조할 수 있다. |
| 파일의 어느 원본을 관측했나? | [P1](../architecture/file-observation.md)의 파일 정본·상대 locator·`original` representation·byte digest. 일반 파일의 stable artifact ref/retained revision은 이 pilot에 없다. | A→B→A를 모두 읽으면 세 관측 ID, 두 digest. 관측이 없던 동안의 B나 이동 의도는 알 수 없다. |

Blob·Artifact·Revision·Representation·Locator의 전체 경계와 아직 없는 것은 [Blob과 Representation](../architecture/blob-and-representation.md)에 정리한다.

[`qs.pim/space-id`](../../packages/qs-pim/src/qs/pim.cljs#L70-L83)는 커밋에 이미 쓰인 ID를 우선한다. 이후 모델 페이지에 ID를 쓴다고 이미 발급된 ref가 바뀌면 안 된다. [`qs.pim.task/plan`](../../packages/qs-pim/src/qs/pim/task.cljc#L69-L101)은 같은 Space, 실제 ref 및 정확한 revision을 확인한다. Capture에서 Task를 파생하면 **새 Task**가 원본 Capture와 source revision을 가리키며, Capture를 Task로 바꾸지 않는다.

[ADR-0001](../adr.md#adr-0001--envelope-first-이벤트-모델)과 ADR-0002–0006은 오래 살아남는 이벤트·출처·투영에 대한 **방향**이다. 현재 PIM state/commits/receipt와 Time Inbox가 그 아이디어 일부와 닮았다고 해서 전 Markdown 편집, UI 이벤트, 관측치까지 단일 UUIDv7 이벤트 로그에 넣는 것은 아니다. [정본과 파생 인덱스](../features/markdown-objects.md)와 [시간축 설계 질문](../foundations/theory/time-inbox.md)을 분리해 둔다.
