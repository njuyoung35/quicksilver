---
author: deepseek
---
# Architecture

## 요약

quicksilver는 **space(마크다운 디렉토리)** 를 호스팅하는 서버다. 저장은 append-only 이벤트 로그를 정본으로 두고, 모든 화면은 그 로그의 투영이다. 지금 단계는 서버 우선이며 클라이언트는 아직 없다.

## 저장 모델

- **정본**: tier 1 로그(`logs/YYYY-MM/<device_id>.edn`). 이벤트 envelope의 append-only 시퀀스.
- **자산**: tier 0 `blobs/`. 주소는 `sha256:`.
- **투영**: tier 3 `.local/`. 로그를 fold해 만든 파생 상태. 언제든 버릴 수 있다.
- **스테이징**: tier 2. 동기화 이전의 가변 작업 공간.

세 축을 섞지 않는다.

| 축 | 다루는 것 | 저장 위치 |
| --- | --- | --- |
| 매체·형식 | 바이트, MIME | tier 0 |
| 사건·전이 | 상태 전이, 관계 선언 | tier 1 `ev` |
| 역할·생명주기 | facet, 렌즈 | tier 3 투영 |

## 주소 체계

- `sha256:<hash>` — 불변 바이트
- `ev:<uuidv7>` — 이벤트
- `loc:<root>/<path>` — 서버 내 위치
- `https://<host>/<path>` — 외부
- `ext:<provider>/<id>` — 외부 공급자 식별자

포인터는 단방향. 역참조 인덱스는 투영이다.

## 로그와 fold

1. **push**: 검증된 envelope를 tier 1에 append. `push`는 커밋이며 되돌리지 않는다.
2. **incremental fold**: 새 이벤트만 반영해 tier 3 투영을 갱신한다. 전체 재생은 투영이 깨졌거나 스키마 업캐스트가 필요할 때만.

`src` 클래스가 해상도와 신뢰를 결정한다: `human/*`(의도) · `collector/*`(관측) · `derived/*`(해석). 생명주기 소유권은 LoD별로 위임한다([UX](ux.md)).

## 런타임 경계

- **ClojureScript 코어** (nbb/SCI): 도메인 모델, 불변식, fold, 조회, 스크립트, 커맨드 정의. 실제로 보는 것은 EDN 데이터와 소수의 capability뿐.
- **JS/TS 엣지**: HTTP 리스너, 파일시스템, watcher, 프로세스, 외부 클라이언트, 서드파티(예: `markdown-it`). 지금은 `render.mjs`가 좋은 예다 — Clojure는 `globalThis.__QS_RENDER__`라는 좁은 구멍만 본다.
- **경계 규칙**: 살아있는 객체를 EDN 세계로 들이지 않는다. 핸들(식별자)만 데이터로 두고, 경계면에서 한 번에 변환한다. 상세 초안은 [Drafting: effect boundary](_agent/draft-effect-boundary.md).

## 서버

- 리스너: `node:http`, `0.0.0.0:18081` (DSH 행 기본값).
- 루트: `/var/lib/qs` — `server.json`, `spaces.json`, `users.json`, `update-check.json`, `spaces/`, `search/indexes/`.
- space의 `path`는 루트 기준 상대 경로가 원칙. `docs/`·`monospace/`처럼 저장소 안에 그대로 호스팅하는 space는 `spaces.edn` 매니페스트에 상대 경로로 선언하고, 부팅 시 절대 경로로 `spaces.json`에 등록된다.
- 현재 엔드포인트:
  - `GET /` — space 목록
  - `GET /api/health`
  - `GET /api/spaces`, `GET /api/spaces/:name/pages`, `GET /api/spaces/:name/page?path=…`
  - `GET /spaces/:name`, `GET /spaces/:name/<page>`
  - `GET /api/discovery` — `plugins/`와 정적 레지스트리
- 마크다운 렌더링은 JS 엣지의 `render.mjs`가 담당하고, Clojure는 HTML 문자열만 받는다.

## UI

- **Workbench 셸**은 `client/`(Lit 3 + Zag + CM6)로 구현되어 `/`와 `/s/*`에서 서빙된다. titlebar, lhs, ilhs explorer, main editor, bhs(Overview/Console), statusbar, overlay로 구성된다.
- 값은 daisyUI 5 + Tailwind 4 변수(`--color-*`, `--radius-*`, `--spacing`)에서 온다. qs 코드에는 hex/px가 없다.
- 셸은 서버 payload의 `:containers`/`:views`를 받아 `:type`을 custom element 레지스트리로 매핑한다. view module은 셸을 직접 import하지 않는다.
- 선언 계층(서버 EDN/code module → workbench payload → JS 레지스트리)은 구현되어 있다.
- 에디터는 `:view/texteditor` view이며, 이후 별도 T1 플러그인으로 분리할 수 있다.
- `/manifest.webmanifest`와 `/sw.js`로 PWA(standalone) 배포를 지원한다. service worker는 network-first 셸 캐시이며 API는 캐시하지 않는다.
- `@qs/mobile` plugin의 `:devices`가 모바일 drawer/hide 규칙을 제공한다. topbar/statusbar는 유지하고 lhs/ilhs를 중앙 로우 drawer로 전환한다.

## 인덱스 (예약)

`search/indexes/<space-uuid>/fulltext-v4/` 아래에 세그먼트 파일들을 둔다. SilverBullet의 레이아웃을 참고하되, 계약(파일명·meta/version)은 인덱서를 구현할 때 확정한다.

## view/container 조립

- `plugins/<name>/plugin.edn`의 `:view-containers`/`:views` EDN과 `:modules`의 `.clj*` code module을 읽는다. code module은 부팅 시 로드되어 `qs.contributions`/`qs.commands`에 등록한다.
- command palette, page picker, input prefix, mobile은 `modules/*.mod.cljc` module이다. `src/qs` core source와 구분한다.
- `plugins/qs-workbench/src/qs/`가 core(command/contributions/spaces/pages/workbench)이며 부팅 시 classpath에 먼저 추가된다. `server/qs/`에는 HTTP/config/fs/modules/static만 남는다.
- view container는 region/layout/size/rules를, view는 type/props/config/placements를 정의한다.
- `GET /api/workbench?space=…`가 placement를 컨테이너 슬롯에 조립하고 config 레이어(정의 기본값 → server.edn → space.edn → users.edn)를 적용해 **workbench EDN**을 반환한다.
- 클라이언트는 `:containers`(해석됨)와 `:commands`(registry)를 받아 레이아웃 모드만 렌더한다. 선택과 context menu만 store에 두고 focus/input/visible/hover는 DOM/이벤트에서 derive한다.
- monospace vault는 `/var/lib/qs/spaces/monospace`의 데이터다. PIM vocabulary/model은 space page가 소유하고 server code는 재사용 가능한 엔진만 둔다.
- explorer tree는 server-owned nested `:tree`; command namespace 목록과 when AST도 server payload에 포함된다. client view-type은 component self-registration으로 등록한다.
- UI icon은 `client/src/icons.js`의 Lucide renderer 하나를 사용한다. view container는 `flex:1`/100%로 aside·main을 채운다.
- 모든 context menu는 `Inspect (Q)` → browser DevTools 시도와 `Inspect Quicksilver (Shift+Q)` → app inspector를 자동 포함한다. app inspector는 선택 element의 outerHTML/selector/rect를 보여준다.
- main container는 wrapper를 유지하되 stretch로 채우고, `qs-texteditor`가 flex:1로 남는 공간을 모두 차지한다.
- stale page URL은 space shell fallback 후 main recovery surface로 복구한다. `recovery`는 space/path/message와 command actions를 가진다.
- `file:*` command는 `:args`/`:form` 계약을 가지며, palette/explorer invocation gateway가 context/default를 채우고 부족한 인자는 `qs-form.mod` form 또는 explorer inline collector로 수집한다. explorer는 mutation owner가 아니다.
- shortcut은 focus scope stack(menu → view → container → app)을 위에서 아래로 평가한다. context menu는 owner view bindings를 anchor target으로 위임한다. 컨테이너 `:slots`가 item 배치와 toolbar 상대 위치(`start/end/top/bottom`)를 정의한다.
- 기기/로컬·실행 오버레이는 클라이언트가 적용한다.
- 깨진 정의는 `:diagnostics`로 보고하고 나머지는 계속 조립한다.

## 확장

기능은 독립 DSH 번들(`plugins/<name>/`)이다. qs는 발견·설치·활성화를 중계하고, 확장 선언은 `plugin.edn`에 둔다. VS Code API의 세 기둥을 차용한다([Extension](extension.md)).
