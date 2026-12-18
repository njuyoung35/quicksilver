---
title: Timebox, Session, Task — 계획과 실제
status: proposed pilot
human_read_pct: null
---
# Timebox, Session, Task — 계획과 실제

**아직 구현 전이다.** 이 문서는 v0.4 `architecture/05-timebox-and-ux.md`의 모델을 현행 기능과 구별해 둔다. [Time Inbox](time-inbox.md)는 *기록* 기능이고 Timebox는 *계획된 시간 구간*이다. 이름이 비슷하다고 같은 저장소·전이 엔진을 쓰지 않는다.

| 개념 | 의미 | 현재 QS |
| --- | --- | --- |
| **Task** | 수행해야 할 책임 | PIM managed record + 전이 guard 있음 |
| **Timebox** | 계획된 시간 구간에 대한 allocation | 없음 |
| **Session** | 실제 활동 기록(시작/종료/소요) | 없음 |
| **Event** | 발생했거나 예정된 사건 | Calendar 후보, 미구현 |
| **Area/Project** | 지속적 책임 / 특정 목표 | record로 표현 가능, 전용 모델 없음 |

Task 완료와 Timebox 소비는 독립이다. 모든 Activity가 Task나 Timebox를 갖지는 않는다.

## 예: PID 글쓰기

```text
Task T1 — PID 글쓰기 (estimated 120m)
  Timebox B1 — 월 10:00–11:00 (planned 60m)
    Session S1 — 월 10:15–10:55 (actual 40m)
  Timebox B2 — 월 14:00–15:00 (planned 60m)
    Session S2 — 월 14:10–15:20 (actual 70m)
```

계획 120m, 실제 110m. reschedule은 계획을 바꾸며 실제 occurrence를 덮어쓰지 않는다. 동시에 수행된 session의 합계는 중복 시간을 셀 수 있으므로 **union-of-intervals와 attribution sum을 구별**한다. Project/Area에 중복 소속이면 집계 중복을 막거나 allocation weight가 필요하다. week/month/quarter는 CalendarPeriod의 bounds와 timezone convention으로 처리한다.

현행 어휘 `:timebox`, `:scheduled`, `:occurred`, `:time-for`를 먼저 확인하고 **같은 이름을 새로 만들지 않는다.**

## 최소 연산과 guard

| 대상 | 연산 후보 | guard |
| --- | --- | --- |
| Timebox | allocate, reschedule, resize, retarget, cancel | `start < end`, target 권한, expected revision; overlap은 정책에 따라 warn/reject |
| Session | start, pause, resume, end, retrospective record | lifecycle guard, monotonic elapsed vs wall clock, 누락/추정 시간 명시 |
| Task | 기존 managed ops, link/derive | 완료는 독립, generic patch로 보호 우회 금지 |
| Period | bounds, contains, overlaps, aggregate | local timezone/ISO week, half-open interval 권장, recurrence/DST 연구 |

첫 slice는 **allocate / reschedule / cancel + planned interval range query**면 충분하다. Session timer와 actual 집계는 별도다. Clock/ID는 host effect로 전달한다. 취소한 계획은 active allocation에서 빼되 이력은 남긴다. **종료와 완료를 같은 상태로 가정하지 않는다.** drag 후 preview → persist → restart → 재조회를 검증한다. Duration은 가능한 한 elapsed 기반으로 하고, local time의 DST gap/fold 규칙을 정한다.

## Workbench 배치 (후보)

LHS Calendar 진입점, ilhs Today/Week/Month/Time Inbox, editor 영역의 full-size grid, Task palette/Efforts에서 task 선택 후 timebox allocate, RHS Inspector에 title/target/ref/interval/owner/revision/diagnostic, BHS preview는 위험한 변경에만, Sbar는 active session. Efforts의 Project view에서 Timebox와 Session을 별도 view로 보되 같은 logical ref를 쓴다. drag가 없어도 keyboard/command palette로 조작 가능해야 한다. **Timebox 취소와 view hide를 구별**한다.

승인된 [UX 원본](../approved/ux.md)을 바꾸려면 별도 검토가 필요하다. Org agenda/clock, Sunsama, Akiflow, Obsidian Bases, Tana는 참고 사례일 뿐 내부 구현을 재현한다는 뜻이 아니다.

## Experience 조합 시험

새 전역 `ExperienceProfile` 런타임을 만들기 전에 세 fixture만 시험한다.

1. bounded writing + task scheduling
2. project + calendar + related artifacts
3. 기존 note의 publication adoption

각 fixture는 definition reference, default data, required capability, guard, view contribution을 **기존 plugin/feature registry**로 연결한다. 실패 fixture도 포함한다: frozen snapshot + direct edit, incompatible cardinality, missing renderer, unauthorized publish. `adopt` vs `instantiate`, `detach` vs `delete`, `disable plugin` vs `erase data`를 분리하고, plugin off에서도 데이터를 읽고 복구할 수 있어야 한다. 두 slice가 공통 seam을 보여 주기 전에는 새 타입 우주를 만들지 않는다.
