---
author: deepseek
---
# @qs/mobile

Device layout overrides for phones.

- hides `lhs`/`ilhs`/`bhs`/`rhs` by default (dock off)
- `lhs` + `ilhs` become a left drawer over the center row
- edge swipe from the left opens, right-to-left closes
- topbar and statusbar stay fixed
- breakpoint / drawer width are EDN (`modules/qs-mobile.cljc`)

The payload carries this as `:devices {:mobile {...}}`; the Lit shell applies it
when the viewport is below the breakpoint or the client is mobile.
