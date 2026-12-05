---
author: deepseek
---
# Development

## 환경

- Node 24 (이 컨테이너 기준). **JVM 없음** — Clojure는 nbb(SCI)로 Node 위에서 실행한다.
- 패키지: `nbb` (ClojureScript 런타임), `markdown-it` (JS 엣지 렌더러).
- 설치는 컨테이너가 휘발될 수 있으므로 항상 [설치 기록](_agent/installs.md)에 남긴다.

## 시작

```sh
./scripts/bootstrap.sh      # just를 .tools/에 설치
export PATH="$PWD/.tools:$PATH"
just setup                  # npm install (workspace 로컬 캐시)
just dev                    # http://127.0.0.1:18081/
```

## 명령

| 명령 | 설명 |
| --- | --- |
| `just setup` | 의존성 설치 |
| `just client` | 워크벤치 클라이언트 빌드 (`client/dist`) |
| `just smoke` | 클라이언트 헤드리스 스모크 테스트 (happy-dom) |
| `just dev [port]` | 개발 서버 (기본 18081, 클라이언트 먼저 빌드) |
| `just seed` | 샘플 space(`notes`) 내용 복사 |
| `just check` | 엔트리 JS 구문 검사 |
| `just discovery [port]` | `/api/discovery` 조회 |
| `just spaces [port]` | 등록된 space 목록 |
| `just pages [space]` | space의 페이지 목록 (기본 docs) |

## 포트와 루트

- 개발/호스팅: `0.0.0.0:18081`. DSH 행도 같은 값을 쓴다.
- `QS_ROOT` 기본값은 `/var/lib/qs`. 개발은 `dev/qs-root`(gitignore)를 쓴다.
- `QS_PORT`, `QS_HOST`, `QS_ROOT`, `QS_PLUGINS`, `QS_REGISTRY`, `QS_SPACES`로 덮어쓸 수 있다.

## Space 매니페스트

- `spaces.edn`이 워크스페이스 space를 선언한다. 현재 `docs`와 `monospace`.
- 경로는 매니페스트 파일 기준 상대 경로이며, 부팅 시 `spaces.json`에 절대 경로로 등록·갱신된다.
- 브라우저: `/spaces/docs`, `/spaces/monospace`; API: `/api/spaces`, `/api/spaces/:name/pages`.
- `docs/_agent/`는 에이전트가 작성한 작업 문서를 격리하는 곳이다.
- `monospace/`는 ACE 구조(`+`, `atlas`, `calendar`, `effort`, `x`) 실험 space다.

## Plugins과 modules

- **plugin** = `plugins/<name>/` DSH 번들. `plugin.edn`이 modules 목록·기본 config·host를 담는다.
- **module** = `modules/<name>.edn` 단일 파일. `:view/containers`로 UI를 기여한다.
- 서버는 `/api/workbench?space=<name>`에서 module을 로드·검증하고 layered config를 적용해 **EDN**을 반환한다.
- config 파일: `<root>/server.edn`, `<space>/space.edn`, `<root>/users.edn` (기기/실행 레이어는 클라이언트).
- 진단은 응답의 `:diagnostics`에 담긴다(깨진 module이 서버를 죽이지 않는다).

```sh
curl 'http://127.0.0.1:18081/api/workbench?space=docs'
```

## Workbench 클라이언트

- `client/` — React 19 + CodeMirror 6 + Radix UI. 스타일은 daisyUI 5 + Tailwind 4.
- `just client`가 `client/dist`를 만든다. `just dev`는 서버 시작 전에 자동 빌드한다.
- 서버는 `/`와 `/s/*`에서 셸(`client/dist/index.html`), `/assets/*`에서 번들을 서빙한다.
- 레이아웃: 상단 바 · 좌측 페이지 트리 · 중앙 CM6 에디터(프리뷰 토글) · 하단 Dock(Overview/Data/Console) · 상태바.
- 키: `Ctrl/Cmd+K` 페이지 피커, `Ctrl/Cmd+/` 커맨드 팔레트, `Ctrl/Cmd+S` 저장.
- 편집 저장은 `PUT /api/spaces/:name/page?path=`로 원자적 파일 쓰기.
- `client/smoke.mjs`가 happy-dom으로 셸이 실제로 마운트되는지 검사한다(렌더 에러로 `#root`가 비는 회귀 방지).
- Dock 탭은 `client/src/registry.js`에 등록된다. 셸은 탭을 직접 import하지 않는다(플러그인 경계).
- 클라이언트 번들은 빌드 산출물이며 gitignore된다.

## UI 스택 (확정)

- **DOM**. 에디터는 CodeMirror 6, 스타일은 daisyUI 5 + Tailwind CSS 4, 헤드리스 상호작용은 Radix UI.
- 구체값은 daisyUI/Tailwind 변수에서 온다(`--color-*`, `--radius-*`, `--spacing`). qs는 의미 토큰 이름만 선언한다([UI layers](_agent/draft-ui-layers.md)).
- 클라이언트 선언은 **서버 EDN → JS 컴포넌트 레지스트리**([client architecture](_agent/draft-client-architecture.md)).
- 에디터 기능 플러그인은 T1([ecosystem draft](_agent/draft-ecosystem.md)).

## CLI

```sh
just qs dev list                 # 또는 node bin/qs.mjs dev list
just qd new my-plugin            # qd = qs dev
just qd check plugins/hello
```

- `qd new <name>`은 `templates/plugin-host`에서 패키지를 생성한다.
- `qd check [dir]`는 package.json·패치·plugin.edn·엔트리를 검증한다(종료 코드 1 on error).
- `just qs …`, `just qd …`로 실행한다. 직접 실행은 `node bin/qs.mjs`.

## Git

- 저장소는 git으로 관리한다. 에이전트 커밋 아이덴티티는 `deepseek <deepseek@quicksilver.local>`(로컬 설정).
- 커밋 전 `just check`를 돌린다.
- `node_modules/`, `.cache/`, `.tools/`, `dev/qs-root/`는 추적하지 않는다.

## 작성 규칙

- 에이전트가 작성한 마크다운에는 frontmatter로 `author: deepseek`를 남긴다.
  ```markdown
  ---
  author: deepseek
  ---
  ```
- 예외: DSH 번들 상세 문서(`bundle-docs/DETAIL*.md`)는 이미지 한 줄 규칙(dsh-doc)을 지켜야 하므로 frontmatter를 넣지 않는다.

## 플러그인 추가

1. `plugins/hello/`를 복사한다.
2. `package.json`의 이름(`@qs/<name>`), `cordis.patch.yml`의 행 id, `plugin.edn`의 `:id`/`:entry`, `src/qs_plugin/*.cljs`의 ns를 바꾼다.
3. 기능 로직은 `.cljs`에, 효과(HTTP/FS/서드파티)는 JS 엣지에 둔다.
4. DSH 번들로 설치한 뒤 `/api/discovery`에서 확인한다.

## 확인

- `curl http://127.0.0.1:18081/api/spaces`
- `curl http://127.0.0.1:18081/api/spaces/docs/pages`
- `curl 'http://127.0.0.1:18081/api/spaces/docs/page?path=adr.md'`
- `curl 'http://127.0.0.1:18081/api/spaces/docs/overview'`
- `curl 'http://127.0.0.1:18081/api/workbench?space=docs'`
- `curl -X PUT --data-binary @page.md 'http://127.0.0.1:18081/api/spaces/notes/page?path=new.md'`
