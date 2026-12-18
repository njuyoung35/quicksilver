---
title: Markdown 요소, 의미 노드, Object Index
status: proposed
human_read_pct: null
---
# Markdown 요소, 의미 노드, Object Index

## 정본부터 구분한다

- **현재:** Markdown 원문은 [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L209-L260)가 읽고 쓴다. 브라우저 편집기는 [textarea](../ui/editor.md), 서버 출력은 [markdown-it](../../render.mjs#L8-L15). 도크의 checkbox 카운트는 정규식이며, [Objects MVP](time-inbox.md)는 `.qs/entries.edn`과 모델/페이지를 읽어 `@`/`#`를 정규식으로 찾고, handle/backlink를 inbox 요청 때 다시 만든다. 범용 Lezer AST, 증분 Object Index, plugin grammar는 없다.
- **별도:** 관리 Capture/Task와 v1 레코드는 [preview/commit/receipt](../architecture/api-v1.md)로 바뀌는 PIM 데이터다. Object Index에 검색 결과로 나타날 수는 있어도 인덱스 행이 PIM 레코드가 되거나 커밋을 소유하지 않는다. Time Inbox entry 또한 v1 Capture와 같은 레코드가 아니다.

**방향 (2026-12-13):** `qs-objects`가 맡은 EAV projection/index는 optional UI 기능이라기보다 정보 기반의 읽기 계층에 가깝다. 이 기능을 core/base/runtime에 준하는 **코어 EAV 패키지로 통합**하는 방향을 검토한다. extractor와 Markdown 문법은 plugin contribution으로 남기고, `rel`/`kind` 최소 진입점과 rebuild 가능한 datom projection을 코어가 소유한다. 아직 이동하지 않았고 현재 plugin 경로·API를 유지한다. [EAV와 ref](../core/eav-and-refs.md) · [Package boundaries](../architecture/packages.md#direction-2026-12-13)

## LoD: AST를 세 벌 만드는 게 아니다

| 표현 | 예: `- [ ] 제안 검토 #work` | 소비자와 수명 |
| --- | --- | --- |
| **L0: syntax tree** | Lezer가 보는 list item, task marker, source range와 부모 문맥 | 편집기 색칠/선택, 구문 오류 복구. draft `d` 또는 원문 `r`에 종속. 원문과 offset 없이는 정본이 아니다. |
| **L1: semantic nodes** | `kind=checkbox`, 미완료, label/range, 같은 node에서 읽은 `#work` 참조 후보. AST의 전체 구조가 아니라 기능이 쓰는 노드/값만 | 같은 extractor가 outline, editor preview와 index projector의 입력을 제공. 편집 중에는 local draft에만 적용. |
| **L2: object projection** | `(space, page locator, source rev, projector, range)` 출처를 가진 검색 행과 `work` 참조 edge | 저장된 `r` 기준. Space 전체 query·backlinks·table rows. 파기하고 다시 만들 수 있으며 **별도 AST가 아니다**. |

[Lezer 가이드](https://lezer.codemirror.net/docs/guide/#incremental-parsing)는 수정 전 tree fragment를 재사용한다. [`@lezer/markdown`](https://github.com/lezer-parser/markdown#readme)은 Lezer 호환 tree를 갖는 증분 Markdown parser이고, GFM `TaskList`, `Table`, 제한된 `parseBlock`/`parseInline` 확장을 제공한다. `TreeFragment`/CodeMirror의 재사용은 가능할 때의 최적화이지 변경 범위가 항상 한 줄이라는 약속이 아니다(예: fence가 뒤 구조를 바꿈). 미완성 tree를 index하지 않는다. 첫 버전은 **같은 Markdown dialect의 parser 하나 + 작은 extractor**로 만들고, editor의 tree와 서버의 saved snapshot 파싱은 같은 버전·fixture로 대조한다.

## Contribution 계약을 어떻게 자를까

[SilverBullet `tag.define`](https://docs.silverbullet.md/Reference/API/tag)는 `schema`/`mustValidate`, `validate`·`transform`, frontmatter/data-block 렌더러를 붙인다. 새 `transform`은 해당 페이지가 다시 index될 때 반영된다. 문서에 나온 live preview의 **Edit source / Go to definition**과 작은 원문 edit API는 QS에도 특히 유용하다. 다만 이 API 자체가 임의 문법을 등록하거나 상태머신을 실행한다는 뜻은 아니다. [Object Index](https://docs.silverbullet.md/Reference/Concepts/Object%20Index)와 [Indexing Internals](https://docs.silverbullet.md/Reference/Internals/Indexing%20Internals)는 원문 변경 → 페이지별 비동기 index, 인덱싱 도중 다른 페이지의 index에 기대지 않는 이유까지 설명한다. QS는 불확실한 중간 결과 대신 shard 교체와 revision 조회를 설계하고, SB의 tag spec merge를 QS의 bundle 기본 정책으로 가져오지는 않는다.

| 관심사 | 후보 책임 | 최초 적용 |
| --- | --- | --- |
| **Syntax** | parser가 이해하는 문법. 기존 Markdown 요소를 매칭하는 경우 선언형 selector만 필요. 새 문법은 opt-in dialect, 충돌 진단, source fallback 뒤에 도입 | 표/checkbox는 이미 GFM. outline은 표준 heading으로 끝낸다. |
| **Kind / projection** | namespaced ID, version, selector, validate/extract, namespace 소유권·출처·형 정규화. import/인덱스 쓰기 I/O를 콜백에 주지 않는다. cross-page join은 query에서 | `:markdown/heading`, `:markdown/checkbox` 같은 **후보** ID. table column 정보나 checkbox의 `done?`는 정규화된 결과다. |
| **Preview + actions** | 타입별 renderer를 별도로 bind; visible range에서 선택. 오류/비활성 시 텍스트 유지. 입력은 현재 source revision을 확인하는 command로 lexical 최소 수정/undo | checkbox click은 Markdown `[ ]`→`[x]`, 관리 Task 완료는 `:task/complete`. 두 동작을 묵시적으로 동기화하지 않는다. |
| **Domain transition** | 필요한 기능만 별도의 pure `current × intent → result/problem` 정책으로 표현. 결정·저장·이력은 해당 도메인 책임 | 기존 관리 Task만 exact-revision 전이. 작은 view 위젯에 machine 엔진을 강제하지 않는다. |

**`tag`는 우선 분류/참조의 affordance**인 `#work` 같은 표면 이름으로 남겨 두는 편이 명확하다. Space 전반에서 공유할 수 있는 개념 자원·kind 정의, Markdown의 태그 토큰, 레코드 tag 값, plugin manifest의 `:tags`는 지금 하나의 identity가 아니다. 실제 사용 사례 두 개가 겹칠 때만 공유 resource 이름/등록 단위를 정한다. 안정적인 block ID나 범용 `tag.register`를 먼저 확정하지 않는다.

## 클릭해서 원문으로 돌아갈 수 있어야 한다

Range는 revision과 묶인 locator다. parser 내부는 JS 문자열의 UTF-16 offset으로, host 경계에서 다른 단위를 쓸 경우 명시 변환한다. 키는 아예 `[node-type, offset]`을 영속 identity로 삼지 않는다. index → 원문에서는 revision 맞으면 span으로 이동, 다르면 새 revision에서 다시 resolve하거나 stale/ambiguous를 드러낸다. 별도 영속 anchor는 annotation처럼 실제로 판을 넘나드는 사례에만 검토한다. 비활성 feature의 독자적 index 행·widget은 안 보이지만 Markdown 원문은 바뀌지 않는다. [주소와 Inspect](../ui/inspection.md) · [경로와 무효화](../runtime/execution-paths.md)
