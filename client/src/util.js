/** Small helpers shared by the workbench shell. */

export function parseRoute (pathname) {
  const match = /^\/s\/([^/]+)(?:\/(.*))?$/.exec(pathname)
  if (!match) return null
  const space = decodeURIComponent(match[1])
  const path = (match[2] ?? '')
    .split('/')
    .filter(Boolean)
    .map(decodeURIComponent)
    .join('/')
  return { space, path }
}
