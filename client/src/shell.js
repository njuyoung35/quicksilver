/** Workbench shell geometry and shortcut primitives. */

export function px (value, fallback) {
  const number = Number(value)
  return Number.isFinite(number) ? number : fallback
}

export function containerByRegion (containers, region) {
  return Object.values(containers ?? {}).find((container) => container.region === region) ?? null
}

export function containerSize (containers, region) {
  return containerByRegion(containers, region)?.size ?? {}
}

export function layoutStyle (containers, overrides = {}) {
  const titlebar = containerSize(containers, 'titlebar')
  const lhs = containerSize(containers, 'lhs')
  const ilhs = containerSize(containers, 'ilhs')
  const bhs = containerSize(containers, 'bhs')
  const statusbar = containerSize(containers, 'statusbar')
  return [
    `--qs-titlebar-h:${px(titlebar.height, 48)}px`,
    `--qs-lhs-w:${px(lhs.width, 48)}px`,
    `--qs-ilhs-w:${px(overrides.ilhsWidth ?? ilhs.width, 280)}px`,
    `--qs-bhs-h:${px(overrides.bhsHeight ?? bhs.height, 240)}px`,
    `--qs-statusbar-h:${px(statusbar.height, 24)}px`,
  ].join(';')
}

export function overlayStyle (container) {
  const size = container?.size ?? {}
  const parts = []
  if (size.width) parts.push(`width:${px(size.width, 640)}px`)
  if (size['max-width']) parts.push(`max-width:${px(size['max-width'], 720)}px`)
  if (size['max-height']) parts.push(`max-height:${px(size['max-height'], 480)}px`)
  return parts.join(';')
}

export const DEFAULT_MOBILE = {
  breakpoint: 768,
  'hide-containers': ['lhs', 'ilhs', 'bhs', 'rhs'],
  drawer: {
    containers: ['lhs', 'ilhs'],
    'right-containers': ['rhs'],
    edge: 'left',
    'edge-width': 28,
    width: '100%',
    toggle: true,
  },
}

export function matchShortcut (event, shortcut) {
  const parts = String(shortcut).split('-').map((part) => part.toLowerCase())
  const key = parts.pop()
  const mod = parts.includes('mod')
  const shift = parts.includes('shift')
  const alt = parts.includes('alt')
  const modMatches = mod ? (event.metaKey || event.ctrlKey) : true
  const ctrlMatches = parts.includes('ctrl') ? event.ctrlKey : true
  const metaMatches = parts.includes('meta') ? event.metaKey : true
  return event.key.toLowerCase() === key && modMatches && ctrlMatches && metaMatches &&
    event.shiftKey === shift && event.altKey === alt
}
