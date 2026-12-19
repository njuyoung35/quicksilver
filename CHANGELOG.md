# 변경 이력

Quicksilver의 주요 변경 사항을 이 문서에 기록합니다. 형식은 [Keep a Changelog 1.1.0](https://keepachangelog.com/ko/1.1.0/)을 따르며, 버전은 [Semantic Versioning](https://semver.org/lang/ko/)을 따릅니다.

## [Unreleased]

### Added

- 개발 REPL을 `C.UTF-8` 로케일에서 실행하는 `just repl` 진입점을 추가했습니다.

## [0.0.1] - 2026-12-19

### Added

- 순수 `.cljc` 로그 컴포넌트: Malli 입력 검증, 동기 UUIDv7·UUIDv5, 이중 시간축 정규화와 시간순 정렬, 확장 속성 키·타입 집계, 순수 EDN 중간 표현과 마크다운 렌더러.
- 로그 컴포넌트의 JVM 단위 테스트를 `bb check`와 `just check`에 통합했습니다. CLJS 분기는 `clj-kondo` 정적 검증 범위에 포함합니다.
- 불변 사건 원장과 가변 실체를 구분하는 [ADR-0001](docs/adr/ADR-0001-epistemology-and-mutability.md)을 기록했습니다.

### Changed

- [로그 계약](docs/contracts.md)에 기록자의 IANA 시간대 `:log/tz`를 도입했습니다. 로그 종류를 `:entry`와 `:checkpoint`로 제한하고, 일일 가변 상태는 M1의 별도 실체로 분리합니다.
- `0.0.1`부터 SemVer `0.0.x`와 변경 이력·ADR 유지 규약을 적용합니다.

### Removed

- Polylith와 정적 린트 확인에 사용하던 임시 `smoke-kondo` 컴포넌트 및 베이스를 제거했습니다.
