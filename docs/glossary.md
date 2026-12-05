---
author: deepseek
---
# Glossary

용어 ID는 인용·링크용으로 고정한다. `<a id>` 같은 HTML 앵커는 렌더러(`html: false`)가 지원하지 않으므로 `TERM-nnn` 코드만 남긴다.

## 공통어

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-001` | **Resource** | 조회하거나 조작할 수 있는 대상이다. |
| `TERM-002` | **ID** | 대상의 식별자다. 장기 참조가 필요한 관리 대상에는 안정 ID를 발급한다. |
| `TERM-003` | **Core** | 등록·주소 해석·명령 실행을 맡는 런타임 표면이다. |
| `TERM-004` | **Space** | 자료와 원본 연결을 관리하는 논리 범위다. quicksilver에서는 마크다운 페이지 디렉토리이며 `spaces.edn`/`spaces.json`에 등록된다. |
| `TERM-005` | **URI** | 사람이나 클라이언트가 넘기는 주소 표기다. |
| `TERM-006` | **Ref** | 대상과 그 해석 문맥을 담는 값이다. 장기 보관 Ref에는 Space ID와 자원 ID를 담는 안을 검토한다. |
| `TERM-007` | **Locator** | 현재 공급자에서 원본을 찾는 위치다. |
| `TERM-008` | **SourceRef** | 기록에 붙인 원본 참조다. 필요하면 확인한 판본과 부분을 함께 기억한다. |
| `TERM-009` | **Revision** | 어느 상태를 읽거나 고쳤는지 비교하는 값이다. |
| `TERM-010` | **Anchor** | 구절이나 블록을 다시 찾기 위한 선택 정보다. 다른 판본에서 해석할 때 후보가 유일한지, 모호한지, 사라졌는지 밝힌다. |
| `TERM-011` | **Capture** | 내가 남긴 메모·관측·결정이다. Inbox와 Today에 나타나는 Capture는 같은 Ref를 사용한다. |
| `TERM-012` | **Projection** | 원본이나 조회를 바탕으로 만든 보기다. |

## 여섯 자원군

### 데이터·문서·이력

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-013` | **Document** | 읽고 보존하는 내용의 단위다. |
| `TERM-014` | **Buffer** | 열려 있는 편집 상태다. |
| `TERM-015` | **ChangeSet** | 기준 판본에 대한 변경을 나타낸다. |
| `TERM-016` | **Transaction** | 변경 적용의 경계를 정한다. |

추가 검토: Notebook·Cell·Block, Undo Tree, Kill Ring.

### 좌표·주석·구조

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-017` | **Selection** | 편집 문맥의 선택이다. |
| `TERM-018` | **Marker** | 활성 Buffer의 변경에 따라 위치를 갱신한다. |
| `TERM-019` | **Decoration** | 판본과 구간을 받아 표시를 더한다. |

추가 검토: 다중 선택, Fold·Narrowing, CST·AST, Diagnostic, Bookmark·Quickfix.

### 공간·표시

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-020` | **Frame** | 최상위 화면이다. |
| `TERM-021` | **Pane** | 화면 안의 배치 자리다. |
| `TERM-022` | **View** | 문서나 조회를 표시하는 단위다. 한 Buffer에 여러 View가 열릴 수 있다. |

추가 검토: 레이아웃 스냅샷, 탭, 보조 화면, Webview·Terminal, Face·Font.

### 입력·동작

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-023` | **Keymap** | 입력을 Command에 연결한다. |
| `TERM-024` | **Command** | 이름으로 호출하는 동작이다. |
| `TERM-025` | **Event** | 일어난 일을 나타낸다. |
| `TERM-026` | **Hook** | 정해진 시점이나 이벤트에 등록한 반응이다. |

추가 검토: Mode, 매크로, Advice, 입력 이벤트와 스트림.

### 실행·외부 I/O

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-027` | **Provider** | 원본의 읽기·열거 등 접근 기능을 제공한다. |
| `TERM-028` | **Mount** | Space의 경로를 Provider에 연결한다. |
| `TERM-029` | **Job** | 상태와 결과를 조회할 수 있는 실행이다. |

추가 검토: 감시자, 채널·PTY, 타이머, LSP·DAP, 워커·확장 호스트.

### Scope·메타 런타임

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-030` | **Scope** | 등록과 회수의 유효 범위다. |
| `TERM-031` | **Registry** | 찾아볼 수 있는 선언과 활성 바인딩을 담는다. quicksilver에서는 `registry/index.json`·`plugin.edn`·명령/뷰 레지스트리를 가리킨다. |
| `TERM-032` | **Handle** | 호스트 소유 라이브 객체의 임시 참조다. EDN 세계에는 핸들만 들여보낸다. |
| `TERM-033` | **Plumber** | 의도와 대상에 맞는 동작을 고른다. |

추가 검토: 이름 공간, 범위 변수, Output Channel, 실행기 격리.

## 뜻이 갈리는 곳

| ID | 용어 | 뜻과 경계 |
| --- | --- | --- |
| `TERM-034` | **Indirect Buffer** | 공유 텍스트를 별도 편집 문맥에서 열며 변경은 원본 Buffer에 반영된다. ([Emacs Indirect Buffer](https://www.gnu.org/software/emacs/manual/pdf/elisp.pdf#page=738)) |
| `TERM-035` | **Virtual Document** | 조회를 문서처럼 펼친다. 읽기 전용을 기본 후보로 둔다. ([VS Code Virtual Documents](https://code.visualstudio.com/api/extension-guides/virtual-documents)) |
| `TERM-036` | **Store** | 보존할 값을 맡는다. |
| `TERM-037` | **Index** | 원본을 조회하기 위해 재구축할 수 있는 투영이다. |
| `TERM-038` | **Register** | 사용자가 선택·매크로 등을 넣는 편집기의 슬롯이다. |
| `TERM-039` | **Undo** | 편집을 되돌리는 동작이다. |
| `TERM-040` | **기록 이력** | 정정의 근거를 남긴다. |
| `TERM-041` | **Receipt** | 특정 요청의 적용 여부와 판본을 확인할 수 있게 한다. |

## UI·도구 용어

| 용어 | 정의 |
| --- | --- |
| **Workbench** | 애플리케이션 전체 UI 셸. 영역(region)·surface·커맨드 팔레트를 포함한다 |
| **Dock** | 하단 유틸리티 영역. Console, Inspector, Data, Libraries 같은 탭을 담는다 (VS Code panel, SilverBullet workbench에 해당) |
| **Inspector** | Dock 안의 자기성찰 뷰. 레지스트리·런타임·인덱스·로그를 보여준다 |
| **Panel** | 특정 영역 안의 일반 배치 컨테이너를 가리키는 추상 용어 |
| **Editor** | 편집 surface를 담는 영역·컨테이너. 문서 종류를 가리지 않는다 |
| **Text editor** | 텍스트를 편집하는 editor surface. 현재는 Markdown |
| **Engine** | 편집 surface를 제공하는 구현체(예: CodeMirror 6) |
| **Contract** | EDN 스키마·API 네임스페이스·커맨드 ID의 약속. 구현을 포함하지 않는다 |
| **Package** | 배포·구현 단위(npm 패키지) |
| **Plugin** | DSH 번들로 마운트되어 행(row)을 갖는 단위 |
| **Template** | `qd new`가 사용하는 플러그인 스캐폴드 |
| **CLI** | `qs`/`qd` 명령행 도구 |
| **Dependency** | 라이브러리·계약·플러그인·서비스 의존 |
| **Resolver** | space 경로를 페이지·목록·가상 페이지로 해석하는 규칙 |

## quicksilver 저장·이벤트 용어

| 용어 | 정의 |
| --- | --- |
| **page** | space 안의 마크다운 파일. frontmatter를 가질 수 있다 |
| **envelope** | 이벤트의 공통 껍데기: `id`(UUIDv7), `ts`(RFC 3339), `type`, `src`, `data`, `at`, `refs` |
| **ev** | 커밋된 로그 이벤트. append-only. `ev:<uuidv7>`로 주소를 준다 |
| **blob** | 불변 바이트 자산. `sha256:<hash>`로 주소를 준다 |
| **tier 0** | `blobs/` — 정본 바이트. MIME만. 생명주기 개념 없음 |
| **tier 1** | `logs/YYYY-MM/<device>.edn` — 커밋된 사실의 append-only 로그 |
| **tier 2** | workspace / staging — 미확정 편집, 동기화 이전 |
| **tier 3** | `.local/` — 재생성 가능한 투영·로컬 상태 |
| **push** | tier 1에 이벤트를 append하는 첫 연산 |
| **fold** | 로그를 해석해 tier 3 투영을 만드는 연산. 증분 fold가 기본 |
| **lens** | 저장소 위에 씌우는 교체 가능한 해석·표현 |
| **role / facet** | 저장소 내부의 고정 클래스가 아니라, 투영이 이벤트를 해석해 부여하는 역할 |
| **src** | 출처 클래스: `human/*`, `collector/*`, `derived/*` |
| **collector** | 기계적 관측. 고빈도·저밀도·노이즈 |
| **derived** | 기계적 해석. 알고리즘 교체 시 재생성 가능 |
| **LoD** | Level of Detail. 생명주기 소유권을 위임하는 단계. 방임 / 외부 위임 / 완전 소유 |
| **membrane** | 모드(방임↔통제) 사이를 넘을 때 상태를 정리·승격하는 경계 |
| **surface** | 의도가 주입된 UX 평면: 스트림·캡처, 소비·리듬, 사유·작업, 자산·감사 |
| **narrow waist** | 소수의 균일한 연산(예: `push`와 `fold`)으로 다양한 대상을 다루는 설계 |
| **capability** | 플러그인이 요구하는 권한. 설치·활성화 시 검사 |
| **upcaster** | 오래된 스키마의 이벤트를 새 의미로 읽어주는 변환기 |
| **SPEC** | 아카이브 옆에 두는 평문 명세서. 포맷보다 오래 살아남는 규약 |
| **address header** | `sha256:`, `ev:`, `loc:`, `https:`, `ext:` 같은 자기 서술적 포인터 접두사 |
| **workbench** | 전체 애플리케이션 UI: 평면, 패널, 커맨드 팔레트, 상태바 |
| **activation event** | 플러그인을 깨우는 조건 (VS Code 차용) |
| **contribution point** | 플러그인이 UI/기능을 기여하는 선언 지점 (VS Code 차용) |
