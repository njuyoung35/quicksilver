---
author: deepseek
title: Quicksilver documentation
---
# Quicksilver documentation

This directory is the `docs` space itself and the human entry point to the repository. The branch is a single product with a product workbench and independently composable packages/bundles. There is no legacy/declarative UI mode and no runtime UI switch.

## Start here

- [Foundations: glossary](foundations/glossary.md) — package, bundle, plugin, feature, definition and retired terms.
- [Architecture](architecture/README.md) — package boundaries, bundles/profiles, plugin/feature layout, runtime adapters and contracts.
- [ADR](adr.md) — decisions, including the removal of UI modes and the Nexus/re-frame2 adapter policy.
- [Approved UX](approved/ux.md) — human-owned product UX (do not edit from agent work).
- [Development](architecture/dev.md) — build and test commands.
- [API v1](architecture/api-v1.md) and [commands](architecture/commands.md) — external and workbench contracts.
- [Composition model](architecture/composition-model.md) — one app, host profiles, bundle/plugin layers and space packs.
- [Platform API inventory](architecture/platform-api.md) — namespaces, functions, contracts and substrate completeness.
- [PIM split](architecture/pim-split.md) — flat page/record/task/calendar plugins and the composing bundle.
- [Command palette](architecture/command-palette.md) — plugin, keybindings, chords and matching research.

## Foundations

- [Architecture principles](foundations/architecture-principles.md)
- [PIM](foundations/pim.md)
- [Features](foundations/features.md)
- [Objects](foundations/objects.md)
- [Data formatting](foundations/data-formatting.md)

## Operations

- [CLI](architecture/cli.md)
- [MCP](architecture/mcp.md)
- [Release](architecture/release.md)
- [Extension model](architecture/extension.md)
- [Editor](architecture/editor.md)

## Working notes

[`_agent/`](_agent/README.md) contains branch-only working notes and install logs. It is not part of the product contract.
