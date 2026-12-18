---
author: deepseek
title: Quicksilver documentation
human_read_pct: null
---
# Quicksilver documentation

이 디렉터리는 저장소 문서이자 QS의 `docs` Space다. 구현·계약·설계 초안의 **소유 경계**로 찾아간다. 빠르게 훑으려면 [현행 API 한 장](architecture/platform-api.md), [ADR 상태](adr.md), [Information Substrate v0.4 인수](architecture/information-substrate.md), [P1 파일 관측/MRR](architecture/file-observation.md)을 본다.

| 경계 | 여는 문서 | 질문 |
| --- | --- | --- |
| **Core** | [Registry / catalog](core/registry.md), [Identity / reference](core/identity.md), [EAV와 ref](core/eav-and-refs.md) | 무엇을 이름 붙이고, 다른 선언을 어떻게 가리키는가? |
| **Base** | [Space / page](base/pages.md), [EDN formatting](base/edn-formatting.md) | 기능들이 공유하는 원문·Space 경계는 무엇인가? |
| **Runtime** | [Commands / cancellation](runtime/commands.md), [Nexus / re-frame2](runtime/engines.md) | 언제 조립하고 실행을 어떻게 정리하는가? |
| **Host** | [Manifest 호환과 capability 제안](host/capabilities.md), [외부 파일 변경과 diff](host/file-reconcile.md) | 파일·권한·다른 언어 구현을 어디서 연결하는가? |
| **UI** | [공통 컴포넌트와 주소](ui/ux/components.md), [Desktop](ui/ux/desktop.md), [Mobile](ui/ux/mobile.md), [Editor](ui/editor.md), [Inspect 제안](ui/inspection.md) | 같은 뷰/동작이 어디에 보이고 어디에 정의되어 있나? |
| **Features** | [Plugin / feature](features/plugin-features.md), [Extension model](features/extension.md), [Command palette](features/command-palette.md), [PIM split](features/pim-split.md), [Time Inbox](features/time-inbox.md), [Timebox / Session](features/timebox.md), [Markdown LoD / Object Index 제안](features/markdown-objects.md) | 무엇을 독립적으로 켜고 끌 수 있고 어떤 API를 더 열어야 하나? |
| **Composition / contracts** | [Architecture index](architecture/README.md), [App–profile–bundle](architecture/composition-model.md), [v1 API](architecture/api-v1.md), [CLI](architecture/cli.md), [MCP](architecture/mcp.md) | 호스트/배포 조합과 호환 약속은 무엇인가? |
| **Substrate (v0.4)** | [인수 원장](architecture/information-substrate.md), [저장소 토폴로지](architecture/store-topology.md), [Blob / Artifact / Revision / Representation / Locator](architecture/blob-and-representation.md), [Git revision store](architecture/revision-git.md), [P1 파일 관측·MRR](architecture/file-observation.md) | 무엇이 정본이고, 무엇이 관측·파생이며, 어디까지가 첫 실험인가? |
| **Foundations** | [Glossary](foundations/glossary.md), [정보와 복구](foundations/theory/information-and-recovery.md), [Cold / warm / hot](foundations/theory/execution-paths.md), [Context / ACE](foundations/theory/context-and-navigation.md), [링크 / lifecycle / effects](foundations/theory/links-lifecycle-effects.md), [설계 원리](foundations/theory/architecture-principles.md), [시간축](foundations/theory/time-inbox.md) | 아직 채택하지 않은 개념과 오래 유지할 원칙은 무엇인가? |
| **Research** | [미결정 질문과 연구 백로그](research/open-questions.md) | 무엇을 아직 결정하지 않았고, 어떤 증거가 필요한가? |

[승인 UX 원본](approved/ux.md)과 [사람의 커맨드 명명 노트](architecture/commands.md)는 본문과 주소를 유지한다. UI 밑의 관찰·설계 sheet가 원본 승인 상태를 바꾸지 않는다. [현행 인벤토리](architecture/current-inventory.md)는 구현 검증, [개발](architecture/dev.md)·[릴리스](architecture/release.md)는 운영, [PIM](features/pim.md)·[기능 원장](features/roadmap.md)은 구현과 남은 계획을 나눠 기록한다. [_agent 작업 노트](_agent/README.md)는 계약이 아니다.

## 사람이 기록하는 독서율

모든 Markdown 문서의 frontmatter에 공통으로 하나를 둔다.

```yaml
human_read_pct: null  # 미기록/모름; 0%라는 뜻이 아님
```

`0`–`100` 정수는 **내가 읽고 이해했다고 직접 표시한 범위의 추정치**다. 예를 들어 절반 정도 읽고 그 내용을 설명할 수 있으면 `50`으로 기록한다. 열람 횟수, 스크롤 위치, 승인, 문서의 정확도나 구현 완료율이 아니다. 에이전트는 새 문서를 `null`로 생성하고 사용자의 값이나 이해도는 추정·갱신하지 않는다. 큰 문서 변경 뒤 수치가 여전히 적합한지도 사람이 판단한다. 이 값만으로 사람이나 에이전트의 오류 원인을 판단하지 않는다. 현재는 문서 메타데이터이며, 브라우저 추적·진행률 집계 기능은 추가하지 않았다.
