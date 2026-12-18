---
title: 정보, 권위, 그리고 소프트웨어가 없어도 남는 것
status: foundation and research
human_read_pct: null
---
# 정보, 권위, 그리고 소프트웨어가 없어도 남는 것

[인수 원장](../../architecture/information-substrate.md)의 D01–D17에서 이론과 사용자 합의를 구별한다. 이 문서는 런타임 자료형·저장 엔진 명세가 아니다.

## 네 가지 질문 — 같은 값에 대한 다른 계약

| 층 | 질문 | 한 예 |
| --- | --- | --- |
| **Representation type** | 언어·직렬화에서 어떻게 표현되는가? | `[10 11]`은 벡터. EDN/JSON에 어떻게 왕복하는지 검사. Artifact의 Markdown/PDF **representation**과는 다른 뜻. |
| **Domain type** | 이 표현은 무엇을 의미하는가? | 같은 벡터가 좌표이거나 시간 구간이라면 단위·시간대와 동등성 규칙이 다르다. |
| **Logic** | 어떤 판단/계산을 지원하는가? | `overlaps?`, `contains?`, `=`. `unsupported`와 거짓을 구별. |
| **Constraint** | 어떤 값과 전이만 허용하는가? | `start < end`, cardinality, 쓰기 전 현재 revision 확인. |

기본 자료형과 작은 테스트부터. FCA/LCA의 closure, meet/join은 [실제 질의 수요](../../architecture/information-substrate.md)가 있을 때 국소적으로 시험한다. 동일 snapshot의 AND 순서가 결과를 바꾸지 않아도 탐색·UX·초기 기본값의 순서가 같아야 하는 것은 아니다. BFO나 IFLA LRM은 관측·대상·표현을 구별하는 참고 자료이고 전역 ontology engine이 아니다.

## 가상 EAV: 같은 모양으로 읽을 수 있다는 뜻

`[entity attr typed-value]`는 조회 가능한 근거의 표현이다. Entity·Ref·Attribute·Value·Datom의 용어와 `rel`/`kind` 최소 진입점은 [EAV와 ref](../../core/eav-and-refs.md)에 정리한다. `Entity`에는 안정 Ref가 필요한 경우가 있고, 문자열·경로·digest를 Ref로 자동 승격하지 않는다. 어떤 값이 **원문에서 추출됐는가, 누가 주장했는가, 현재 시스템이 채택했는가**는 서로 다른 정보다. 하나의 논리 행으로 PIM의 record와 Markdown의 heading을 볼 수 있어도 heading을 고칠 정본은 Markdown이고 Task의 상태 전이는 PIM의 것이며, 관측 시각은 양쪽 commit 순서를 합쳐 주지 않는다. 병합 가능한 조회는 실제 읽은 source/version과 coverage를 말해야 한다. 읽지 못한 값과 빈 결과는 다르다.

- **독립 이력:** 문서 revision·PIM transaction·어휘 버전·관계 유효성·관측·외부 실행·브라우저 workspace는 별도의 순서/보존 정책. 필요 시 correlation만 연결한다. 날짜 하나로 서로의 causal order를 가정하지 않는다.
- **Context 후보:** 지역적 해석/질의/생성 기본값을 선택하는 정의. 정확한 의미는 미결정이다. Space는 정본·관리·권한의 경계로 보는 방향이고, 한 DB나 현재 구현된 `subject × space` ACL을 뜻하지 않는다. ACE(Atlas/Calendar/Efforts)는 주제·시간·책임의 navigation entry 후보; 같은 대상이 여러 진입점에 보여도 새 정본이 되지 않는다. 검색 조건의 OR/범위/권한을 임의로 새 record의 값으로 쓰지 않는다.

## 복구 바닥 (MRR / MRP)

**사용자 합의: self-contained text는 Markdown 우선, 기존 원본은 그대로.** 바이너리와 복합 데이터까지 Markdown으로 변환하라는 뜻은 아니다. 원본 바이트와 필요 메타데이터, checksum, 일반 도구로 읽는 방법을 복구 범위별로 보존한다. 읽을 수 없는 원본을 schema 때문에 버리지 않는다. `restore(export(S)) ≃ S`의 `≃`는 바이트, 구조, 의미, 동작, 이력 중 **실제 테스트한 범위만** 나타낸다. 관측하지 않은 과거와 외부 서비스는 복원하지 못한다. export는 시간의 단면이지 양방향 미러가 아니다.

- **Fast:** 일지/원문을 보존하는 capture가 schema 승인에 막히지 않는다.
- **Review:** 바꾸기 전에 근거, before/after, 누락을 확인할 수 있다.
- **Governed:** 정본/권한·어휘·행동을 바꾸면 권한과 최신 입력을 다시 확인하고 결과를 기록한다.

위 분류는 **변경 위험과 승인 비용**에 대한 모델이다. [Cold/warm/hot](execution-paths.md)은 **재계산 비용**에 대한 별도 모델이며, Markdown AST의 LoD와도 다르다. 0.3의 L0–L6·formalization/recovery profile은 설명에만 쓰고 필수 등급/필드로 만들지 않는다. 현재 [단일 파일 관측/MRR](../../architecture/file-observation.md)은 바이트·상대 경로와 관측 출처의 복구만 시험한다.
