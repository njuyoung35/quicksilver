---
title: 시간축, 출처, 메모 — 구현을 잠그지 않는 연구 노트
status: deferred research
human_read_pct: null
---
# 시간축, 출처, 메모

**방향/보류**, 저장 포맷과 API를 정하지 않는다. 지금 제품 [Time Inbox](../../features/time-inbox.md)에 이미 있는 것은 페이지를 먼저 만들지 않고 텍스트를 쌓는 공간이다. 이 관찰은 전체 PIM을 timestamped datom으로 바꾸어야 한다는 근거가 아니다.

## 하나의 시간축에 놓일 수 있어도 같은 대상은 아니다

| 화면에서 보는 항목 | 답하는 질문 | 지금 시험할 것 / 남길 것 |
| --- | --- | --- |
| 내가 쓴 짧은 메모(fleeting note) | “그때 내가 남긴 말은 무엇인가?” | 페이지 anchor 없이 캡처, 기록 시각과 내용이 가리키는 시각을 구분. 기존 Inbox에 가까움. 원문 편집·삭제·승격 정책은 도메인 논의가 필요할 때만. |
| 집계/텔레메트리 event projection | “무엇이 관측·집계됐는가?” | 관측 시각, 지연 수신, 출처, 재계산 가능성을 구분. rollup 교체가 사람 메모의 새 revision을 뜻하지 않게 한다. |
| 댓글/annotation | “무엇에 대한 말인가?” | 본문·작성자의 정체성과 대상 ref/revision/selector를 분리. 다른 판으로 재앵커링 실패 시 조용히 옮기지 않는다. 첫 Inbox에 스레드/CRDT는 넣지 않는다. |
| 내부 변경/승인 이벤트 | “어느 요청이 어떤 판을 만들었나?” | 내부 revision/receipt/충돌 및 이력은 필요할 수 있다. commit 순서·발생 시각·표시 정렬 키는 별개이며, 모든 사용자가 이를 작성하거나 직접 보아야 하는 것은 아니다. |

비교 사례: [GitHub 이슈 타임라인의 이벤트 정의](https://raw.githubusercontent.com/github/docs/main/content/rest/using-the-rest-api/issue-event-types.md)에서 `commented`는 본문·작성자·`created_at`/`updated_at`을 제공하고, 같은 타임라인의 `closed`/`labeled`는 같은 필드를 요구하지 않는다. 한 화면에 시간순으로 놓아도 한 저장 모델로 강제할 필요가 없다는 사례다. [Activity Streams 2.0](https://www.w3.org/TR/activitystreams-vocabulary/#activity-types)은 작성 내용인 `Note`와 이를 가리키는 `Create`/`Update` 같은 `Activity`를 분리한다. [Web Annotation Data Model](https://www.w3.org/TR/annotation-model/#web-annotation-principles)은 annotation 자체의 내용과 대상, 대상의 특정 범위/판을 분리한다. 가져갈 것은 분리 기준이지 JSON-LD, append-only 매체, 보존 규칙은 아니다.

## 열어 둘 질문

- Inbox 메모를 나중에 페이지/Task로 만들 때 링크만 추가하는가, 정체성을 승계하는가? 원문을 남기고 새 ref를 받는 현재 Capture→Task 방식은 사례 하나다.
- `recorded-at`/`received-at`/`refers-to` 성격은 섞지 않는다. 입력한 시간이 없거나 미래/시간대가 모호한 것은 어떻게 표기할까? 출처 수정, 익명화, 보존 기간은 telemetry와 메모에 서로 다른가?
- 댓글이 필요한 첫 사례가 실제로 나오기 전에는 모든 메모에 annotation anchor를 요구하지 않는다. 타임라인은 **여러 출처를 시간 순으로 볼 수 있는 투영**으로 보되, 통합 영속 데이터 타입을 먼저 만들지 않는다.

현재 데이터 계약은 [v1](../../architecture/api-v1.md), [식별자/리비전](../../core/identity.md)에 있다. [ADR](../../adr.md)의 초반 envelope/fact/LoD 메모는 연구 배경이다. lifecycle Ontology가 구체화되기 전까지는 [Markdown 증분 투영](../../features/markdown-objects.md)과 sandbox/host 경계처럼 이 모델 없이 검증할 수 있는 기능을 먼저 다룬다.
