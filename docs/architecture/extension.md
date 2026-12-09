---
author: deepseek
title: Extension model
date: 2026-12-09
---
# Extension model

The extension boundary is **package → bundle/profile → plugin → contribution**. `module` is retired as a public selection unit; legacy `.mod.cljc` manifests are compatibility inputs only.

## Units

| Unit | Responsibility |
| --- | --- |
| package | Implementation/contracts with an import direction (`qs-core` … `qs-pim`) |
| bundle | Composition of packages/plugins/providers/features |
| profile | Named bundle/feature/binding selection (`server`, `workbench`) |
| plugin | Identity + declared contributions (`plugin.edn`) |
| contribution | View/container/command/device/input-prefix definition |
| adapter | Trusted implementation bound by the host (renderer/engine/service) |
| instance | Process-local live object/resource; not serialized as a definition |

## Contribution rules

1. A declaration is read and validated before any trusted implementation is bound.
2. A data-only plugin is never evaluated as code.
3. Only modules explicitly listed by the selected plugin/bundle can execute, and only from the shipped plugin root.
4. Duplicate IDs, missing dependencies and unknown containers are diagnosed before activation.
5. Deactivation releases owned resources in reverse order; failed activation leaves the previous composition intact.
6. A feature is additive. If a choice is mutually exclusive at the product level, use a bundle/profile, not a runtime mode.

## Workbench plugins

The former monolithic `qs-workbench` plugin is split into shell, explorer, editor, dock and palette plugins. Existing view/command IDs and placement/config provenance are preserved. Server-side workbench assembly, hosting and routes belong to `bundles/qs-workbench`, not to a feature plugin.

## Compatibility

The existing `plugin.edn`/`:qs/module` parser remains for branch migration. It is a compatibility edge, not the model for new extensions. New extension work should add a plugin contribution or a bundle feature; see [bundles](bundles.md).
