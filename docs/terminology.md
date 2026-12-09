---
title: Terminology — Clojure, EDN, modules, packages
author: deepseek
date: 2026-12-06
---

# 용어 구분

> 2026-12-07: `plugin`/`module`/`bundle`의 재정의 초안이 [extension taxonomy](_agent/draft-extension-taxonomy.md)에 있다. 아래는 `main`의 현행 정의이며, `refactor/substrate-v1`에서는 [architecture ledger](architecture/decisions.md)와 [composition](../bundles/server.edn)을 함께 읽는다. 새 브랜치에서 `module`은 더 이상 사용자가 켜는 단위가 아니고, 표준 기능 선택은 feature/bundle 조합이다.

Quicksilver에서 "Clojure", "EDN", "모듈", "패키지"는 서로 다른 층이다.

### Substrate v1 위치

| 역할 | `refactor/substrate-v1` 위치 |
| --- | --- |
| pure core contract | `core/src/qs/core/` |
| app execution / command runtime | `runtime/src/qs/` |
| Node host | `hosts/node/src/qs/`, `apps/server/` |
| PIM/spaces/Task | `plugins/pim/src/qs/` |
| standard command metadata | `plugins/base/src/qs/command/` |
| product/lab UI | `apps/workbench/`, `apps/lab/`, `plugins/ui/` |
| standard selection | `bundles/server.edn` |

`module`은 이 branch에서 일반 사용자 토글 단위가 아니다. 선택적 기능은 bundle/profile의 명시적 plugin·feature 목록으로 결정하고, `plugin.edn :modules`는 호환 declaration으로만 읽는다. 아래 표는 `main`의 역사적 정의와의 차이를 설명하기 위해 남긴다.

| 용어 | 뜻 | 이 저장소에서 |
| --- | --- | --- |
| **Clojure / ClojureScript** | 언어와 런타임. ns/defn/require 같은 실행 코드 | `server/qs/`, `plugins/qs-workbench/src/qs/`, `client/src/` |
| **EDN** | Clojure 데이터 리터럴 형식. 실행 코드가 아니라 데이터 | `plugin.edn`, `views/*.edn`, `view-containers/*.edn`, `spaces.edn` |
| **core source** | workbench/editor가 항상 필요로 하는 소스 네임스페이스 | `plugins/qs-workbench/src/qs/` |
| **module** | 자기 완결 기능 단위. manifest(`:qs/module 1`, `:id`, `:version`, `:api`) + 선택적 view/command/device/prefix 기여 | `plugins/*/modules/*.mod.cljc` |
| **view / view container** | EDN으로 선언한 UI 배치와 크기/규칙 | `views/`, `view-containers/` |
| **command** | 실행 가능한 action. 서버 handler + metadata(effect) | `qs.commands/register!` |
| **plugin** | `plugins/<name>/` 기능 묶음. `plugin.edn`이 views/containers/modules를 나열 | `plugins/qs-workbench/` |
| **package / bundle** | DSH가 설치/활성화하는 단위. `package.json`, `cordis.patch.yml` 포함 가능 | `plugins/<name>/`, root bundle |

## 경계 규칙

1. `plugins/qs-workbench/src/qs/`는 **core**다. command registry, workbench 조립, explorer, editor 같은 기반 기능.
2. `plugins/<name>/modules/*.mod.cljc`는 **module**이다. command palette, page picker, input prefix, mobile layout처럼 선택적으로 켜지는 기능.
3. module 파일은 `.mod.cljc`로 끝난다. 일반 core source는 `.cljc`/`.cljs`다.
4. module은 자기 manifest를 직접 포함한다. `plugin.edn :modules`에는 파일 경로만 나열한다.
5. EDN은 **선언 데이터**다. view/container/config/manifest는 EDN이고, 실행 로직은 Clojure/ClojureScript다.
6. UI renderer(Lit/client JS)는 module 파일이 아니라 client source에 둔다. module은 **view/command/prefix semantics**를 선언하고, client는 그것을 해석한다.
7. "package"는 DSH 설치 단위, "plugin"은 `plugins/` 아래의 기능 단위, "module"은 그 안의 자기 완결 기능 단위다.

## module manifest

```clojure
{:qs/module 1
 :id "my-module"
 :title "My module"
 :version "0.1.0"
 :api 1
 :plugin-id "my-plugin"
 :views [...]          ; optional
 :view-containers [...] ; optional
 :devices {...}        ; optional
 :input-prefixes [...] ; optional
 :commands [...]       ; optional (usually qs.commands/register!)
}
```

## command palette prefix

- `/`로 시작하면 namespace mode.
- `:`와 `/`는 모두 namespace separator.
- `ed..` → `editor` 추천 → `editor: ` 삽입.
- prefix 정의는 `modules/qs-input-prefixes.mod.cljc`가 소유하고, 공통 해석은 `client/src/input-prefix.js`가 한다.

## PIM

- **PIM**: Personal Information Management vocabulary for monospace records.
- **record**: stable ref + type + revision + recorded-at + typed fields.
- **material**: a concrete representation of an artifact (source/copy/conversion).
- **import job**: staged upload that is not committed PIM data until verified.
