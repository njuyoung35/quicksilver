---
author: deepseek
---
# quicksilver docs

이 폴더는 quicksilver의 첫 번째 **space**입니다. 서버(`0.0.0.0:18081`)는 이 디렉토리를 그대로 호스팅하며, 브라우저에서는 `/spaces/docs`로 볼 수 있습니다. SilverBullet이 자기 `docs/`를 space로 쓰는 방식을 따른 초기 실험대입니다.

## 새 선언형 UI 런타임

- [Runtime 시작하기](runtime/index.md) — 새 구현의 실행 방법과 현재 범위
- [아키텍처와 명명 규칙](runtime/architecture.md) — 선언·상태·실행·시각의 경계와 확장 규약
- [UX 하위 계층](runtime/ux-components.md) — 승인 UX에서 레이아웃·컴포넌트·Zag 머신으로의 매핑
- [검증 범위](runtime/verification.md) — 보고서 기반 자동 테스트와 사람 검토 항목

## 기존 spaces 서버와 워크벤치 문서

- [ADR](adr.md) — 아키텍처 결정 기록
- [Architecture](arch.md) — 저장 모델, 이벤트, 런타임 경계
- [Development](dev.md) — 개발 환경, 명령, 설치 기록
- [Extension](extension.md) — 플러그인/확장 모델 (VS Code API 참조)
- [Features](features.md) — 기능·커맨드 인벤토리
- [Glossary](glossary.md) — 용어
- [UX](ux.md) — 평면, LoD, 트리거, 워크벤치
- [_agent/README.md](_agent/README.md) — 에이전트가 작성한 작업 문서 (본 문서와 격리)
