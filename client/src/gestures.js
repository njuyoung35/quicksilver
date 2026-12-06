/** Mobile edge-swipe policy. DOM events stay in the workbench shell. */

export function startEdgeSwipe ({ event, mobile, overlay, edge, width, open = false }) {
  if (!mobile || overlay) return null
  if (event.button !== undefined && event.button !== 0) return null
  const nearLeft = event.clientX <= edge
  const nearRight = event.clientX >= width - edge
  if (!open && !nearLeft && !nearRight) return null
  return { x: event.clientX, y: event.clientY }
}

export function resolveEdgeSwipe ({ gesture, event, mobile, edge, width, leftOpen, rightOpen }) {
  if (!gesture || !mobile) return null
  const dx = event.clientX - gesture.x
  const dy = event.clientY - gesture.y
  if (Math.abs(dx) < 48 || Math.abs(dx) <= Math.abs(dy)) return null
  if (leftOpen && dx <= -48) return 'close-left'
  if (rightOpen && dx >= 48) return 'close-right'
  if (!leftOpen && !rightOpen) {
    if (dx >= 48 && gesture.x <= edge) return 'open-left'
    if (dx <= -48 && gesture.x >= width - edge) return 'open-right'
  }
  return null
}
