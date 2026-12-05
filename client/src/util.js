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

/**
 * Turns page paths and directory paths into a folder/page tree.
 * Directory paths come from the server explorer API and include empty
 * directories; `empty` marks folders with no descendant pages.
 */
export function buildTree (pages, folders = []) {
  const root = { type: 'folder', name: '', path: '', children: new Map() }

  const ensureFolder = (parts) => {
    let node = root
    for (let index = 0; index < parts.length; index += 1) {
      const part = parts[index]
      let child = node.children.get(part)
      if (!child) {
        child = {
          type: 'folder',
          name: part,
          path: parts.slice(0, index + 1).join('/'),
          children: new Map(),
        }
        node.children.set(part, child)
      }
      if (child.type === 'page') return null
      node = child
    }
    return node
  }

  for (const folder of folders) {
    if (typeof folder !== 'string' || folder.length === 0) continue
    ensureFolder(folder.split('/').filter(Boolean))
  }

  for (const page of pages) {
    const parts = page.split('/').filter(Boolean)
    const name = parts.pop()
    if (!name) continue
    const parent = ensureFolder(parts)
    if (!parent) continue
    if (!parent.children.has(name)) {
      parent.children.set(name, { type: 'page', name, path: page })
    }
  }

  const finalize = (node) => {
    if (node.type === 'page') return node
    const children = [...node.children.values()]
      .map(finalize)
      .sort((a, b) => (a.type === b.type ? a.name.localeCompare(b.name) : a.type === 'folder' ? -1 : 1))
    const empty = children.every((child) => child.type === 'folder' && child.empty)
    return { ...node, children, empty }
  }

  return finalize(root).children
}

export function nowTime () {
  return new Date().toLocaleTimeString('ko-KR', { hour12: false })
}
