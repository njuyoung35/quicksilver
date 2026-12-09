---
author: deepseek
status: refactor baseline
date: 2026-12-09
---
# Substrate v1 기준선 (R0)

> **2026-12-09 branch note:** 아래 R0는 기준 SHA의 관측 기록이다. 이행 후에는 `apps/server`·`hosts/node`·`plugins/pim`·`plugins/base`·`apps/workbench`·`apps/lab`·`plugins/ui`·`core`·`runtime`·`bundles`로 나뉘었다. branch smoke는 v1 Task와 composition, 8개 contract tests·79개 server checks·21개 browser tests까지 포함한다. 정확한 경로와 게이트는 [refactor-map](refactor-map.md)와 [contracts](contracts.md)를 따른다.

인수인계서 `0.2-refactor-proposal`의 기준 SHA `97be4df6e43669fdcf9053decad6bca7629075c2`는 작업 시작 시 로컬 `main` 및 `origin/main` 추적 ref와 일치했다. `refactor/substrate-v1`을 이 SHA에서 분기했다. 이번 세션에서는 세션 쓰기 경계 안의 `.cache/qs-substrate` worktree를 사용한다. 원래 `main` 작업 트리, `legacy` 브랜치, 운영 데이터·DSH 프로필은 변경하지 않는다.

이 페이지의 R0 결과는 **기존 구현을 새 worktree에서 다시 테스트한 결과**다. 서버 smoke의 space manifest를 임시 synthetic fixture로 격리한 것과 CI 경로 변경 이외에 실행 코드는 기준 SHA와 같다.

## 실행 그래프와 소유권

도식의 경로는 일반 파일명이 아니라 기준 SHA의 역할을 나타낸다. 실제 이행 경로는 [이행 원장](refactor-map.md)을 따른다.

```text
DSH apply / node dev → nbb bootstrap → server routes → spaces / PIM v1 files
                                     → workbench plugin (required in R0)
                                     → legacy Lit OR declarative Replicant
                                                               └ lab entry / Zag
CLI / MCP → authenticated /v1 EDN → PIM v1
```

| 대상 | R0 소유와 경계 |
| --- | --- |
| Node host | `nbb` 1.6.215와 Node I/O; `markdown-it` 15.0.3은 HTML 표현 전용. 서버가 workbench/UI 라우트와 PIM 라우트를 동시에 조립한다. |
| `qs-workbench` | UI 선언/renderer metadata, 프로그램 등록 명령 외에 현재 spaces 및 Markdown HTML namespace까지 쥔다. 단순 `clientDir` 변경은 headless를 만들지 않는다. |
| PIM | Markdown 공간, `.qs/pim/`의 기존 파일 정본과 `/v1`; Objects의 `.qs/entries.edn`은 별도 정본. Journal에서 이중 쓰지 않는다. |
| legacy UI | esbuild/Squint/Tailwind, Lit 3.3.3, Zag Menu/Vanilla 1.49.0, CodeMirror 6. 현재 fallback 기본이자 parity 비교 대상. |
| declarative UI | shadow-cljs 3.5.15 + Replicant 2026.07.1, Zag Collapsible/Vanilla 1.49.0, Lucide 1.88.0. 실제 워크벤치·실험 lab은 같은 브라우저 진입점의 다른 경로다. |
| CLI/MCP 배포 | 독립 `@njuyoung35/qs` 0.1.0; MCP SDK, `edn-data`, `zod`. 서버 구현이 아닌 `/v1` 계약에만 의존해야 한다. |
| 자원 | 제품에 필요한 token/recipe/theme와 실험을 위한 9종 EDN seed가 같은 로더를 사용한다. PWA, DSH patch/locale/preview, docs/book은 다른 소비자를 갖는다. |

## 2026-12-09 로컬 검증

Node 24.23.0, OpenJDK Zulu 21.0.13.1, 기존 Playwright Chromium cache를 사용했다. 세 npm workspace의 기존 lockfile을 `npm ci --prefer-offline --no-fund --no-audit`로 재현했다. 루트의 `esbuild`·`@parcel/watcher` install script 경고가 있었으나 스크립트를 추가 승인하지 않았고, 잠긴 플랫폼 바이너리로 빌드가 통과했다.

| 명령 (이행 이전 경로 기준) | 결과 |
| --- | --- |
| `npm run check` | 통과 |
| `node client/build.mjs && node client/smoke.mjs` | esbuild/Squint/Tailwind 및 legacy smoke 통과 |
| `node server/smoke.mjs` | synthetic root에서 **74/74** 통과: UI 명령, 파일/Objects, v1 preview/commit/history/query/blobs, PWA |
| `npm --prefix packages/qs test` | CLI transport **2/2** 통과 |
| `npm --prefix ui-runtime test` | **19 tests / 171 assertions** 통과 |
| `npm --prefix ui-runtime run build` | 선언형 release build, 경고 0 |
| `npm --prefix ui-runtime run test:browser:built` | Chromium에서 **18/18** (lab 9 + 실제 synthetic 서버 워크벤치 9) 통과 |
| `QS_UI_MODE=legacy node ui-mode.mjs status` 및 `declarative` 모드 | 두 profile의 로컬 build가 준비됨. 저장소 기본값은 legacy |
| 루트 `npm pack --dry-run --ignore-scripts --json` | **149** 파일. legacy HTML 포함, root Cordis patch와 선언형 HTML/JS는 미포함 — R1에서 해결할 기존 격차 |
| CLI `npm --prefix packages/qs pack --dry-run --ignore-scripts --json` | **8** 파일. upstream CLI 배포 형식 기준선 |

재현할 때 Maven/Playwright 설치와 시스템 의존은 환경별로 준비하고, 워크스페이스 쓰기 정책에서는 npm cache를 쓰기 가능한 위치로 지정한다. 예를 들어 이 컨테이너에서 `npm_config_cache=/workspace/quicksilver/.cache/npm`, `JAVA_HOME=/workspace/quicksilver/.cache/qs-ui-tools/zulu21.54.201-ca-jdk21.0.13.1-linux_x64`, `PLAYWRIGHT_BROWSERS_PATH=/workspace/quicksilver/.cache/qs-ui-tools/playwright`를 사용했다. GUI·개인 space에 연결하지 않았다. 로컬 아티팩트 확인은 패키지에서 실제로 부팅되는지 또는 설치된 DSH 프로필에서 로드되는지의 검증과 구분한다.

**보존 게이트:** [v1 API](../api-v1.md), [명령](../commands.md), [승인 UX](../approved/ux.md)와 UI profile별 동작. root와 UI CI에서 공용 경로 변경을 시험하며 합성 fixture에 실제 deployment space manifest를 전달하지 않는다.
