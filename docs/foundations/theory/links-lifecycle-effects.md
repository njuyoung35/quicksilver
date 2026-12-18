---
title: 링크, 생명주기, 외부 효과
status: proposed and open
human_read_pct: null
---
# 링크, 생명주기, 외부 효과

**정적 지식과 lifecycle의 접합점을 연구하되, 모든 문서나 링크에 상태머신을 강제하지 않는다.** 링크로 표현할 수 있는 lifecycle에는 별도 machine이 필요 없다는 것이 D09의 방향이고, 외부 효과 전체 캡처·완전 재현은 D11에서 확정되지 않았다.

## 링크의 종류와 계약

| 링크 | 의미 | 필요한 불변식 |
| --- | --- | --- |
| Inline mention | 본문이 대상을 언급 | source revision/anchor 추출, unresolved 허용 |
| Semantic relation | 주장/분류/소속 | owner, relation definition, support, 권한 |
| Transclusion | 다른 표현의 표시 | target revision/selector, cycle/depth, escaping |
| External locator | 외부 정보 참조 | 관측된 availability, 외부 정본 존중 |
| Embedded query | 조건에 따른 동적 결과 | snapshot/coverage, read-only default, resource limit |
| Managed lifecycle link | 승인·유효 기간·publication·commitment | assertion identity 여부, valid/tx time, revoke/end |

`live`, `pinned`, `as-of`, `external-observed`는 target selection mode 후보이며, live/pinned를 명시하면 교육 문서와 일지를 다르게 유지할 수 있다. **`link to revision`과 `link to artifact`는 다르다.** transclusion 렌더링이 바뀌어도 source Markdown의 content revision이 바뀐 것은 아니며, export/publish가 참조 내용을 고정하면 새 representation이 생길 수 있다. 동적 query가 권한 없는 데이터로 확대되거나 recursive loop를 만들지 않게 한다.

## 링크 정본과 temporal store

- 본문에서 추출한 link는 **파생 projection**(S9), 작성자가 독립 선언한 관계는 S2/S3 정본, support가 여럿이면 분리한다.
- occurrence anchor가 편집 후 이동하면 extraction을 갱신하고, occurrence-level ID는 필요할 때만 도입한다.
- 관계가 사라졌다는 관측은 **과거에 존재한 사실을 삭제하지 않는다.**
- `add`, `end-validity`, `retract-assertion`, `rebind`, `resolve`, `inverse`, `query-at`, `pin-target`은 후보 연산이다. **철회와 유효기간 종료는 다르다.** 12월 2일 종료를 12월 5일 기록하면 valid-to와 tx order가 다르다.
- link row 하나에 모든 provenance를 강제하지 않는다. 관리되는 관계만 세부 이력을 두고, 단순 링크 변경이 전역 어휘 개정이 되지 않게 한다.

현재 QS의 링크는 record 안의 `[from relation to]` triple이고, 독립 temporal link store·support 분리·validity interval은 없다. [식별자와 이력](../../core/identity.md)의 경계를 따른다.

## Operation, ctx, effects

```text
request + args
  -> resolve capabilities / authorize / collect minimal read effects
  -> frozen inputs + snapshot tokens + definition versions
  -> pure plan (desired local delta + effect intents)
  -> preview / approve / revalidate / durable commit
  -> dispatch external effect, durable attempt/outcome
  -> reconcile / retry / compensate if possible
```

**ctx에 필요한 것만 capture한다:** now+zone, 생성된 ID, actor/authority 결정 ref, arguments, source revision/digest, 관측 응답의 필요한 부분, code/definition version. 권한은 commit 시 다시 확인한다. 비밀 token이나 개인 외부 응답 전체를 로그에 저장하지 않는다. hash만 남기면 입력 원문을 재현하지 못할 수 있으므로, 필요한 입력은 승인된 저장소에 pin하거나 replay 범위가 제한됨을 명시한다.

- 순수 계산이 deterministic이어도 dependency/rounding/timezone이 다르면 결과가 달라질 수 있다.
- materialized committed result가 history 조회의 기본이다.
- **외부 쓰기 효과**(발행, upload, notification)는 domain commit과 다른 시스템의 행동이다. pending effect intent를 durable하게 저장할 사례를 먼저 고른다.
- timeout은 실패 확정이 아니라 **unknown**일 수 있다. 중복 호출이 위험하면 reconcile before retry, provider idempotency 지원 여부에 따라 manual review. ‘exactly once’를 일반 보장하지 않는다.
- compensation은 새 연산이지 과거를 지우는 rollback이 아니다. 재시작 후 재개해야 하는 timer/async job은 durable schedule/lease/attempt로 다루고 process runtime과 분리한다.

현재 PIM preview/commit/receipt는 이 방향의 **부분 구현**이며, 여러 파일 ACID도 durable outbox도 아니다. [v0.4 인수 원장](../../architecture/information-substrate.md#현행-저장-책임과-차이)을 함께 본다.

## 도메인 lifecycle과 문서

문서 내용 관리와 공개/발행/유효성의 책임은 독립이다. 예: r7 공개, r8 draft 가능. `publish`의 subject는 artifact 전체가 아니라 승인된 revision/representation + target일 수 있다. bounded draft는 scope/definition-of-done만 있으면 되고, living reference의 health는 staleness·review date로 측정한다. FSM은 필요한 경우 machine definition + persisted state + input transition으로 표현하되, 실제 statecharts 엔진 도입은 working memory/delayed effect/replay/activation 수요를 보고 판단한다.

‘PID 개념의 발현’은 bounded writing, ‘PID의 쓰임’은 living reference, ‘PID의 모든 것’은 넓은 coverage, 일지는 snapshot, 교육 자료는 publication이다. 제목이 책임을 암시해도 이름만으로 machine을 자동 선정하지 않는다. 완결은 선언한 범위에 상대적이며, 모든 미완성 문서를 부채로 보지 않는다.

## 관측 지표

Static: fan-out skew, cross-boundary link, unknown attr, unresolved ref, schema conflict. Temporal: reclassification churn(관찰 기간·분모 명시), co-access 거리(동의·device privacy), old ref decay(관측 누락 주의). 지표는 **diagnostic이지 자동 재분류 근거가 아니다.** 문서 health는 bounded/living/publication 정책별로 다르며, 모든 지표를 EAVT에 저장할 필요는 없다. 실제 수요 없으면 구현을 보류한다.
