import React from 'react'
import { dockTabsList } from '../registry.js'
import { Icon } from './icons.jsx'

/** Bottom dock (VS Code panel / SilverBullet "workbench"): tabbed utilities. */
export function Dock ({ open, tab, onTab, onClose, context }) {
  if (!open) return null
  const tabs = dockTabsList()
  const active = tabs.find((entry) => entry.id === tab) ?? tabs[0]
  const Component = active?.component

  return (
    <footer className="flex h-60 shrink-0 flex-col border-t border-base-300 bg-base-100">
      <div className="flex h-9 shrink-0 items-center gap-1 border-b border-base-300 px-2">
        <span className="mr-2 text-[11px] font-semibold uppercase tracking-wider text-base-content/50">Dock</span>
        {tabs.map((entry) => (
          <button
            key={entry.id}
            type="button"
            onClick={() => onTab(entry.id)}
            className={`rounded-field px-2.5 py-1 text-xs ${
              (active?.id ?? tab) === entry.id
                ? 'bg-base-200 font-medium text-base-content'
                : 'text-base-content/60 hover:bg-base-200/60'
            }`}
          >
            {entry.title}
          </button>
        ))}
        <div className="ml-auto">
          <button type="button" className="btn btn-ghost btn-xs btn-square" title="Close dock" onClick={onClose}>
            <Icon name="x" size={14} />
          </button>
        </div>
      </div>
      <div className="min-h-0 flex-1 overflow-auto px-4 py-3">
        {Component ? <Component context={context} /> : <p className="text-sm text-base-content/40">No dock tabs registered.</p>}
      </div>
    </footer>
  )
}
