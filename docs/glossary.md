---
author: deepseek
---
# Glossary

| 용어 | 정의 |
| --- | --- |
| **space** | 마크다운 페이지 디렉토리. 예: 이 저장소의 `docs/`. 서버가 등록하고 호스팅한다 |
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
| **projection** | 로그에서 파생된 뷰/상태. 버려도 되는 것 |
| **lens** | 저장소 위에 씌우는 교체 가능한 해석·표현 |
| **role / facet** | 저장소 내부의 고정 클래스가 아니라, 투영이 이벤트를 해석해 부여하는 역할 |
| **src** | 출처 클래스: `human/*`, `collector/*`, `derived/*` |
| **collector** | 기계적 관측. 고빈도·저밀도·노이즈 |
| **derived** | 기계적 해석. 알고리즘 교체 시 재생성 가능 |
| **LoD** | Level of Detail. 생명주기 소유권을 위임하는 단계. 방임 / 외부 위임 / 완전 소유 |
| **membrane** | 모드(방임↔통제) 사이를 넘을 때 상태를 정리·승격하는 경계 |
| **surface** | 의도가 주입된 UX 평면: 스트림·캡처, 소비·리듬, 사유·작업, 자산·감사 |
| **plumber** | 자원 종류별로 요청을 알맞은 처리기로 라우팅하는 계층 |
| **narrow waist** | 소수의 균일한 연산(예: `push`와 `fold`)으로 다양한 대상을 다루는 설계 |
| **handle** | 살아있는 외부 객체를 EDN 세계에서 가리키는 식별자. 객체 자체는 넘기지 않는다 |
| **capability** | 플러그인이 요구하는 권한. 설치·활성화 시 검사 |
| **upcaster** | 오래된 스키마의 이벤트를 새 의미로 읽어주는 변환기 |
| **SPEC** | 아카이브 옆에 두는 평문 명세서. 포맷보다 오래 살아남는 규약 |
| **address header** | `sha256:`, `ev:`, `loc:`, `https:`, `ext:` 같은 자기 서술적 포인터 접두사 |
| **workbench** | 전체 애플리케이션 UI: 평면, 패널, 커맨드 팔레트, 상태바 |
| **command** | 이름으로 호출되는 일급 동작. 팔레트·키바인딩·메뉴에서 실행 |
| **activation event** | 플러그인을 깨우는 조건 (VS Code 차용) |
| **contribution point** | 플러그인이 UI/기능을 기여하는 선언 지점 (VS Code 차용) |
