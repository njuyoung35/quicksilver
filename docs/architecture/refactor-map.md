---
author: deepseek
status: migration ledger
date: 2026-12-09
---
# Substrate v1 이행 원장

인수인계서 `0.2-refactor-proposal` §§4–7, 11을 구현 위치와 테스트에 연결한다. 결정 상태는 [decision ledger](decisions.md)에 분리했다. 빈 패키지나 미검증 엔진을 목표 트리 모양만 맞추려고 만들지 않는다. [기준 인벤토리](current-inventory.md)는 R0 결과, [공개 계약](contracts.md)은 이전 중에도 유지할 경계를 기록한다.

| 게이트 | 상태 | 산출물 / 인수 기준 |
| --- | --- | --- |
| **R0** 기준선 | 통과 | synthetic 루트 서버 smoke 74/74, legacy smoke, CLI 2/2, UI unit 19/171·browser 18/18. pack의 기존 누락을 기록. |
| **A1** Journal | 통과 | [CLI Journal](../../packages/qs/lib/journal.js)과 [사용법](../../packages/qs/README.md)은 기존 v1 Capture에 한 번만 쓴다. [실서버 계약](../../packages/qs/test/journal-v1.mjs)은 synthetic space에서 원문·zone 날짜·ref·영수증·재기동·export를 검증한다. 기존 Time Inbox는 독립 정본으로 유지한다. |
| **B1** Headless | 통과 | [앱 부트](../../apps/server/boot.mjs)에서 [headless 조합](../../apps/server/src/qs/main.cljs) 및 [브라우저 라우트](../../plugins/qs-workbench/src/qs/workbench/host.cljs)를 선택한다. [headless 계약 테스트](../../test/contract/headless.test.mjs)는 UI/런타임 소스 및 artifact 없는 staging에서 v1과 restart/retry를 검증한다. [페이지 계약](../../test/contract/page-operation.test.mjs)은 리스너 없이 실행된다. |
| **B2** 정의·자원 | 통과 | [Workbench](../../apps/workbench/src/qs/ui/workbench.cljs), [Lab](../../apps/lab/README.md), [공용 UI 디자인](../../plugins/ui/src/qs/ui/design/resources.cljs)을 분리했다. [브라우저 아티팩트 계약](../../ui-runtime/tool/check-bundle-boundary.mjs)으로 제품에 Lab 시드가 없음을 검증한다. [정의 계획](../../plugins/qs-workbench/src/qs/workbench/legacy_plan.cljs)은 코드 평가 전에 참조/충돌을 진단하고 시작 시 스냅샷으로 고정한다. |
| **A2** Task + Inspector | 일부 통과 | [도메인 규칙](../../plugins/pim/src/qs/pim/task.cljc)과 [PIM 커밋 연결](../../plugins/pim/src/qs/pim.cljs)은 Capture를 보존한 Task 파생·완료, stale/forged 거절, 상태-영수증 불일치 진단을 제공한다. [Inspector](../../apps/workbench/src/qs/ui/workbench/task_inspector.cljs)는 명시적 preview→commit, 실패 시 새 쓰기 자동 재시도 금지를 적용한다. [도메인](../../test/contract/task.test.mjs)·[브라우저](../../ui-runtime/test/browser/workbench.spec.mjs) 테스트가 synthetic fixture에서 확인한다. 전체 취소·crash 복구·외부 인증 UX는 별도다. |
| **B3** 실행·수명 | 일부 통과 | [실행 인스턴스](../../runtime/src/qs/runtime/application.cljs)와 [명령 실행](../../runtime/src/qs/commands.cljc)이 등록·취소·짧은 trace를 소유한다. [계약 테스트](../../test/contract/runtime-lifecycle.test.mjs)는 두 문맥·실패/역순 정리·늦은 완료를 검증한다. 엔진·스키마·인덱스 비교는 별도 게이트다. |
| **B4** 확장 | 일부 통과 | `bundles`의 명시 조합, data-only 정의·trusted 구현 결속, feature off와 dispose/실패 검증. [조합 테스트](../../test/contract/bundle-profile.test.mjs)와 [코어 registry 테스트](../../test/contract/definition-plan.test.mjs)가 있다. 동적 unload·외부 코드는 아직 아니다. |
| **B5** UI·기술 실험 | 보류 결정 | [decision ledger](decisions.md)에 re-frame2/Nexus/Statecharts를 아직 채택하지 않은 근거와 재개 조건을 기록했다. 현재 runtime의 두 문맥·늦은 완료·정리 계약은 B3 테스트로 고정했고, 후보 엔진의 실제 nbb 호스트·버전·정리 검증 없이는 의존성을 추가하지 않는다. |
| **R1** 배포·profile | 통과(패키징) | 생성된 제품 자산의 pack 포함 규칙을 수정했고, clean tarball을 별도 디렉터리에 풀어 `headless`·`declarative`·`legacy`를 각각 기동했다. declarative 제품 `/js/main.js`와 legacy `/assets/app.js`는 200, Lab 경로는 404였다. UI 기본값·legacy 제거·운영 데이터 이관은 별도 승인이다. |

## 파일 및 데이터 경계

| 현재 책임 | 목표 방향 (이동과 의미 변경을 분리) |
| --- | --- |
| 루트 dev/부트, HTTP, auth, fs | `hosts/node`로 Node 구현 분리, `apps/server`에 합성. 루트 CLI 및 DSH 진입점 호환. |
| workbench projection 및 UI 파일/페이지 명령 | UI 플러그인에서 소유. domain 페이지/space는 `plugins/pim` 내부에 두고 서버/브라우저 transport에 투영. |
| 명령의 등록과 invocation | command 정의 및 application-local runtime 분리. 초기에 기존 식별자와 wire effects 유지. |
| PIM preview/commit 및 Objects | 기존 디스크 형식·원본·정의 유지. provider와 domain 정책을 단계적으로 분리. |
| Replicant 제품, Zag lab, 컴파일러 | 앱별 진입점과 fixture 소유를 분리하고, 공통 렌더링/디자인을 `plugins/ui`로. 선언에 적힌 위젯과 실제 bind된 위젯을 구별. |
| 배포의 `index.js`/Cordis 패치, CLI/MCP, legacy Lit | 구조 개선 중 호환을 유지. QS 조합과 DSH 설치를 혼동하지 않고 rollback 표면 삭제는 별도 승인. |

Source-only 이행은 운영 vault를 수정하지 않는다. 파일 정본 이관이 필요해지면 synthetic 복제본의 dry run, 변경 개수·hash·ref 검증, export/restore, rollback을 먼저 준비한다.
