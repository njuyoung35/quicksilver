# Quicksilver

웹 위에서 동작하는 로컬 퍼스트(Local-first)·오프라인 우선 마크다운 문서 및 지식 워크벤치입니다. 개인 기록과 연구를 넘어, 플러그인 아키텍처를 통해 다양한 전문 워크플로우로 확장하는 것을 목표로 합니다.

## Prerequisites & Quick Start

도구 버전은 [`mise.toml`](./mise.toml)에서 선언적으로 관리합니다. 호스트에는 `git`과 `mise`만 준비되어 있으면 됩니다.

```bash
mise trust && mise install
mise x -- bb doctor
mise x -- clojure -M:poly info

```

## Workspace Layout

Polylith 아키텍처를 따르며, 각 컴포넌트의 공개 계약은 `quicksilver.<component>.api` 네임스페이스로 제한합니다.

* `bases/` — 런타임 진입점 (웹 앱 부트스트랩 등 조립 전용)
* `components/` — 순수 도메인 모델 및 어댑터 모듈
* `projects/` — 배포 단위별 빌드·패키징 설정
* `development/` — 통합 REPL 개발 경로
* `scripts/` — Babashka 기반 환경·정합성 검증 도구 (`doctor`, 그래프 감사 등)
* `docs/` — 확정된 정본 문서 및 트랜잭션 체인지로그
* `notes/` — 보류된 아이디어·사유 로그 (현재 구현 스펙 아님)

## Governance & Docs

모든 의미 있는 코드 변경은 트랜잭션 로그(`docs/tx/`)를 근거로 진행하며, 정적·구조적 정합성 게이트를 통과해야 합니다.

* [AGENTS.md](https://www.google.com/search?q=./AGENTS.md) — 에이전트 실행 규약 (`mise x --`, TX 범위 준수, 종료 게이트)
* [docs/glossary.md](https://www.google.com/search?q=./docs/glossary.md) — 도메인 핵심 어휘 및 금지 동의어
* [docs/architecture.md](https://www.google.com/search?q=./docs/architecture.md) — 모듈 의존성 경계 및 웹 빌드·배포 방향
* [docs/invariants.md](https://www.google.com/search?q=./docs/invariants.md) — 시스템 불변식
* [docs/adr.md](https://www.google.com/search?q=./docs/adr.md) — 주요 아키텍처 의사결정 기록 (Append-only)
* [docs/tx/](https://www.google.com/search?q=./docs/tx/) — 작업 단위별 트랜잭션 체인지로그