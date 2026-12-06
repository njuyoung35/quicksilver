---
author: deepseek
---
# {{Name}}

quicksilver feature plugin generated from `templates/plugin-host`.

## 구조

| 파일 | 역할 |
| --- | --- |
| `package.json` | DSH 번들 매니페스트 |
| `cordis.patch.yml` | `{{name}}` 행 삽입 |
| `plugin.edn` | quicksilver 매니페스트 (view/container/module 목록) |
| `modules/module.mod.cljc` | code module (view/command programmatic 등록) |
| `index.js` | light JS 엔트리 (nbb로 ClojureScript 로드) |
| `src/qs_plugin/{{nsPath}}.cljs` | host activate/deactivate |

## 다음 단계

```sh
qd check .          # 매니페스트·의존성·엔트리 검증
```

1. `modules/module.mod.cljc`에 view/placement와 command를 등록한다.
2. 기능 로직은 `.cljs`/`.cljc`에, 외부 효과는 JS 엣지에 둔다.
3. DSH 번들로 설치한 뒤 `/api/discovery`에서 확인한다.
