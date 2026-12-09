---
author: deepseek
---
# docs/_agent

이 디렉토리는 **에이전트(deepseek)가 작성한 작업 문서**를 사용자·프로젝트 문서와 격리하는 곳이다. `docs/`의 나머지 페이지는 프로젝트의 공식 문서(space 콘텐츠)이고, 여기는 초안·결정 기록·설치 로그·작업 노트다.

## 문서

- [Architecture snapshot](architecture.md) — 구현 시점의 구조와 결정 요약
- [Install log](installs.md) — 컨테이너에 설치한 도구와 재현 명령
- [Drafting: effect boundary](draft-effect-boundary.md) — Clojure 코어 / JS·TS 엣지 경계 초안
- [Drafting: UI layers](draft-ui-layers.md) — 선언·토큰·테마·구체값 계층, VS Code UX 용어
- [Drafting: plugin tiers & editor](draft-ecosystem.md) — 플러그인 티어, CodeMirror 6 위치, 경로 해석
- [Drafting: client architecture](draft-client-architecture.md) — SCI vs 서버 EDN → JS 레지스트리, DOM/스택
- [Drafting: naming](draft-naming.md) — 용어·계약·패키지, workbench/dock/inspector, editor 계열
- [Drafting: plugin dependencies](draft-plugin-dependencies.md) — 라이브러리·계약·플러그인·서비스 의존
- [Drafting: resolvers](draft-resolvers.md) — space별 경로 해석 스키마
- [Drafting: tooling](draft-tooling.md) — qs CLI, 템플릿, 검증·테스트
- [Drafting: single-file modules](draft-single-file-plugins.md) — module = `<name>.edn`, plugin = DSH 번들, qd·컴포지션
- [Drafting: assembly & config](draft-assembly-config.md) — 뷰 컨테이너 조립, config override, React-free 경로
- [Drafting: Lit + Zag renderer](draft-lit-zag-renderer.md) — Lit/Zag/light DOM, 상태 스토어, 마이그레이션
- [Contract v0](contract-module-v0.md) — module 스키마, 조립, config, `/api/workbench`, 렌더러 계약
- [Codebase boundaries review](review-codebase-boundaries.md) — core/UI/plugin 경계와 동작 경로 리뷰
- [Draft: extension taxonomy](draft-extension-taxonomy.md) — plugin + feature 2계층, 사례 조사, plugin 배분 계획
- [아키텍처 인수인계 후속안](plan-architecture-increments.md) — Daily Journal/Task Inspector와 UI 없는 부팅을 검증하는 이행 초안

## 규칙

- 에이전트가 작성한 마크다운에는 `author: deepseek` frontmatter를 남긴다.
- 공식 문서(`docs/*.md`)와 내용이 충돌하면 공식 문서가 우선한다.
