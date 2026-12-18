---
title: EAV 기반 정체성과 ref — record에서 기판으로
status: direction and open questions
human_read_pct: null
---
# EAV 기반 정체성과 ref — record에서 기판으로

**record는 구현체 중 하나이고, EAV는 더 범용적인 정보 기판의 논의다.** 지금 QS에서 EAV라는 말이 PIM record의 저장 모양처럼 보이는 것은 역사적 순서 때문이다. 이 문서는 용어를 맞추고, 다음 단계에서 `ref`/`id`를 어디까지 기판 연산으로 다룰지 정리한다. 구현된 API 명세가 아니다.

## 최소 진입점 — `rel`과 `kind`

v0.4는 `rel`과 `kind`로 **최소 어휘를 닫고**, 이후 펼쳐질 연산 공간을 정의한 뒤, 발생 가능한 조합을 **격자 위에 존재 가능한 것**으로 다루는 방향이다. 실제 채택되는 연산은 그중 권한·제약·capability가 허용하는 부분집합이다.

| 진입점 | 질문 | 예 | 아직 정하지 않은 것 |
| --- | --- | --- | --- |
| **`kind`** | 이 대상은 무엇인가? | 문서, Capture, Task, Project, 사람, 파일 | kind가 속성인지 definition인지, 상속/다중 kind를 허용하는지 |
| **`rel`** | 두 ref가 어떤 관계인가? | `cites`, `part-of`, `authored-by`, `derived-from` | 방향/역관계, support 분리, 유효 기간, relation 정의의 owner |

이 둘에서 “생성·조회·변경·이전·해제·실패”의 연산 공간이 펼쳐진다. 모든 조합이 실제로 유효한 것은 아니며, **가능성의 격자**와 **권한·제약·capability가 허용하는 연산**을 구별한다. 보편적인 `ILogic`, 강제 meet/join, 모든 타입을 하나의 함수 타입으로 만드는 것은 채택하지 않는다. FCA/LCA는 이 격자를 읽고 시험하는 참고 모델이지 런타임 의무가 아니다.

## Datom과 ref

```text
[ e  a  v ]        ; e = entity ref, a = stable attribute id, v = typed value
+ provenance       ; source, actor/authority, tx token, observed-at (필요한 경우)
```

- **Entity(`e`)** — 안정적으로 다시 가리킬 수 있는 대상. PIM record, 문서 artifact, 파일 관측, 사람, 프로젝트 등.
- **Attribute(`a`)** — 정의 ID. 표시 이름(label)과 분리하고, 이름 충돌·별칭·폐기는 어휘 연산으로 다룬다.
- **Value(`v`)** — 타입이 있는 값. scalar, ref, set, interval, bytes handle 등. 큰 bytes는 값에 넣지 않고 Blob handle로 둔다.
- **Ref** — namespace 안에서 해석되는 주소. `ID`는 그 주소를 만드는 토큰/식별자이고, **Ref와 ID는 같은 것이 아니다.**
- **Locator** — 현재 위치(예: `{space, path}`). **Digest** — 바이트 내용. 둘 다 그 자체로 안정 Ref가 아니다.

**금지 규칙:** 경로·파일명·digest·표시 문자열에서 안정 Ref를 자동 발급하지 않는다. 같은 digest는 같은 bytes일 뿐 같은 entity가 아니고, 이동은 entity 변경이 아니며, 관측 실패는 entity 삭제가 아니다. `A → B → A`는 세 관측이지 세 revision이 아니다.

## 현재 구현과의 대응

| 기존 개념 | EAV 기반으로 읽으면 | 주의 |
| --- | --- | --- |
| PIM record `[space-id record-id]` | entity ref + kind/attributes | record shape는 하나의 구현; EAV가 그 정본을 대체하지 않음 |
| `:revision` (`rev:<uuid>`) | 특정 시점의 값 묶음/source token | revision ≠ digest; PIM feed 범위만 보존 |
| Markdown page `{space, path}` | locator + source revision | 파일 bytes의 정본은 파일/리비전 계층 |
| blob `sha256:…` | content digest | entity identity/진위 보장 아님 |
| file observation-id | 관측 event id | 저장된 revision/artifact id 아님 |
| command request ID | transient correlation | 영속 fact/ref 아님 |
| Time Inbox entry | append-only capture event | entry가 곧 PIM record는 아님 |

## 정체성·ref를 기판 수준에서 다룰 때의 질문

1. **Ref의 namespace** — `[space-id id]`, URI, EAV `e` 중 무엇을 기본으로 하는가? Space 밖에서 같은 ref를 읽을 때 권한은 어떻게 적용되는가?
2. **ID 발급** — 어느 연산이 ID를 만들고, 재시도/idempotency에서 같은 ID를 유지하는가? content digest를 ID로 쓰지 않는다.
3. **merge/split** — 두 entity가 같은 것임을 나중에 알았을 때 ref·이력·외재적 속성을 어떻게 보존하는가? 자동 병합은 금지.
4. **revision과 ref** — revision은 entity의 상태인가, 별도 node인가? 보존 기간·GC·복구는 store별로 다르다.
5. **kind/rel의 정의 위치** — `Library/*.md`의 읽을 수 있는 정의, 코드 definition, plugin manifest 중 무엇이 우선인가?
6. **투영과 정본** — EAV projection은 재구축 가능해야 하며, 원본 bytes/정의를 소유하지 않는다.

## 방향

- **EAV 모델을 먼저 안정화하고, 그 다음 introspection을 만든다.** lifecycle/API reference 화면은 EAV history와 함께 한눈에 조회하는 쪽으로 미룬다.
- `qs-objects`의 EAV projection/index 기능은 [코어 패키지 방향](../architecture/packages.md#direction-2026-12-13)으로 통합을 검토한다. extractor는 plugin contribution으로 남긴다.
- `rel`/`kind`는 최소 진입점으로 두되, 실제 저장 형식·연산 이름은 사례가 쌓일 때 정한다. [미결정 질문](../research/open-questions.md)에 남긴다.

관련: [식별자, 리비전, locator](identity.md) · [정보와 복구](../foundations/theory/information-and-recovery.md) · [저장소 토폴로지](../architecture/store-topology.md) · [링크/lifecycle/effects](../foundations/theory/links-lifecycle-effects.md)
