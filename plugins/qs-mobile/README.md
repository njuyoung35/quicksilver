---
author: deepseek
---
# @qs/mobile

Device layout overrides for phones.

- hides `lhs`/`ilhs`/`bhs`/`rhs` by default (dock off)
- `lhs` + `ilhs` become a 92%-wide left drawer over the center row; `rhs` becomes a right inspector drawer
- the top-bar QS monogram toggles the left drawer
- 32px edge swipes open the left/right drawers; reverse swipes close them
- mobile top bar owns page context; the statusbar is hidden
- drawer footer holds pane tabs plus the space selector and Settings
- `:drawer :navigation` is `:footer` by default; set it to `:rail` to reintroduce the vertical activity rail
- breakpoint / drawer width / navigation mode are EDN (`modules/qs-mobile.mod.cljc`)

The payload carries this as `:devices {:mobile {...}}`; the Replicant workbench applies it
when the viewport is below the breakpoint or the client is mobile.
