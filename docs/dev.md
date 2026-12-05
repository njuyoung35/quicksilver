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
| `just dev [port]` | 개발 서버 (기본 18081) |
| `just seed` | 샘플 space(`notes`) 내용 복사 |
| `just check` | 엔트리 JS 구문 검사 |
| `just discovery [port]` | `/api/discovery` 조회 |

## 포트와 루트

- 개발/호스팅: `0.0.0.0:18081`. DSH 행도 같은 값을 쓴다.
- `QS_ROOT` 기본값은 `/var/lib/qs`. 개발은 `dev/qs-root`(gitignore)를 쓴다.
- `QS_PORT`, `QS_HOST`, `QS_ROOT`, `QS_PLUGINS`, `QS_REGISTRY`, `QS_DOCS`로 덮어쓸 수 있다.

## `docs/` space

- `docs/` 폴더 자체가 space다. 서버 부팅 시 `spaces.json`에 `docs` 항목이 자동 등록된다(절대 경로).
- 브라우저: `/spaces/docs`, API: `/api/spaces/docs/pages`.
- `docs/_agent/`는 에이전트가 작성한 작업 문서를 격리하는 곳이다.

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
