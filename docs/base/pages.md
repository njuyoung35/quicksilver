---
title: Base — space와 Markdown 원문
status: current boundary
human_read_pct: null
---
# Base — space와 Markdown 원문

Base는 PIM과 Workbench가 함께 쓰는 **일반 Space와 페이지 어휘**를 소유한다. 순수 core와 달리 현재 base 전체는 I/O-free가 아니다.

| Namespace | 주요 함수 | 경계 |
| --- | --- | --- |
| [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L11-L94) | `ensure!`, `load`, `find-space`, `list-spaces`, `default-space`, `space-root` | host의 `<root>/spaces.json`에 이름→경로를 두고 `spaces.edn` 입력을 반영. Node FS와 현재 `qs.fs` helper에 직접 연결된다. |
| [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L177-L260) | `tree`, `pages`, `read-page`, `read-page-ref`, `write-page!`, `overview` | Markdown 파일이 원문. `overview`의 checkbox/태그 카운트는 정규식 집계이지 Task 저장소/인덱스가 아니다. |
| [`qs.page`](../../packages/qs-base/src/qs/page.cljc) | `read-one`, `parse-frontmatter` | 호출자가 reader를 주입할 수 있다. frontmatter는 단순 `key: value` 문자열 분리이고 범용 YAML 파서나 Markdown AST가 아니다. |
| [`qs.command.catalog`](../../packages/qs-base/src/qs/command/catalog.cljc) | `index`, `metadata`, `namespaces` | Base가 제공하는 별도의 순수 command 어휘. 실행과 취소는 [runtime](../runtime/commands.md) 소유. |

첫 번째 IO 분리는 페이지 read-only 조회에서 증명하면 된다. 동일 locator/정확한 원문(인코딩·줄바꿈 포함)·오류 계약을 Node와 in-memory 두 구현에서 확인한 뒤 [host capability](../host/capabilities.md)로 올린다. 이 작업을 위해 PIM ref, 현재 파일 경로, `/api`·`/v1` payload를 변경할 필요는 없다. [페이지 AST/인덱스](../features/markdown-objects.md)는 원문의 파생 모델이며 여기의 파일 정본과 섞지 않는다.

관련: [Space EDN 포매팅](edn-formatting.md) · [PIM 분리](../features/pim-split.md)
