---
title: 주소를 보여주는 Inspector
status: proposed
human_read_pct: null
---
# 주소를 보여주는 Inspector

좋은 시스템은 사용자가 대상에서 시작해 **어디에 선언됐는지 → 왜 여기 있는지 → 어떤 동작이 어떤 상태를 바꿨는지** 스스로 알아볼 수 있게 한다. 화면에 늘 많은 글자를 붙이라는 뜻은 아니다. 주소는 개발 모드에서 짧게 보이고, 한 번 더 열면 실제 정의·결정 근거로 이어져야 한다.

**탐색 표면 방향 (2026-12-13):** 전역 EAV history·API reference·definition 탐색은 **LHS**의 탐색 영역으로 두고, RHS는 현재 문서/선택의 최소 맥락 뷰로 줄이는 것을 목표로 한다. 이 Inspector의 세부 뷰도 LHS로 옮길지 사례를 보며 결정한다. [디자인 원칙](../foundations/theory/architecture-principles.md#탐색-표면--lhs는-전역-rhs는-현재-맥락)

## 지금 어디까지 있나

- `GET /api/workbench?space=…`로 선택된 view/container, command metadata, config provenance/diagnostics를 볼 수 있다([route](../../apps/qs/src/qs/workbench/host.cljs#L114-L121), [payload](../../apps/qs/src/qs/workbench.cljs#L172-L200)). 이 데이터가 그대로 UI DOM 전부를 설명하지는 않는다. CSS와 `data-wb-*`는 일부 browser test hook이다.
- 서버 handle의 `inspect()`는 구성과 제한된 [application trace](../../packages/qs-runtime/src/qs/runtime/application.cljs#L9-L17)를 반환한다. 공개 UI Inspector로 노출된 것은 아니다. 제품의 [개발자 명령](../../apps/qs/src/qs/ui/workbench.cljs#L227-L231)은 안내를 남기는 placeholder이며 페이지 오른쪽 Inspector는 별개의 도메인 뷰다.
- [Lab](../../apps/qs/lab/src/qs/ui/browser.cljs#L115-L156)의 `qsRuntimeLab`은 실험 전용. 제품 전역에서 사용할 수 없다.

## 사례와 가져올 것

| 사례 | 실제 기능 | QS에서 작게 시도 |
| --- | --- | --- |
| [Emacs `describe-key` / `where-is`](https://www.gnu.org/software/emacs/manual/html_node/emacs/Key-Help.html) | 키/메뉴를 눌러 연결된 command 설명을 보고, command에서 역으로 binding을 찾음 | **Explain key**: 현재 focus와 일치한 command, 나온 config 층, 왜 다른 binding이 이기지 못했는지. |
| [VS Code Inspect Context Keys](https://code.visualstudio.com/api/references/when-clause-contexts#inspect-context-keys-utility) | 요소를 클릭하여 그때의 when/context 값을 콘솔에서 확인 | **Inspect element**: view ID, type, container·slot, `[point id]`, owner manifest 및 활성 context/조건. |
| [re-frame2 Xray](https://day8.github.io/re-frame2/xray/)와 [pinned 개요](https://github.com/day8/re-frame2/blob/a76a8945390131f82093c926c37f70f356d59feb/README.md) | 등록 정의와 실행 epoch/trace를 따로 열람하고 source에 접근 | 정적 definition 탭과 최근 action/command 탭을 연결. 새 엔진 채택이나 time travel은 선행 요구가 아니다. |
| [Glamorous Toolkit](https://gtoolkit.com/) | live 대상에 그 대상에 맞는 설명 뷰를 붙이는 moldable inspection | “이 input이 왜 막혔나”, “이 backlinks 행의 원문은 어디인가”에 맞는 owner-specific 읽기 뷰. |
| [SQLite `EXPLAIN QUERY PLAN`](https://sqlite.org/eqp.html) | 결과뿐 아니라 query가 index를 썼는지 scan했는지 보여주는 디버깅 표면 | **Explain projection**: source/프로젝터·버전, ready/stale, watermark, fallback 원인. 사람이 읽는 출력과 안정 wire API는 분리. |

## 첫 화면의 최소 정보 (후보)

1. 개발 모드에서 실제 요소를 찍으면 [주소 문법](ux/components.md#주소는-타입이-있는-값)에 맞게 `Explorer · ilhs / items · qs-workbench/explorer`를 표시. 현행 ID를 바꾸거나 DOM 경로를 영속 ID로 약속하지 않는다. 선언되지 않은 chrome은 `app-owned`로 표시하며 registry 항목을 꾸며내지 않는다.
2. Panel에서 **definition → effective placement → instance**의 순서로 열고, 출처 파일과 `when`/config 우선순위·generation을 연결. Inspector의 설명은 실제 해석 결과에서 파생시켜 별도 수작업 표가 진실을 대신하지 않게 한다. hidden/missing/disabled도 각각 이유를 제시한다.
3. 읽기 전용/사용자 승인 기반으로 좁게 시작. 토큰, 원문·command 인자/절대 경로 등 민감값이 무조건 trace에 들어가지 않게 한다. 보통 모드에는 debug markup/trace 비용을 주지 않는다. 처음엔 하나의 Outline 뷰부터 주소/정의/원문까지 왕복한다.
