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

export function encodePath (path) {
  return path.split('/').map(encodeURIComponent).join('/')
}

export function spaceUrl (space) {
  return `/s/${encodeURIComponent(space)}`
}

export function pageUrl (space, path) {
  return `${spaceUrl(space)}/${encodePath(path)}`
}

/** Turns a flat list of page paths into a folder/page tree. */
export function buildTree (paths) {
  const root = { type: 'folder', name: '', path: '', children: new Map() }
  for (const path of paths) {
    const parts = path.split('/')
    let node = root
    parts.forEach((part, index) => {
      const leaf = index === parts.length - 1
      if (!node.children.has(part)) {
        node.children.set(part, {
          type: leaf ? 'page' : 'folder',
          name: part,
          path: leaf ? path : parts.slice(0, index + 1).join('/'),
          children: leaf ? null : new Map(),
        })
      }
      node = node.children.get(part)
    })
  }
  const finalize = (node) => {
    if (!node.children) return node
    const children = [...node.children.values()]
      .map(finalize)
      .sort((a, b) => (a.type === b.type ? a.name.localeCompare(b.name) : a.type === 'folder' ? -1 : 1))
    return { ...node, children }
  }
  return finalize(root).children
}

export function nowTime () {
  return new Date().toLocaleTimeString('ko-KR', { hour12: false })
}
