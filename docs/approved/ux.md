---
human_read_pct: null
---
# ux

this file MUST be edited only by human, not agent.

## tree

legend for [ ] entry:
- [D]: Drafted
- [R]: Refused
- [I]: Idea
- [X]: Approved
- [LTR]: left-to-right; following bullet entries are sorted as LTR order
- [TTB]: top-to-down; following bullet entries are sorted as TTB order
- [UDLR]: up and down, left and right splits
- quantifiers:
  - `*`: zero or more
  - `?`: optional
- `<name>`: instantiated abstract element

abbreviations:
- vloc: view location
- tbar: title bar
- lhs: left-hand side
- ilhs: inner left-hand side
- rhs: right-hand side
- bhs: bottom-hand side
- sbar: status bar

addtional tips:
- "{ } actions" are represented as "⋯" icon

- quicksilver application (at first, for desktop version)
  - main window [TTB]
    - title bar (`vloc:tbar`) [LTR]
      - [D] app icon
      - [R] menu bar [file | edit | selection | view | go | run]
      - [R] command center
      - [X] title & drag region
      - [X] layout control [LTR]
        - [X] toggle:lhs
        - [X] toggle:bhs
        - [X] toggle:rhs
        - [D] split
        - [D] picker
      - [X] window controls [LTR]
        - [D] minimize
        - [D] maximize / restore
        - [X] close
    - workbench body [LTR]
      - activity bar (`vloc:lhs`) [TTB]
        - view container switcher [TTB]
          - [X] explorer
          - [X] search
          - [X] calendar
          - [D] knowledge graph
          - [D] collections
        - flexible spacer
        - global actions [TTB]
          - [R] space switcher
          - [X] manage
      - primary side bar (`vloc:ilhs`)? [TTB]
        - <active view container>
          - container header [LTR] 
            - title e.g. "explorer", "search", etc.
            - container actions *
          - views [TTB]
            - <view> *
              - view header [LTR]
                - collapse toggle
                - title e.g. "space explorer", "bookmarks", etc.
                - badge?
                - view actions *
              - view body?
              - view resize handle? // exist for all view entries except for last view
        - <or some contributed custom view container..>
      - editor area (`vloc:main`)
        - editor gtoup layout [UDLR]
          - <editor group> [TTB] *
            - group header [LTR]
              - tab strip
                - <editor tab> *
                  - resource icon
                  - label
                  - description?
                  - state indicator?
                  - close / unpin action
                - tab overflow control?
              - editor toolbar [LTR]
                - editor actions *
                - split action
                - more actions
            - navigation bar [LTR]?
              - navigation controls
                - previous
                - next
              - breadcrumbs
                - <breadcrumb item> *
            - editor viewport
              - <active editor instance>
                - markdown editor
                  - [D] sticky scroll?
                  - editor body [LTR]
                    - [D] gutter?
                      - line numbers
                      - folding controls
                      - decorations *
                    - content canvas
                      - text
                      - inline widgets *
                      - block widgets *
                    - [D] minimap?
                    - scroll bar
                - [R] source code editor
                - [D] rendered document viewer
                - [D] canvas editor
                - [R] table editor
                - [D] media viewer
                - contributed editors *              
      - secondary side bar (`vloc:rhs`) [TTB]?
        - container switcher [LTR]
          - inspector
          - agent
          - contributed containers *
        - <active view container>>
          - container header
          - views [TTB]
            - <view> *
              - view header
              - view body
              - view resize handle?
        - where <active view container> == inspector container
          - properties view
          - outline view
          - backlinks view
          - outgoing links view
          - [D] local graph view
          - contributed views *
    - panel (`vloc:bhs`)? [TTB]
      - panel header [LTR]
        - panel container switcher [LTR]
          - [D] space overview
          - [D] configuration
          - [D] data
          - [D] code
          - [D] plugins
          - [D] maintenance
          - [D] console
          - terminal
          - contributed containers *
        - panel actions
          - context actions *
          - maximize / restore
          - close
      - [D] <active view container>
        - views *
    - status bar(`vloc:sbar`) [LTR]
      - // status item can be occur conditioned by scope
      - [D] left items [LTR]
        - connection status
        - revision status
        - error / warning count
        - contributed items *
      - flexible spacer
      - [D] right items
        - cursor's coordinate (row / col)
        - indentation
        - encoding
        - line break (LF / CRLF)
        - language mode
        - [D] agent
        - contributed items *
        - notification
  - [D] auxiliary windows
    - editor groups
  - overlays & tansient UI
    - command palette & picker
      - input field
      - filter / mode indicator?
      - result list
        - result group *
        - result item *
      - preview?
      - action hints?
    - [D] notifications & toasts
      - toast stack
        - notification center
    - [D] hover & intellisense widgets
      - hover card
      - completion list
      - completion detail
    - [D] peek view
      - peek header
      - peek viewpor
        - reference list?
    - [D] modal dialogs & context menus
      - modal dialog
      - context menu
        - menu item *

```text
EditorGroupLayout :=
    EditorGroup
  | Split(horizontal, EditorGroupLayout[])
  | Split(vertical, EditorGroupLayout[])
```

## special layout modes & multi-window

- [D] auxiliary window
- [D] zen mode & centered layout

## concepts

- Window: 독립적인 화면과 OS 창
- View Location: UI가 배치될 수 있는 위치
- View Host: Container를 수용하는 영역
- View Container: 여러 View의 논리적 묶음
- View: 독립적인 기능적 화면
- Editor Group: Editor Instance들의 탭 및 배치 단위
- Editor Instance: 특정 대상을 읽거나 편집하는 인스턴스
- Editor Viewport: Editor가 렌더링되는 공간
- Action: 실행 가능한 사용자 행위
- Status Item: 상태 정보의 표현
- Overlay: 일시적으로 표시되는 UI 표면