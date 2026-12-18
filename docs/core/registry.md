---
title: 레지스트리 — 정의, 카탈로그, 인덱스
status: current inventory
human_read_pct: null
---
# 레지스트리 — 정의, 카탈로그, 인덱스

**공통 `Registry` 프로토콜은 없다.** 코드에서 *registry*는 한 가지 구현이나 CRUD 인터페이스를 가리키지 않는다. 정의를 등록하는 경계, 정의의 읽기용 목록, 현재 살아 있는 인스턴스, 데이터 검색 결과를 따로 보아야 한다.

## 실제로 존재하는 것

| 종류 / 소유 | 주요 연산 | 정본과 메모리 수명 | 교체 지점 |
| --- | --- | --- | --- |
| 정의 스냅샷 · **core**, [`qs.core.registry`](../../packages/qs-core/src/qs/core/registry.cljc#L14-L43) | `snapshot(points, entries)`, `definitions-at(snapshot, point)`; 정확한 ref는 `:by-ref` 맵에서 조회 | caller가 준 정의의 순서 보존 벡터 + 불변 맵. 생산 web에서는 부팅 시 조립 | 입력은 어느 곳에서 가져와도 된다. 스냅샷의 내부 표현이나 저장소를 선택하는 SPI는 없다. |
| 커맨드 카탈로그 · **base**, [`qs.command.catalog`](../../packages/qs-base/src/qs/command/catalog.cljc#L5-L39) | `index`, `metadata`, `namespaces` | 정의 벡터 → ID→커맨드 맵. 메타데이터 투영에서 handler는 제외 | 순수 함수라 입력과 호출 지점은 교체 가능; 공통 registry 구현체는 아니다. |
| 커맨드 실행표 · **runtime**, [`qs.commands`](../../packages/qs-runtime/src/qs/commands.cljc#L7-L22) | `create!`, `invoke!`, `execute!`, `cancel-request!` | app 인스턴스 소유 `atom`: `:catalog`와 진행 중 request의 `:active` 맵. 종료 시 비움 | 등록/제거용 `register!`는 없다. 부팅 시 전체 정의를 받아 만든다. 커맨드 정의는 현재 core 스냅샷의 `:command` 항목이 아니다. |
| Space 등록부 · **base**, [`qs.spaces`](../../packages/qs-base/src/qs/spaces.cljs#L11-L94) | `registry-file`, `load`, `ensure!`, `find-space`, `list-spaces`, `space-root` | workspace `spaces.edn`을 부팅 시 `<root>/spaces.json`에 이름 기준 반영; 조회 시 JSON 파일을 읽음 | root/manifest 경로를 지정할 수 있지만 Node 파일 구현은 고정이다. |
| 플러그인·번들 발견/선택 · **host / runtime** | [`qs.discovery`](../../packages/qs-host/src/qs/discovery.cljs#L32-L53)의 `plugins`, `registry`, `report`; [`qs.modules`](../../packages/qs-host/src/qs/modules.cljs#L243-L260)의 `load-selected`; [`resolve-profile`](../../packages/qs-runtime/src/qs/runtime/composition.cljc#L43-L70) | 디렉터리 manifest, 발견용 JSON 인덱스, profile/bundle EDN은 별개. 부팅은 app catalog + profile + 허용된 manifest/코드 경로 사용 | 발견 목록에 있다고 실행되지 않는다. 별도 설치 저장소/동적 등록 API가 아니다. |
| Workbench 뷰 투영 · **app** | [`legacy-plan/read-plan`, `views-of`, `containers-of`](../../apps/qs/src/qs/workbench/legacy_plan.cljs#L31-L72); [`qs.workbench/assemble`, `payload`](../../apps/qs/src/qs/workbench.cljs#L130-L200) | 부팅 스냅샷 → 요청한 Space의 config·placement를 합쳐 `:views`와 `:containers` EDN 생성 | 뷰 선언과 배치는 확장 가능. **제품 renderer 등록부는 없음**. |
| UI catalog / widget 표 · **UI lab** | [`qs.ui.catalog/assemble`](../../packages/qs-ui/src/qs/ui/catalog.cljc#L170), [`qs.ui.semantic/views-at`, `plan`](../../packages/qs-ui/src/qs/ui/semantic.cljc#L29-L54), [`qs.ui.zag`](../../packages/qs-ui/src/qs/ui/zag.cljs#L14-L24)의 live widget 조회·생성·dispose | 정적 EDN 문서의 컴파일 결과와 브라우저 live 핸들은 다른 맵. lab에서 조립하며 제품의 대체 registry가 아니다. | 선언 데이터 입력은 교체 가능. DOM 구현 binding은 `qs.ui.zag` 어댑터 쪽이다. |
| Object Index / PIM 저장 · **feature/domain** | [`qs.objects/inbox`, `refresh!`](../../plugins/qs-objects/src/qs/objects.cljs#L362-L422); [`qs.pim/query`, `changes`](../../packages/qs-pim/src/qs/pim.cljs#L751-L779) | Object Index는 Markdown·모델·Time Inbox에서 다시 만드는 읽기 투영. PIM `/v1`은 별도 현재 상태·commit 이력에 접근 | 재생성 가능한 인덱스와 지속 사용자 데이터의 교체 조건이 다르다. 같은 registry로 묶지 않는다. |

## Definition registry가 담는 것

“이 **조합**에 어떤 선언이 있고, 누가 소유하며, 어느 선언을 참조하는가?”가 질문이다. 예를 들어 Explorer의 뷰 정의는 `[:view "explorer"]`, 그 뷰가 놓일 컨테이너 정의는 `[:container "ilhs"]`이다. 스냅샷 entry는 `:point`, `:id`, `:owner`, `:value`, 선택적 `:requires`를 갖는다. `:owner`에 plugin/파일 출처를 싣는 것은 caller의 정책이다.

- **core가 확인:** caller가 제공한 point 집합, ID 형태, owner 존재 여부, value 키 존재 여부, 중복 `[point id]`, `:requires` 대상 존재 여부. 성공하면 원래 순서의 `:entries`와 `:by-ref`를 돌려준다. `definitions-at`은 현재 `:entries`를 순회해 value만 뽑는다.
- **core가 결정하지 않음:** 어떤 point가 있는지, point별 value 스키마, 의존성 순환/활성화 순서, 권한, load/unload, 직렬화, 캐시, 핸들러 실행. `:requires`는 여기서는 존재 검사이고, bundle 순서는 별도의 resolver가 결정한다.
- **제품 Workbench가 넣는 것:** `:plugin`, `:view`, `:container`, `:data-module`, `:code-feature`. 마지막 항목은 신뢰된 구현을 나중에 찾기 위한 **경로 참조**이지, 실행한 모듈이나 live 인스턴스 자체가 아니다. `:value`를 core가 거르는 것은 아니므로 “모든 값이 EDN으로 안전하게 저장된다”는 뜻도 아니다.

즉, **어떤 코드가 붙을 수 있는지의 명부**이지, 화면에 열린 widget, 할 일의 현재 상태, 키 이벤트 큐, Markdown에서 발견한 객체, 사람의 기록·사실을 넣는 저장소가 아니다. ref의 각 영역은 [식별자와 참조](identity.md)에서 구분한다.

## `.catalog`라는 이름의 범위

메타데이터나 선언을 검증·정리하여 **열거하고 찾아볼 수 있는 읽기 모델**을 만드는 namespace라는 관례로 읽는 것이 적절하다. `qs.command.catalog`는 `index`/`metadata`/`namespaces`, `qs.ui.catalog`는 EDN 문서 `assemble`과 UI 검증으로 기능이 다르다. 파일 접미사에 런타임 의미가 붙거나 공통 프로토콜을 구현하는 것은 아니다. [app manifest](../../apps/qs/server.bundle.edn)의 `:catalog`는 읽을 bundle EDN 경로 목록, `qs.discovery/registry`는 발견 정보다. 둘 다 이 namespace 관례와 별개다.

## 앞으로 추상화할 때

먼저 `snapshot → lookup/list → explain(owner, refs, diagnostics)`처럼 실제로 공통인 **읽기 관례**를 맞춘다. `put/delete/watch`를 모든 표에 요구하지 않는다. core 정의는 값으로 유지하고 runtime은 publish와 수명만 소유한다. `qs.page/read-one`의 reader 함수처럼 **I/O가 발생하는 쪽에만** 좁은 port를 두면 in-memory fixture와 Node 구현을 비교할 수 있다. 디스크/메모리 간 선택이 필요한 첫 사례는 [인덱스 투영](../features/markdown-objects.md)이지, 모든 정의를 담는 범용 DB가 아니다.
