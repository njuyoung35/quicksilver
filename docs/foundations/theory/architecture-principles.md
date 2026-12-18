---
author: deepseek
status: foundation
date: 2026-12-09
human_read_pct: null
---
# Architecture principles

Quicksilver is a Personal Information Substrate with a single product Workbench. The substrate is not defined by its UI implementation; UI, PIM, host and runtime are separable packages composed by bundles.

## Separation of concerns

| Concern | Question | Owner |
| --- | --- | --- |
| Ontology | What exists and how is it distinguished? | foundations documents |
| Information | What is known about it? | `qs-pim` provider/data |
| Dynamics | How does it change? | managed operations/statecharts |
| Capability | What can be done? | packages/plugins/operations |
| Execution | Which live instance performs it? | `qs-runtime` + host |
| Presentation | How is a view rendered? | `qs-ui` + Workbench bundle |

Provenance crosses these concerns. A UI event does not become a domain fact; a successful PIM commit does. A widget machine does not become the authoritative Task state.

## Core contracts stay small

Keep `qs-core` at pure value boundaries. Today it validates definition identities/references at caller-supplied points; it does not own Node, files, PIM vocabulary, Replicant or Zag. Commands, stores, views, machines and services are introduced by packages/plugins; the core does not grow a fixed primitive for every word in the domain.

## Packages and bundles

- A package is implementation with a version and import boundary.
- A bundle is composition: packages, plugins, providers and feature selection.
- A profile is a host-level choice (`web` or `headless`). Workbench is the product surface; a personal space pack is not a host profile.
- A plugin contributes definitions or trusted adapters; it is not a UI mode.
- `module` is retired as a public selection unit. Legacy compatibility inputs are migration debt.

## Single product UI

The branch supports one product UI. The former `legacy`, `declarative` and `headless` UI modes, legacy client and `ui-runtime/` build directory are removed. A server-only composition exists for tests/CLI-style deployments, but it is selected as a bundle/profile, not switched by a user setting or query parameter.

## Replacement and evidence

A component is replaceable at a package/bundle boundary only after a contract test proves its behavior. This applies to runtime engines (Nexus/re-frame2), editors (CodeMirror), UI compilers, storage engines and statecharts. Do not add a dependency merely to match a diagram. Keep design foundations as documents until a rule can be expressed and tested.

## 탐색 표면 — LHS는 전역, RHS는 현재 맥락

좌측(LHS)은 **지식 베이스 전체를 향한 거시적 탐색**이다. 폴더/파일 트리, 검색, 즐겨찾기, 전체 태그, saved query/Context, ACE 진입점, 그리고 앞으로의 **EAV history·API reference inspector**가 여기에 속한다. “내가 가진 전체에서 어디로 갈까?”에 답한다.

우측(RHS)은 **현재 열린 문서/선택을 보조하는 미시적·맥락적 작업 공간**이다. 목차, frontmatter/속성, backlink·unlinked mention, local graph, 참조 페이지 stacking, 임시 scratchpad, 현재 문서를 context로 쓰는 AI/chat, 관련 task/calendar가 후보이다. “지금 이 문서와 무엇이 연결되어 있고, 곁눈질로 무엇을 끌어다 쓸까?”에 답한다.

**운영 규칙:** 전역 탐색·영속 pin·EAV/API introspection은 LHS로, 현재 문서/선택에 종속된 보조 뷰와 임시 메모는 RHS로 둔다. 같은 기능을 양쪽에 복제하지 않는다. RHS는 **최소화**가 목표이며, 사례를 보며 task/tag 관리·file observation 같은 기존 RHS 항목을 LHS로 옮길지 결정한다. chat/scratchpad/inbox는 RHS에 뜰 가능성이 높다. 이 원칙은 [승인 UX](../../approved/ux.md)를 즉시 바꾸는 지시가 아니며, 실제 배치는 사용 사례와 승인으로 확정한다.

## Preserve user contracts

PIM files, `/v1` EDN, `/api` commands, Markdown page paths, CLI/MCP interfaces and approved UX outlive internal package moves. Data migrations and operational-vault changes require a separate approved dry run; this branch does not rewrite user data. Keep [logical reads, source authority and recovery](information-and-recovery.md) separate. The [cold/warm/hot model](execution-paths.md) describes recomputation, not an execution or storage mandate.
