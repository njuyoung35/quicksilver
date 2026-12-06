/** Small helpers shared by the workbench shell. */

const RESERVED = new Set(['api', 'v1', 'assets', 'spaces', 's'])

export function parseRoute (pathname) {
  const match = /^\/(?:s\/)?([^/]+)(?:\/(.*))?$/.exec(pathname)
  if (!match || RESERVED.has(match[1])) return null
  const space = decodeURIComponent(match[1])
  const path = (match[2] ?? '')
    .split('/')
    .filter(Boolean)
    .map(decodeURIComponent)
    .join('/')
  return { space, path }
}
