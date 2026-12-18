---
title: P1 — 파일 관측과 MRR/MRP의 첫 슬라이스
status: implemented opt-in pilot
human_read_pct: null
---
# P1 — 파일 관측과 MRR/MRP의 첫 슬라이스

**구현한 pilot:** 허용한 Space의 Markdown과 작은 바이너리를 정확한 바이트로 읽고, 원래 상대 경로·출처와 함께 확인·비교·별도 위치에 복구한다. 브라우저에서 보는 값과 CLI/MCP가 읽는 값은 같은 v1 계약을 사용한다. 색인·Git·CAS·도메인 이력은 바꾸지 않는다. MRR은 Minimum Recoverable Representation, MRP는 0.3에서 사용자가 같은 개념을 가리키며 사용한 표현이다. 이름·전역 archive 표준을 채택하는 작업은 아니다.

**용어와 경계는 [Blob과 Representation](blob-and-representation.md)이 정본 문서다.** 이 페이지는 그중 *파일 한 건의 관측·복구 슬라이스*만 다룬다.

## 정본과 스코프

| 대상 | 경계 |
| --- | --- |
| Blob | 관측한 정확한 바이트에 대한 `sha256:…`와 길이. 동일 hash는 파일이나 Revision의 동일성을 뜻하지 않는다. 바이트를 서버 blob store에 넣지 않는다. |
| Locator | 등록된 Space **이름**과 상대 경로. 이동/삭제는 기존 위치에서 파일을 관측하지 못했다는 뜻이다. 새로운 위치의 같은 digest는 이동의 증명이 아니다. |
| Artifact / Revision | 편집 이력의 대상과 노드. 현재 일반 파일에는 안정 ref/보존된 Revision이 없으므로 `nil`로 표시한다. 요청별 observation ID는 관측을 구분할 뿐 저장된 revision이나 새 artifact ID가 아니다. A→B→A가 모두 관측되면 3개 관측, B를 읽지 못했다면 복원하지 못한다. |
| Representation | 이 슬라이스는 파일 정본의 원본 `:original`만 읽는다. `.md`/`.markdown`, `.pdf`, `.bin`의 format은 경로 확장자 힌트다. 문자 인코딩을 해석하지 못해도 원본 바이트를 복구 대상으로 남긴다. 묶음의 locator는 그때 선택한 설치를 기준으로 한 상대 주소로, 여러 설치 간 전역 ID가 아니다. PDF 파싱·thumbnail·`encode/patch`는 지원하지 않는다. |
| 권한과 비용 | **기본 OFF**, 개발/테스트 호스트가 이름으로 선택한 Space에 한함. 기존 v1 `:space/read` 권한 사용(새 ACL 아님). 1건 최대 2 MiB. 1,024 문자 이내 가시 상대 경로만, 최대 64 구성요소·각 255 UTF-8 바이트; 숨김, symlink 및 hard link, 특수 파일 제외. 주소는 바꾸지 않고 반환. 쓰기·전역 scan·자동 복구 없음. |

## 증거를 전송하는 좁은 경로

- `GET /v1/spaces/{space}/file-observation?path=…` → EDN 관측 메타데이터. `include=preview`는 유효 UTF-8 Markdown ≤32 KiB의 원문, `include=bytes`는 선택한 파일 바이트의 base64를 **같은 read** 결과로 덧붙인다. 기본·MCP는 내용 없이 메타데이터만 읽는다. 예시 shape는 아래와 같으며 이 항목은 pilot 전용이다.

  ```clojure
  {:observation/version 1
   :observation-id "..." :observed-at "..."
   :authority :file :coverage :single-file
   :artifact-ref nil :revision nil
   :locator {:space "notes" :path "plan.md"}
   :representation {:role :original :format "text/markdown" :format-basis :extension
                    :blob {:sha256 "sha256:..." :bytes 64}}}
  ```

- **파일 변경 ctx:** owner/locator와 관측 시각·digest 이상을 추측하지 않는다. 자체 작업/외부 writer나 파일 시스템 이벤트의 의도는 여기서 판단하지 않는다. 읽는 중 파일이 바뀐 증거가 있으면 `:file-changing`을 반환한다. host는 symlink/특수 파일을 거절하고 관측 전후 상태를 비교한다. 이것은 hostile concurrent FS에 대한 sandbox도, 모든 외부 edit을 잡는 snapshot/락도 아니다.
- **Workbench:** 기존 RHS Inspector 안의 선택적 `File observation`. 사용자가 눌러 찍은 첫 관측을 기준으로 두고 manual check 또는 포커스 복귀에 현재 파일을 다시 읽는다. 실제로 읽은 두 판의 line span/byte digest를 보여 준다. draft, save, navigation, history는 변경하지 않는다. 페이지/Space 교체나 종료 후 도착한 응답은 버린다. 네트워크/권한/삭제 에러를 '변경 없음'으로 표기하지 않는다. 별도 daemon watcher/자동 새로고침 없음.
- **CLI/MCP:** `qs artifact inspect`, `qs_observe_file`이 대상 메타데이터를 공유한다. 명시적으로 `qs artifact export … --out NEW` 하면 하나의 수동 복구 묶음(읽을 수 있는 README, JSON manifest, SHA-256, 정확한 원본 바이트). `verify`, 두 묶음의 `diff`, `restore --out NEW`는 서버 없이도 작동하며 원본 입력·기존 대상은 쓰지 않는다. 이 묶음은 파일 한 건 보존이지 Space/PIM/ACL/Revision history 백업이 아니다.

## 사용 및 독립 복구

로컬 테스트 전용 Space를 준비한다. Workbench는 **별도 개발 트리에서 빌드한 브라우저 아티팩트**가 필요하다 (`npm --prefix apps/qs run build:workbench`). `QS_HOST=127.0.0.1`, 합성 전용 `QS_ROOT`·`QS_SPACES`, `QS_FILE_OBSERVATION_SPACES=notes`로 개발 엔트리를 띄우거나, 임시 앱 `start`에 `fileObservationSpaces: ['notes']`를 준다. 기본 host/DSH 설치와 체크인된 제품 번들은 바꾸지 않는다. 토큰을 요구하는 설치에서 Workbench는 기존 `/v1` 인증 없이는 401/403을 표시한다. 인증을 통과시키려고 Bearer를 브라우저나 URL에 주입하지 않는다. 신뢰하는 로컬 소스만 대상으로 하고, 호스트에서 동시에 디렉터리를 재배치하는 비신뢰 writer를 격리하는 기능이 아니다.

인증이 있는 합성 호스트라면 `QS_URL`, `QS_TOKEN`, `QS_SPACE`를 해당 fixture에 맞춰 사용한다. 배포 전에는 아래 `qs` 대신 checkout의 `node packages/qs/bin/qs.js`를 사용한다. 아래 디렉터리는 새 경로여야 한다.

```sh
qs artifact inspect '자료/원본.md' --space notes
qs artifact export '자료/원본.md' --space notes --out ./before
# 같은 파일을 별도 편집기로 수정한 다음...
qs artifact export '자료/원본.md' --space notes --out ./after
qs artifact verify ./before
qs artifact diff ./before ./after
qs artifact restore ./before --out ./restored
```

묶음은 `README.md`, `manifest.json`, `SHA256SUMS`, `data` 4개 파일이다. `data`는 확장자를 제거하고 다시 렌더링한 것이 아니라 원래 바이트 그대로다. QS가 없어도 표준 `sha256sum -c SHA256SUMS`로 세 파일의 fixity를 확인하고, `manifest.json`의 설명대로 새 폴더에 원 확장자로 복사해 읽을 수 있다. 체크섬은 우발 변경 검출이지 작성자 인증이나 신뢰 증명이 아니다. CLI restore는 검증 후 새 폴더만 만든다. 중단된 export/restore는 완전한 복구본으로 취급하지 않고 새 위치에 다시 실행한다. 원본·기존 묶음은 건드리지 않는다.

## 검증 결과와 중단 지점

격리한 합성 Space와 Node 24.23.0, JDK 21·Chromium으로 실행했다. 실제 배포 / 운영 vault에 대한 장애 복구 증명이 아니다.

| 실행 | 결과와 범위 |
| --- | --- |
| `npm run check`; `npm run test:contracts` | **11/11** 계약. [파일 관측](../../test/contract/file-observation.test.mjs): 기본 OFF·권한·경로·size, 정확한 Markdown/바이너리, 바이트 동일한 다른 주소, A→B→A, 관측 도중 교체 시 409, rename 후 기존 주소 404, 재시작·원본·`.qs` 무변경. |
| `npm --prefix packages/qs test`; 두 v1 통합 테스트 | **24/24** 단위/CLI/MCP, [Artifact v1](../../packages/qs/test/artifact-v1.mjs) + [Journal v1](../../packages/qs/test/journal-v1.mjs) **2/2**. 실제 loopback HTTP·stdio MCP·CLI가 같은 관측을 읽음. 서버 종료 후 exact Markdown/BOM/CRLF·바이너리 복구, 기존 목적지와 변조 체크섬 거절. 기존 Journal receipt/restart 유지. |
| Workbench unit/build/Chromium; 서버 smoke | 앱 **21 테스트 / 185 assertions**, [Chromium **31/31**](../../apps/qs/test/browser/workbench.spec.mjs#L237-L378), [서버 **80 checks**](../../test/integration/server-smoke.mjs). draft·navigation·늦은 응답 격리, 기존 save/capture/PWA. Workbench/Lab 별도 빌드 및 제품 아티팩트 경계 통과. |

`npm pack --dry-run`에서 제품/CLI의 새 파일 포함도 확인했다. 생성된 브라우저 파일은 격리한 빌드에서만 갱신했다. 기존 배포 바이너리·tarball은 갱신하지 않았다.

**아직 열려 있는 P1:** 로드맵 I01/I02의 안정 파일 Artifact ref/rebind와 보존된 Revision은 미검증이다(서로 다른 **locator/관측**까지만 검증). 자동 저장 충돌 방지, watcher/이력 보존, 다중 파일 복구, federated PIM+file query도 이번 계약에 없다. 문제가 발견되면 `fileObservationSpaces` 설정을 빼면 된다. 원본 전환이나 데이터 rollback이 없고, 이미 내보낸 묶음은 별도로 남는다.
