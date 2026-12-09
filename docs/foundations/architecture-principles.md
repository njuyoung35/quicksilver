---
author: deepseek
status: foundation
date: 2026-12-09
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

`qs-core` knows only identity/reference/definition validation and the contribution-point bootstrap. It knows nothing about Node, files, PIM vocabulary, Replicant or Zag. Commands, stores, views, machines and services are introduced by packages/plugins; the core does not grow a fixed primitive for every word in the domain.

## Packages and bundles

- A package is implementation with a version and import boundary.
- A bundle is composition: packages, plugins, providers and feature selection.
- A profile is a named bundle/feature choice. The product bundle is `workbench`; the API-only test composition is `server`.
- A plugin contributes definitions or trusted adapters; it is not a UI mode.
- `module` is retired as a public selection unit. Legacy compatibility inputs are migration debt.

## Single product UI

The branch supports one product UI. The former `legacy`, `declarative` and `headless` UI modes, legacy client and `ui-runtime/` build directory are removed. A server-only composition exists for tests/CLI-style deployments, but it is selected as a bundle/profile, not switched by a user setting or query parameter.

## Replacement and evidence

A component is replaceable at a package/bundle boundary only after a contract test proves its behavior. This applies to runtime engines (Nexus/re-frame2), editors (CodeMirror), UI compilers, storage engines and statecharts. Do not add a dependency merely to match a diagram. Keep design foundations as documents until a rule can be expressed and tested.

## Preserve user contracts

PIM files, `/v1` EDN, `/api` commands, Markdown page paths, CLI/MCP interfaces and approved UX outlive internal package moves. Data migrations and operational-vault changes require a separate approved dry run; this branch does not rewrite user data.
