---
author: deepseek
---
# Drafting: 플러그인 의존성

> 상태: 초안. 플러그인이 늘어나면서 `@qs/codemirror` 같은 공유 구현에 의존하는 플러그인이 생긴다. 무엇을 어떻게 의존할지 정한다.

## 의존성의 네 가지 종류

| 종류 | 예 | 선언 위치 | 검사 시점 |
| --- | --- | --- | --- |
| **라이브러리 의존** | `@qs/codemirror` (CM6 어댑터) | `package.json` `dependencies` | npm 설치 시 |
| **계약 의존** | `@qs/editor` (EDN 스키마·커맨드 ID) | `package.json` + `plugin.edn` `:api` | 설치/활성화 |
| **플러그인 요구** | 다른 DSH 번들이 설치·활성 상태여야 함 | `plugin.edn` `:requires` | 설치/활성화 |
| **서비스 의존** | `ctx.qsEditor`, `ctx.qsSpaces` | Cordis `inject` | 런타임 |

- 공유 코드는 **라이브러리**로. 행(row)이 필요 없는 것은 플러그인으로 만들지 않는다.
- 다른 플러그인의 UI/수명주기가 필요할 때만 **플러그인 요구**를 쓴다.
- 런타임 가용성은 **서비스 주입**으로 확인한다. `inject`가 실패하면 플러그인은 비활성 상태로 남는다.
- `:api`는 qs 코어 API 버전(정수)이다. 계약 패키지는 자체 semver를 가진다.

## 매니페스트 초안

```clojure
{:id "texteditor"
 :title "Text editor"
 :version "0.1.0"
 :api 1
 :entry "qs-plugin.texteditor"
 :source "src/qs_plugin/texteditor.cljs"

 ;; 설치 시 검사
 :requires
 [{:kind :contract :package "@qs/editor" :range ">=1 <2"}
  {:kind :library  :package "@qs/codemirror" :range "^6.44.0"}]

 ;; 선택 의존: 없으면 기능만 끔
 :optional
 [{:kind :plugin :id "dock-console" :range ">=1"}]

 ;; 런타임 서비스
 :services ["qsEditor" "qsSpaces"]}
```

- `:kind :library`·`:contract`는 npm 패키지 해석으로 검사한다.
- `:kind :plugin`은 설치된 번들 목록(`pluginManager.listBundles`)과 행 활성 상태로 검사한다.
- `:optional`이 빠지면 해당 기능을 숨기거나 경고만 남긴다.
- 범위(range)는 semver 표기를 쓴다.

## 설치·활성화 흐름

1. `pluginManager.installBundle(spec)`로 패키지 설치.
2. qs가 설치된 번들의 `plugin.edn`을 읽어 `:requires`를 해석.
3. 누락이 있으면 **활성화하지 않고** 사용자에게 필요한 패키지/행을 알려 준다(자동 설치 제안 가능).
4. 모두 충족하면 행을 켜고, Cordis `inject`로 서비스가 주입된다.
5. 런타임에 서비스가 사라지면(플러그인 비활성) Cordis가 플러그인을 정지시킨다.

## 버전 규약

- **qs 코어 API**: 정수 `:api`. 깨지는 변경만 올린다. 플러그인은 `:api` 상한을 선언하지 않는다(코어가 하위호환 유지).
- **계약 패키지**: semver. `@qs/editor@1` 계열은 additive 변경만.
- **라이브러리**: 일반 semver.
- **플러그인 행**: 행 id는 안정, 패키지 버전은 semver.

## 규칙

1. 구현체가 아닌 **계약**에 의존한다. (`@qs/codemirror`가 아니라 `@qs/editor`)
2. 순환 의존 금지. `qd check`가 감지해 경고한다.
3. 선택 의존은 기능 단위로 격리한다.
4. 플러그인 요구는 최소화한다. 같은 목적이면 라이브러리·계약으로 해결한다.
5. 행 순서에 의존하지 않는다. DSH 로더가 순서를 정하고, qs는 서비스 가용성으로 판단한다.

## CLI 검증 (구현됨)

`qd check <dir>`가 지금 검사하는 것:
- `package.json` 필수 필드, `dsh.bundle.patch`, 패치의 행 마운트
- `plugin.edn` 파싱(`:id`, `:api`, `:entry`, `:source`)
- `:entry`와 소스의 `ns` 일치
- `:source` 파일 존재

다음 단계:
- `:requires`의 계약·플러그인 요구 검사(설치된 번들 목록 대조)
- 순환 의존 검사
- 버전 범위 검사(semver)

## 열린 질문

- 설치 시 자동 의존성 설치를 허용할지(공급망·권한 문제).
- 계약 패키지의 배포 경로(npm vs qs 번들 내장).
- 서비스 키의 명명 규칙(`qsEditor` vs `qs.editor`).
- 플러그인 간 이벤트 계약(어떤 이벤트를 누가 발행·구독하는지)의 버전 관리.
