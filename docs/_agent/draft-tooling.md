---
author: deepseek
---
# Drafting: qs CLI, 템플릿, 검증·테스트

> 상태: 초안 + CLI 1차 구현 완료. VS Code가 빌드·검증·자동화 도구를 제공해 생태계를 키운 방식을 참고한다.

## 왜 도구가 필요한가

플러그인 생태계의 진입 장벽은 API 문서가 아니라 **만들고, 검사하고, 실행하고, 배포하는 도구**다. VS Code는 `yo code` 스캐폴딩, `vsce` 패키징/검증, 디버거(F5), 테스트 러너, CI 템플릿을 제공했다. qs도 같은 계열의 도구를 갖춘다.

## CLI

이름: `qs` (패키지 bin). `qs dev`는 개발자 명령 그룹이고, **`qd`는 `qs dev`의 별칭**이다.

```sh
qs dev new <name> [--dir <dir>]   # 템플릿에서 플러그인 생성 (구현됨)
qs dev check [dir]                # 매니페스트·의존성·엔트리 검증 (구현됨)
qs dev list                       # 사용 가능한 템플릿 (구현됨)

# 예정
qs dev run <dir>                  # 로컬 샌드박스에서 플러그인 실행
qs dev test <dir>                 # 테스트 러너
qs dev build <dir>                # 클라이언트 번들 빌드 (esbuild 후보)
qs dev pack <dir>                 # 배포 패키지
qs dev install <spec>             # 프로필 설치 (pluginManager 경유)
```

- 구현 위치: `bin/qs.mjs`, `bin/qd.mjs`, `cli/main.mjs` (의존성 없음, EDN 파싱만 nbb).
- just 레시피: `just qs …`, `just qd …`.
- 종료 코드: 오류 시 1.

## 템플릿

현재: `templates/plugin-host/` — Host 전용, light JS + ClojureScript.

치환 토큰: `{{name}}`, `{{Name}}`, `{{package}}`, `{{ns}}`, `{{nsPath}}`. `qd dev new`가 파일명·내용을 치환한다.

**점진적 유형화(로드맵)** — 실제로 만들 유형만 추가한다.

| 템플릿 | 시점 | 내용 |
| --- | --- | --- |
| `plugin-host` | 지금 | Host 전용, CLJS |
| `plugin-editor` | 에디터 플러그인 착수 시 | CM6 클라이언트 하프 포함 |
| `plugin-dock-panel` | Dock 도구 개발 시 | 하단 도크 탭 |
| `plugin-theme` | 테마 작업 시 | daisyUI 토큰 매핑 |
| `plugin-language` | 언어 확장 시 | Markdown 확장/문법 |
| `plugin-webview` | 웹뷰 도입 시 | 격리 surface |

VS Code 유형 분류(참고): theming(color/file icon), workbench 확장, webview, language, debugger. 우리는 debugger를 만들 계획이 없으므로 템플릿도 만들지 않는다.

## 검증 (`qd check`)

현재 검사:
- `package.json`: name, version, `dsh.bundle.patch`
- 패치 파일 존재, `insert`, 패키지 이름 마운트
- `exports["."]`/`index.js` 존재
- `plugin.edn` 파싱: `:id`, `:api`, `:entry`, `:source`
- `:source` 파일 존재, `:entry`와 `(ns …)` 일치

추가 예정:
- `:requires` 해석(계약·라이브러리·플러그인), 버전 범위
- 순환 의존
- 클라이언트 하프 번들 존재/크기
- 로캘 파일, 아이콘 규격
- space 매니페스트 검증

## 테스트

- 1차: `qd test`는 호스트 플러그인의 `activate`/`deactivate`와 EDN 스키마를 **임시 SCI 런타임**에서 실행.
- 2차: 이벤트 로그 기반 골든 테스트(envelope, fold).
- 3차: 헤드리스 DOM(jsdom)으로 클라이언트 어댑터 테스트. 브라우저 E2E는 이후.

## 빌드

- Host: 추가 빌드 없음(ESM + nbb).
- Client: 번들러 필요. `esbuild` 우선 후보(Vite는 개발 서버/HMR 이점). 클라이언트 하프가 생길 때 결정.
- `qd build`는 클라이언트 하프가 있는 템플릿에서만 동작.

## 열린 질문

- `qs`를 npm 전역 bin으로 배포할지, 저장소 로컬(`node bin/qs.mjs`)을 유지할지.
- 템플릿 유형을 `qd new --template`으로 노출하는 시점.
- 검증 스키마를 Malli로 옮길 시점(지금은 수기 검사).
- 테스트 픽스처와 실제 space 데이터의 분리 규칙.
