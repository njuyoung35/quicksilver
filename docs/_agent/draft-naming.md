---
author: deepseek
---
# Drafting: 용어·계약·패키지 네이밍

> 상태: 초안. "일반명사 vs 특수명사" 혼동을 줄이기 위한 3층 분리안.

## 문제

`texteditor`(일반명사)와 `codemirror`(특수명사)를 같은 층에서 쓰면 "정의"와 "구현체"가 뒤섞인다. `qs-editor`가 계약인지, 기능 플러그인인지, 구현체인지 알 수 없게 된다.

## 3층

| 층 | 성격 | 예 | 안정성 |
| --- | --- | --- | --- |
| **용어(term)** | 의미·정의. 글로서리 | workbench, dock, inspector, editor, text editor, buffer, view | 매우 안정 |
| **계약(contract)** | EDN 스키마·API 네임스페이스·커맨드 ID | `qs.editor`, `:view/texteditor`, `:editor/engine` | API 버전으로 관리 |
| **패키지(package)** | 배포·구현 단위 | `@qs/editor`, `@qs/codemirror`, `@qs/texteditor`, `@qs/theme-daisyui` | semver |

**규칙 1.** 일반 기능 패키지는 일반명사를 쓴다. (`@qs/editor`, `@qs/texteditor`)
**규칙 2.** 구현·엔진·테마 패키지는 라이브러리 이름을 포함한다. (`@qs/codemirror`, `@qs/theme-daisyui`)
**규칙 3.** 기능 플러그인을 구현체 이름으로 부르지 않는다. CodeMirror를 쓰는 텍스트 에디터 플러그인은 `@qs/texteditor`이지 `@qs/codemirror`가 아니다.
**규칙 4.** 계약 패키지는 구현을 포함하지 않는다. `@qs/editor`는 스키마·커맨드·프로토콜만 둔다.
**규칙 5.** 행(row) id는 짧고 안정적인 일반명사를 쓴다(`texteditor`, `dock-console`). 패키지 이름과 달라도 된다.

## workbench / dock / inspector

SilverBullet의 "workbench"는 하단 도크를 가리켜 일반 소프트웨어의 workbench(전체 UI)와 충돌한다. 우리는 다음으로 고정한다.

| 용어 | 정의 | VS Code 대응 |
| --- | --- | --- |
| **Workbench** | 애플리케이션 전체 UI 셸(영역·surface·커맨드 팔레트) | Workbench |
| **Dock** | 하단 유틸리티 영역. 탭으로 도구를 담는다(Console, Inspector, Data, Libraries, Maintenance) | Panel |
| **Inspector** | Dock 안의 자기성찰 뷰(레지스트리, 런타임, 인덱스, 로그) | Output/Problems + 개발자 도구 |
| **Panel** | 특정 영역 안의 일반 배치 컨테이너(추상 레이아웃 용어) | — |

SilverBullet의 workbench/config, workbench/libraries는 우리 말로 **Dock의 설정 탭·라이브러리 탭**이다.

## editor 계열 용어

| 용어 | 정의 | 비고 |
| --- | --- | --- |
| **Editor** | 편집 surface를 담는 영역/컨테이너. VS Code의 editor group/editor에 해당 | 문서 종류를 가리지 않음 |
| **Text editor** | 텍스트를 편집하는 editor surface. 현재는 Markdown | 초기 구현 대상 |
| **Buffer** | 열려 있는 편집 상태(문서 + 판본 + 로컬 상태) | 글로서리 TERM-014 |
| **View** | buffer를 화면에 투영한 것 | TERM-022 |
| **Engine** | 편집 surface를 제공하는 구현체(CM6 등) | 특수명사 허용 |

## 패키지 제안 (editor 가족)

| 패키지 | 층 | 내용 | 비고 |
| --- | --- | --- | --- |
| `@qs/editor` | 계약 | EDN 스키마, 커맨드 ID, surface 등록, engine 인터페이스 | 구현 없음 |
| `@qs/codemirror` | 구현(라이브러리) | CM6 `EditorView`, 테마 브리지, Markdown 문법 | DSH 행 없음(라이브러리) |
| `@qs/texteditor` | 기능 플러그인 (T1) | text editor surface 등록, `@qs/editor`+엔진 사용 | 이전 초안의 `qs-editor` |
| `@qs/theme-daisyui` | 테마 | 토큰 → daisyUI 변수 매핑, daisyUI/Tailwind 의존 | 시각 플러그인 |

- T1 확정은 **에디터 기능 플러그인**(현 `@qs/texteditor`)이다. 계약(`@qs/editor`)과 엔진(`@qs/codemirror`)은 라이브러리로 분리한다.
- `@qs/codemirror`가 라이브러리이므로 DSH 행 순서 문제가 없고, 다른 에디터 플러그인도 같은 엔진을 재사용할 수 있다.

## 행 id 예

| 패키지 | 행 id |
| --- | --- |
| `@qs/texteditor` | `texteditor` |
| `@qs/dock-console` | `dock-console` |
| `@qs/theme-daisyui` | `theme-daisyui` |

## 열린 질문

- `@qs/editor` 계약의 최소 표면(surface 등록, engine, 커맨드).
- 테마 패키지를 플러그인(T1)으로 둘지 라이브러리로 둘지.
- `editor`라는 단어를 계약 패키지에 쓰는 것이 적절한지(대안: `@qs/editing`).
- 여러 에디터 surface(text, diff, preview)의 공통 계약 분리 시점.
