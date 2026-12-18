---
author: deepseek
title: Architecture
human_read_pct: null
---
# Architecture

이 디렉터리는 **계층을 가로지르는** 조합·호환·운영을 다룬다. 계층별 페이지는 [문서 지도](../index.md)에서 찾는다.

- [Information Substrate v0.4 인수 원장](information-substrate.md) · [P1 파일 관측/MRR](file-observation.md) — 현행 저장 책임과 작은 읽기 슬라이스.
- [저장소 토폴로지](store-topology.md) · [Blob / Artifact / Revision / Representation / Locator](blob-and-representation.md) — 정본·관측·표현·복구의 경계.
- [Git revision store](revision-git.md) — Markdown snapshot, bare shadow repo, manual snapshot 계약.

1. [현행 Platform API](platform-api.md) — 무엇이 구현이고 무엇이 후보인지 한 장으로 확인.
2. [Packages](packages.md), [Composition model](composition-model.md), [Bundles and profiles](bundles.md) — app 하나, host profile, 조합과 소유권.
3. [호환 계약](contracts.md), [API v1](api-v1.md), [CLI](cli.md), [MCP](mcp.md) — 제품 외부에서 의존하는 표면.
4. [현행 인벤토리](current-inventory.md), [이행 원장](refactor-map.md), [결정 현황](decisions.md), [ADR](../adr.md) — 어떤 것이 이미 작동하는지와 결정 상태.
5. [개발](dev.md), [릴리스](release.md), [PWA](pwa.md) — build/test/hosting. 실험 Lab은 [앱 안 별도 빌드](../../apps/qs/lab/README.md)이며, product URL에 `?surface=lab` 스위치는 없다.

[승인 UX 원본](../approved/ux.md)은 사람이 소유한다. 구현 중 읽을 때는 [공통 컴포넌트·주소](../ui/ux/components.md), [Desktop](../ui/ux/desktop.md), [Mobile](../ui/ux/mobile.md)을 함께 본다.
