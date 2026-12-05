import React, { useMemo, useState } from 'react'
import { buildTree } from '../util.js'
import { Icon } from './icons.jsx'

function FolderRow ({ node, depth, collapsed, onToggle, onOpen, currentPath }) {
  const open = !collapsed.has(node.path)
  return (
    <li>
      <button
        type="button"
        onClick={() => onToggle(node.path)}
        className="flex w-full items-center gap-1 rounded-field px-2 py-1 text-left text-sm text-base-content/80 hover:bg-base-200"
        style={{ paddingLeft: `${depth * 12 + 8}px` }}
      >
        <Icon name={open ? 'chevronDown' : 'chevronRight'} size={13} className="shrink-0 opacity-70" />
        <Icon name="folder" size={14} className="shrink-0 opacity-60" />
        <span className="truncate">{node.name}</span>
      </button>
      {open && (
        <ul>
          {node.children.map((child) => (
            <TreeRow
              key={child.path}
              node={child}
              depth={depth + 1}
              collapsed={collapsed}
              onToggle={onToggle}
              onOpen={onOpen}
              currentPath={currentPath}
            />
          ))}
        </ul>
      )}
    </li>
  )
}

function PageRow ({ node, depth, onOpen, currentPath }) {
  const active = node.path === currentPath
  return (
    <li>
      <button
        type="button"
        onClick={() => onOpen(node.path)}
        className={`flex w-full items-center gap-1.5 rounded-field px-2 py-1 text-left text-sm hover:bg-base-200 ${
          active ? 'bg-base-200 font-medium text-base-content' : 'text-base-content/80'
        }`}
        style={{ paddingLeft: `${depth * 12 + 8}px` }}
      >
        <Icon name="file" size={14} className="shrink-0 opacity-60" />
        <span className="truncate">{node.name.replace(/\.md$/, '')}</span>
      </button>
    </li>
  )
}

function TreeRow ({ node, depth, collapsed, onToggle, onOpen, currentPath }) {
  return node.type === 'folder' ? (
    <FolderRow node={node} depth={depth} collapsed={collapsed} onToggle={onToggle} onOpen={onOpen} currentPath={currentPath} />
  ) : (
    <PageRow node={node} depth={depth} onOpen={onOpen} currentPath={currentPath} />
  )
}

/** Left sidebar: space pages as a collapsible tree, with a filter. */
export function Sidebar ({ pages, currentPath, onOpen, space }) {
  const [filter, setFilter] = useState('')
  const [collapsed, setCollapsed] = useState(() => new Set())
  const tree = useMemo(() => buildTree(pages), [pages])
  const filtered = useMemo(() => {
    const query = filter.trim().toLowerCase()
    return query ? pages.filter((path) => path.toLowerCase().includes(query)) : null
  }, [filter, pages])

  const toggle = (path) => {
    setCollapsed((previous) => {
      const next = new Set(previous)
      if (next.has(path)) next.delete(path)
      else next.add(path)
      return next
    })
  }

  return (
    <aside className="flex w-72 shrink-0 flex-col border-r border-base-300 bg-base-100">
      <div className="flex flex-col gap-2 border-b border-base-300 px-3 py-2.5">
        <div className="flex items-center justify-between">
          <span className="text-[11px] font-semibold uppercase tracking-wider text-base-content/50">Open</span>
          <span className="text-[11px] text-base-content/40">{pages.length} pages</span>
        </div>
        <label className="input input-sm w-full">
          <Icon name="search" size={14} className="opacity-50" />
          <input
            type="search"
            className="grow"
            placeholder={`Filter ${space ?? ''} pages`}
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
          />
        </label>
      </div>
      <nav className="min-h-0 flex-1 overflow-y-auto px-1 py-1.5">
        {filtered ? (
          <ul>
            {filtered.map((path) => (
              <li key={path}>
                <button
                  type="button"
                  onClick={() => onOpen(path)}
                  className={`flex w-full items-center gap-1.5 rounded-field px-2 py-1 text-left text-sm hover:bg-base-200 ${
                    path === currentPath ? 'bg-base-200 font-medium' : 'text-base-content/80'
                  }`}
                >
                  <Icon name="file" size={14} className="shrink-0 opacity-60" />
                  <span className="truncate">{path}</span>
                </button>
              </li>
            ))}
          </ul>
        ) : (
          <ul>
            {tree.map((node) => (
              <TreeRow
                key={node.path}
                node={node}
                depth={0}
                collapsed={collapsed}
                onToggle={toggle}
                onOpen={onOpen}
                currentPath={currentPath}
              />
            ))}
          </ul>
        )}
        {pages.length === 0 && <p className="px-3 py-4 text-sm text-base-content/40">No pages yet.</p>}
      </nav>
    </aside>
  )
}
