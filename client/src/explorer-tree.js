/** Pure navigation over the server-provided explorer tree. */

export function allNodes (nodes) {
  const output = []
  const walk = (list) => {
    for (const node of list ?? []) {
      output.push(node)
      if (node.children) walk(node.children)
    }
  }
  walk(nodes)
  return output
}

export function findNode (nodes, path) {
  if (!path) return null
  return allNodes(nodes).find((node) => node.path === path) ?? null
}

export function flattenVisible (nodes, collapsed) {
  const output = []
  const walk = (list) => {
    for (const node of list ?? []) {
      output.push(node)
      if (node.type === 'folder' && node.children && !collapsed.has(node.path)) walk(node.children)
    }
  }
  walk(nodes)
  return output
}

export function parentPath (path) {
  const value = String(path ?? '')
  const index = value.lastIndexOf('/')
  return index >= 0 ? value.slice(0, index) : ''
}

export function parentFolder (nodes, path) {
  let parent = parentPath(path)
  while (parent) {
    const node = findNode(nodes, parent)
    if (node?.type === 'folder') return node
    parent = parentPath(parent)
  }
  return null
}
