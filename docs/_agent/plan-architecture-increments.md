---
author: deepseek
date: 2026-12-09
status: proposal
baseline: 6d09e16
---
# 아키텍처 인수인계 후속안 — 기록 먼저, 경계는 실행으로 증명

> 12월 9일자 인수인계서 `0.1-handoff` §§3–7, 8–11, 13을 현재 코드와 대조한 의사결정 초안. 새 API 명세나 확정 ADR이 아니다. [기존 경계 리뷰](review-codebase-boundaries.md)와 [taxonomy 초안](draft-extension-taxonomy.md)을 읽되, 아래 변경 제안을 우선 검토한다.

## 1. 첫 결정: 코어의 역할을 폴더가 아니라 실행으로 판정한다

**권장: Journal을 지금 쓰게 만들고, 같은 기록 계약이 워크벤치 없이도 동작함을 증명한다.** 제품의 코어는 정보의 식별·조회·변경과 그 행위의 검증·실행 경계다. PIM의 모든 정책, Node 파일 저장소, HTTP, 화면은 코어 자체가 아니라 기본 조합이 선택하는 구현이다. 시간·출처·변경에 관한 형식적 근거는 설계 문서에 두고, 이번엔 ID 보존·원본/파생의 구별·허용된 전이만 테스트로 승격한다.

보고서의 `qs-core`·`qs-runtime`·`qs-base`·`qs-host`·`qs-ui`·`qs-pim`은 **책임 지도**로는 유용하지만 첫 PR의 패키지 목록은 아니다. 한 저장소에서 현재 빌드를 유지하고, 실제 의존 방향을 바꾼 뒤 경계를 검증할 수 있을 때만 옮긴다. 기존 [ADR-0014](../adr.md#L108-L112)와 [ADR-0017](../adr.md#L126-L130)에 대한 변경은 합의 후 새 ADR로 기록한다.

## 2. 지금 코드가 알려 주는 것

| 관찰 | 설계에 반영할 점 |
| --- | --- |
| [부트](../../boot.mjs#L82-L106)는 `qs-workbench` 소스를 필수 classpath로 추가하고 [서버](../../server/qs/main.cljs#L1-L17)는 그 명령·렌더링을 직접 require한다. `navigation/switch-space`는 [space를 읽으면서 workbench와 브라우저 효과를 만든다](../../plugins/qs-workbench/src/qs/commands/builtin.cljs#L64-L107). | 자산 경로만 비워서는 headless가 아니다. 페이지 데이터는 [`qs.spaces/read-page`](../../plugins/qs-workbench/src/qs/spaces.cljs#L263-L270), [`qs.pages`](../../plugins/qs-workbench/src/qs/pages.cljs#L1-L22)는 HTML 렌더러다. 둘을 통째로 `core`로 옮기지 않는다. |
| [워크벤치 HTTP 클라이언트](../../ui-runtime/src/qs/ui/workbench/http.cljs#L16-L29)는 JSON `/api`와 `store/patch`를 쓰지만, [CLI](../../packages/qs/lib/client.js#L53-L74)는 EDN `/v1`의 조회·preview·commit을 쓴다. [서버 smoke](../../server/smoke.mjs#L177-L252)는 v1 저장·조회·revision·이력도 이미 확인한다. | headless **사용 경로**는 있지만 headless **부팅 조합**은 없다. 전송 포맷을 통일하지 말고 서버 안쪽 데이터/행위 계약을 공유한다. 빠진 것은 UI 미로딩·격리·활성화 경계의 테스트다. |
| [Time Inbox](../../plugins/qs-objects/src/qs/objects.cljs#L151-L198)는 `.qs/entries.edn`, [v1 PIM](../../server/qs/pim.cljs#L27-L35)은 `.qs/pim/`에 각각 쓴다. [PIM space ID](../../server/qs/pim.cljs#L69-L75)는 모델이 없으면 이름 기반이고, [`ensure-model-page!`](../../plugins/qs-objects/src/qs/objects.cljs#L118-L130)는 UUID 모델을 만들 수 있다. | 새 Journal 이중 쓰기 금지. 첫 기록 후 모델 초기화·재기동을 해도 space/record ref가 바뀌지 않는 fixture가 필요하다. 이미 데이터가 있는 space의 ID 불일치는 조용히 재발급하지 않고 진단한다. |
| [EDN 조립](../../plugins/qs-workbench/src/qs/workbench.cljs#L187-L201)은 요청마다 파일을 읽지만, [코드 모듈](../../boot.mjs#L33-L74)은 한 번 평가되고 [명령](../../plugins/qs-workbench/src/qs/commands.cljc#L11-L30)·[기여](../../plugins/qs-workbench/src/qs/contributions.cljs#L9-L29)는 전역이다. [Workbench의 DSH 엔트리](../../plugins/qs-workbench/index.js#L1-L8)는 비어 있으며 QS의 파일 로더를 제어하지 않는다. | 현행은 `발견 = 실행`에 가깝다. DSH 행의 켜기/끄기와 QS 내부 활성화는 별개다. UI에서 숨기는 것과 서버에서 등록·실행하지 않는 것도 다르다. 첫 전환은 **명시적 조합, 재시작 적용**으로 제한한다. |
| [브라우저 엔트리](../../ui-runtime/src/qs/ui/browser.cljs#L164-L200)에서 lab과 제품이 갈린다. lab의 [semantic planner](../../ui-runtime/src/qs/ui/semantic.cljc#L110-L150)와 [Zag Collapsible](../../ui-runtime/src/qs/ui/zag.cljs#L4-L10)은 실행 중인 실험이다. 제품은 [자체 화면 상태와 effect 처리](../../ui-runtime/src/qs/ui/workbench.cljs#L95-L187)를 쓰며, [Inspector](../../ui-runtime/src/qs/ui/workbench/view.cljc#L185-L212)는 페이지 정보만 표시한다. | lab의 인스턴스/세대/폐기 경험을 재사용하되 제품 명령과 lab 명령을 합치지 않는다. 고정 화면에 새 타입을 EDN으로 보내도 저절로 렌더링되지 않는다. 처음에는 알려진 view 슬롯 하나와 신뢰된 빌드 내 renderer 한 개면 된다. |
| 체크아웃은 declarative 빌드를 찾지만 [`ui-mode.mjs`](../../ui-mode.mjs#L13-L37)의 저장소 기본은 `legacy`다. 루트 [`package.json`](../../package.json#L12-L42)의 npm pack dry run에는 선언형 HTML/JS와 루트 DSH 패치가 없다. [UI CI](../../.github/workflows/ui-runtime.yml#L3-L7)는 서버/플러그인만 바뀐 PR에는 실행되지 않는다. | 제품 기본 UI 전환과 독립 번들 배포를 별도 게이트로 본다. UI를 폴더에서 옮기기 전에 공용 의존 경로를 E2E 트리거에 포함시키고 실제 배포 형태로 smoke 한다. |

## 3. 첫 제품 슬라이스: Daily Journal → Task Inspector

**가정:** 한 space, 한 표시 시간대, 한 사용자. 새 Journal 기록의 정본은 기존 v1 PIM 파일 저장소를 사용하고, 기존 Time Inbox는 그대로 보존한다. 원본 이관·양쪽 조회 통합·자동 분류는 별도 결정이다. 파일/EDN을 유지하고 새로운 DB를 추가하지 않는다.

1. **기록만으로 완료되는 흐름부터.** 작은 Journal 화면에서 자유 텍스트를 원문 그대로 저장하고 같은 날 읽는다. 기존 [`:record/create`와 조회](../api-v1.md#preview-and-commit)를 재사용한다. fixture에 지원되는 `:pim/capture` 어휘와 space ID를 명시한다. 기록 instant와 표시 날짜를 구별한다. 현재 [v1 날짜 필터](../../server/qs/pim.cljs#L573-L604)의 UTC/문자열 자르기를 로컬의 ‘오늘’로 쓰지 않는다. 명시한 zone을 적용한 하루 경계와 서버 재기동 후 동일 ref·텍스트를 검증한다. 같은 원본을 읽는 CLI 및 EDN 내보내기로 복원을 확인한다.
2. **Task는 명시적으로 파생.** ‘Task로 만들기’는 새 Task와 원본 ref(가능하면 생성 당시 원본 revision) 연결을 만들고 Capture는 수정하지 않는다. `open → done` 한 흐름과 한 거절 사례로 시작한다. PIM 기록이 상태 정본, 화면은 투영, 브라우저는 입력·선택·대기만 소유한다. Inspector는 원본/현재 revision 및 마지막 변경의 접수 ID·결과/거절 이유를 보여 준다. `show-completed?` 같은 값 하나를 데이터로 바꾸고 되돌릴 수 있게 하면, 범용 런타임 없이도 사용자 가소성을 실제로 시험할 수 있다.
3. **검증과 성공 판정은 공통 커밋 경계에.** 새 행위에는 기대 revision과 안정된 변경 ID를 받는다. 기존 [PIM patch](../../server/qs/pim.cljs#L356-L374)는 전이 규칙이 없고 [기대 revision](../../server/qs/pim.cljs#L435-L441)은 생략 가능하다. 따라서 새 Task의 관리 필드/출처는 UI뿐 아니라 v1 generic mutation에서도 같은 불변량을 강제하거나 우회 쓰기를 거절한다. [기존 영수증 대조](../../server/qs/pim.cljs#L443-L450)를 활용하되 브라우저의 [요청별 `requestId`](../../ui-runtime/src/qs/ui/workbench/http.cljs#L23-L29)를 내구성 있는 변경 ID로 재사용하지 않는다. [상태→커밋 로그→영수증](../../server/qs/pim.cljs#L502-L525)은 순차 파일 쓰기다. 응답 유실/중간 오류는 상태를 재조회해 확인하며, 확인 전 `done`이나 새 ID로 재시도를 약속하지 않는다.

UI와 CLI/REPL의 동일성은 **같은 handler/검증 경계와 결과**를 뜻한다. 현재 CLI의 generic `preview`/`commit`은 Journal/Task 명령이 아니다. 첫 증명은 UI 쓰기를 v1 CLI로 읽고 동일 ref를 확인하는 것, 다음 증명은 UI와 서버 REPL(또는 얇은 CLI 어댑터)에서 같은 상태 전이 함수와 오류를 사용하는 것이다. 어느 쪽도 다른 쪽의 응답 형식이나 브라우저 효과를 import하지 않는다.

권한은 effect/기능 토글에 기대지 않는다. [v1 scope 검사](../../server/qs/api.cljs#L29-L42)와 [기존 브라우저 호스트 경계](../api-v1.md#L64-L79)를 유지한다. 새 UI 쓰기는 호스트가 확인한 주체·공간으로만 실행하고, 클라이언트 `context`를 권한 근거로 사용하거나 서버 Bearer 토큰을 브라우저에 배포하지 않는다. 안전한 동일 경계를 확보하는 작업이 예상보다 크면, 첫 전달은 **Markdown 일지 저장·다시 열기·내보내기**로 줄인다. 그 경우 PIM에도 사본을 쓰거나 Task까지 완료했다고 하지 않는다.

## 4. 분리할 경계와 확장 단위

### 부팅 및 의존 방향

- [DSH 마운트](../../index.js#L63-L90)와 [독립 개발 진입점](../../dev.mjs#L1-L8)은 조합의 어댑터다. [`start()`](../../boot.mjs#L82-L116)의 공통 기반에서 workbench 고정 classpath를 제거하는 테스트는 **UI 빌드도 workbench 디렉터리도 없는 fixture**로 한다. 호스트는 필요한 HTTP·파일·시계만 붙인다. 외부 서비스 카탈로그 전체, `app.run`/Frame 전면 도입은 하지 않는다.
- 첫 추출 후보는 양쪽에 이미 있는 **페이지 읽기**다. 명시적 문맥과 페이지 읽기 함수만 받아 **리스너 없이도** 호출되게 한다. [UI `navigation/open-page`](../../plugins/qs-workbench/src/qs/commands/builtin.cljs#L50-L62)와 [v1 페이지 조회](../../server/qs/api.cljs#L132-L141)는 데이터를 공유하고 브라우저 history/overlay는 UI에만 남긴다. PIM 연산은 그 위에 별도로 조합한다. 기존 `/api`, `/v1`, command ID, URL은 UI 있는 조합에서 유지한다.
- Workbench 소유는 topology, UI 명령·효과 번역, 선택적 HTTP 셸/자산, browser 앱이다. `qs.pages` HTML은 별도 웹 렌더링 어댑터다. `ui-runtime` 안에서는 **제품 진입점/토큰**과 **lab/demo/seed**를 분리하는 것이 먼저다. [제품도 seed의 tokens/recipes를 사용](../../ui-runtime/src/qs/ui/workbench.cljs#L70-L81)하므로 seed 전체를 그냥 옮길 수 없다. generic Replicant/Zag 코드는 둘 이상의 소비 사례에서 공개 계약이 확인된 뒤에 라이브러리로 승격한다.

### Plugin → 선택적 Feature, 나머지는 서로 다른 축

| 용어 | 이번 제안 |
| --- | --- |
| **Plugin definition** | 식별자·버전·기여의 저작/검증 단위. 단일 EDN으로 충분할 수 있다. Artifact는 파일/패키지라는 운반 단위이며 npm이나 DSH 번들은 필수가 아니다. |
| **Binding / Instance** | QS 조합은 플러그인과 설정/구현을 선택한다. 실제 실행 인스턴스가 소유한 자원은 별도다. 첫 버전은 서버 조합당 한 활성화, 재시작으로 변경 적용. 공간/사용자 설정은 데이터와 표시 정책에 한정한다. |
| **Feature** | 선택 시 함께 활성화되는 **가산적 기여 묶음**. 선택 가능해야 하는 경우에만 추가한다. 버전/설치/수명주기를 별도로 만들지 않는다. 활성 집합은 서버 조합에서 한 번 결정하고 서버와 브라우저가 같은 결과를 소비. `none / declarative / legacy`는 기능이 아닌 배타적 호스트 선택이다. |
| **Contribution point / contribution** | 타입·중복·해석 정책과 그 정책에 들어오는 데이터/신뢰된 구현 참조를 구분한다. 처음엔 `operation`·`view` 정도로 검증한다. 메뉴 하나/뷰 하나는 플러그인이 아니다. 같은 ID의 우연한 last-wins를 피하고 소유자와 충돌을 진단한다. |
| **Module / Template** | `:modules`는 기존 로더 호환 어휘, 새 ‘사용자가 켜는 단위’가 아니다. `.cljc`는 구현 모듈일 수 있다. 템플릿은 data-only / 신뢰된 host adapter 같은 scaffold이며 폴더 구조나 별도 타입 계층을 강제하지 않는다. |

QS **bundle**은 플러그인·설정 조합, **profile**은 조합 선택이다. DSH의 설치용 npm bundle과 개념이 비슷해도 같은 포맷·해석기일 이유는 없다. 첫 합성은 `명시적 목록 → 데이터 읽기 → 의존/충돌 검증 → 고정된 구현 바인딩 → 활성화/폐기`다. 기능이 하나면 feature 목록을 생략한다. 묶음의 기본값을 profile에서 켜고 끄되 순환이나 꺼진 필수 의존성을 발견하면 수정할 조합을 알려 준다. `requires`는 파일/네트워크 권한이 아니다. 선언 검증과 코드를 실행하는 단계는 분리하고, 외부 경로나 네트워크에서 임의 코드를 로드하지 않는다. 새 보안 격리, 범용 patch, 동적 unload, scope 간 기능 상속은 그 필요를 검증하는 별도 과제다.

| 현재 인스턴스 | 우선 소유와 이름 |
| --- | --- |
| [qs-workbench](../../plugins/qs-workbench/plugin.edn) | ID 유지. 순수 UI 플러그인으로 좁힌다. Explorer/Palette/폼은 우선 기본 기여. CodeMirror는 필요할 때 editor adapter, 엔진이 코어인 것은 아니다. |
| [qs-mobile](../../plugins/qs-mobile/modules/qs-mobile.mod.cljc#L5-L20) | 모바일 drawer/swipe를 workbench의 선택적 feature로 증명. 기존 기본 동작은 유지한다. [브라우저 fallback](../../ui-runtime/src/qs/ui/workbench/model.cljc#L107-L110) 때문에 EDN만 빠져도 여전히 모바일 drawer가 뜰 수 있다. feature off에서 drawer와 handler가 실제로 없어지고, 기본 반응형 화면은 남는지 테스트한다. |
| [qs-objects](../../plugins/qs-objects/plugin.edn) | 지금 ID를 유지하고 **PIM 도메인 제공자와 워크벤치 표면**을 분리한다. capture/상태/조회는 UI 없이 호출 가능해야 하며, Inbox/Task Inspector는 그 위의 기여다. 독립 배포/수명이 필요하기 전에는 capture/index마다 설치 단위를 만들지 않는다. `qs-pim`은 나중에 검증된 기능을 모은 논리적 조합 이름으로 검토한다. |
| [hello](../../plugins/hello/modules/hello.edn) | 단일 EDN 템플릿 후보. 선언된 `:host`가 현재 부트의 코드 파일 로드 조건을 충족하지 않으므로 실행 가능한 제품 플러그인으로 세지 않는다. |

## 5. 다음 작업 순서와 통과 기준

| 작업 | 통과 기준 |
| --- | --- |
| **A1 — 기록·복원 먼저** | 임시 space에서 자유 텍스트 → 저장 → 서버 재기동 → UI/CLI 조회·내보내기. ID/시간/원문이 유지된다. 모델 초기화 순서·하루 경계·쓰기 실패를 검증한다. 개인 데이터는 테스트 대상으로 쓰지 않는다. |
| **B1 — 작은 headless seam (A1과 병행)** | UI 아티팩트 및 `qs-workbench` 소스 없이 별도 프로세스로 부팅하고 space 목록·페이지 읽기·기존 v1 query/commit이 된다. UI 셸과 UI 명령은 등록되지 않는다. UI 있는 조합의 기존 smoke도 통과한다. 새 선언 포맷이나 독립 패키지가 이 단계의 선행조건이 아니다. |
| **A2 — Task + Inspector** | 원본을 고치지 않고 Task를 만들고, 최신 revision에만 전이한다. 잘못된 전이/권한 부족/충돌·실패를 이유와 함께 보여 준다. 새 `done` 쓰기는 확인된 커밋에만 반영. 중복 응답, 응답 유실, 공간 전환 후 늦은 응답, 재시작을 테스트한다. 키보드만으로 기록과 상태 변경이 가능해야 한다. |
| **B2 — 기여와 UI 경계 증명** | 두 조합(예: workbench 모바일 feature on/off, PIM UI on/off)을 테스트하고 명령/뷰/데이터 쓰기 권한을 서로 구분한다. 중복·누락 의존성은 시작 전 진단한다. 시작-종료 후 해당 인스턴스의 등록/리스너가 남지 않아야 한다. 그때 lab/제품의 빌드 자산 분리와 기존 ID 호환을 검증한다. |

초기 엔진은 현재 dispatcher/Atom + Replicant다. **Statecharts는 사용자 정의 프로세스용 채택 방향을 유지**하되, 첫 Task 규칙의 선행조건이 아니다. 하루 이내 spike에서 실제 서버 호스트(nbb) 실행 가능성, 데이터 정의/guard, 고정 입력에 대한 전이 재현, 재시작/정의 버전, 늦은 완료·취소와 중복 정본 없는 연동을 검증한다. 컴파일된 브라우저에서만 성공한 실험은 서버 채택 근거가 아니다. **re-frame2/Nexus는 별도 후보**다. 한 화면으로 제한해 같은 실패/취소/두 컨텍스트 시나리오에서 현재 방식보다 생명주기 코드가 줄고 종료 후 업데이트/구독이 남지 않을 때만 도입한다. 통과하지 못하면 현재 구현을 유지한다. 현재 작업에서 새 버전·호환성은 검증하지 않았다.

Malli는 두 번째 스키마나 오류 변환에서 실익이 보일 때, DataScript/EQL/Pathom은 파일 기반 조회로 부족한 실제 질의를 확인한 뒤 검토한다. Zag 전면 포팅, 범용 UI IR, DTCG/CEM import, 외부 플러그인 코드 실행, 레거시 제거는 첫 사용에 필요하지 않다.

**이번 리뷰에서 실행한 검증:** `npm run check`, CLI transport 테스트 2건, 로컬 모드/빌드 존재 확인, 루트 npm pack dry run. 새 부팅 조합이나 Journal/Task 동작 테스트는 설계 검증 기준이며 아직 구현·실행하지 않았다.
