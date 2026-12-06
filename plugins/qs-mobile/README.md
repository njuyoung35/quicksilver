---
author: deepseek
---
# @qs/mobile

Device layout overrides for phones.

- hides `lhs`/`ilhs`/`bhs`/`rhs` by default (dock off)
- `lhs` + `ilhs` become a full-width left drawer over the center row; `rhs` becomes a right inspector drawer
- left-edge swipe opens the left drawer; right-edge swipe opens the right drawer; reverse swipes close
- topbar and statusbar stay fixed
- breakpoint / drawer width are EDN (`modules/qs-mobile.mod.cljc`)

The payload carries this as `:devices {:mobile {...}}`; the Lit shell applies it
when the viewport is below the breakpoint or the client is mobile.
