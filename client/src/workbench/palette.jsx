import React, { useEffect, useMemo, useRef, useState } from 'react'
import { Icon } from './icons.jsx'

/**
 * Command palette / page picker. One overlay, two modes:
 * `command` lists actions, `page` lists pages.
 */
export function Palette ({ mode, commands, pages, onClose, onOpenPage }) {
  const [query, setQuery] = useState('')
  const [index, setIndex] = useState(0)
  const inputRef = useRef(null)

  const items = useMemo(() => {
    const source = mode === 'page'
      ? pages.map((path) => ({ id: `page:${path}`, title: path, hint: 'page', run: () => onOpenPage(path) }))
      : commands
    const needle = query.trim().toLowerCase()
    return needle
      ? source.filter((item) => `${item.title} ${item.hint ?? ''}`.toLowerCase().includes(needle))
      : source
  }, [mode, pages, commands, query, onOpenPage])

  useEffect(() => {
    inputRef.current?.focus()
  }, [])

  useEffect(() => {
    setIndex(0)
  }, [query])

  const commit = (item) => {
    if (!item) return
    item.run()
    onClose()
  }

  const onKeyDown = (event) => {
    if (event.key === 'Escape') {
      event.preventDefault()
      onClose()
    } else if (event.key === 'ArrowDown') {
      event.preventDefault()
      setIndex((value) => Math.min(value + 1, items.length - 1))
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      setIndex((value) => Math.max(value - 1, 0))
    } else if (event.key === 'Enter') {
      event.preventDefault()
      commit(items[index])
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-start justify-center bg-black/40 pt-24"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
    >
      <div className="w-[min(620px,calc(100vw-2rem))] overflow-hidden rounded-box border border-base-300 bg-base-100 shadow-2xl">
        <div className="flex items-center gap-2 border-b border-base-300 px-3 py-2">
          <Icon name={mode === 'page' ? 'search' : 'terminal'} size={16} className="text-base-content/40" />
          <input
            ref={inputRef}
            className="grow bg-transparent text-sm outline-none placeholder:text-base-content/30"
            placeholder={mode === 'page' ? 'Open page…' : 'Run a command…'}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            onKeyDown={onKeyDown}
          />
          <span className="text-[11px] text-base-content/40">esc</span>
        </div>
        <ul className="max-h-80 overflow-y-auto p-1">
          {items.length === 0 && <li className="px-3 py-6 text-center text-sm text-base-content/40">No matches.</li>}
          {items.map((item, itemIndex) => (
            <li key={item.id}>
              <button
                type="button"
                onMouseEnter={() => setIndex(itemIndex)}
                onClick={() => commit(item)}
                className={`flex w-full items-center justify-between rounded-field px-3 py-1.5 text-left text-sm ${
                  itemIndex === index ? 'bg-base-200' : ''
                }`}
              >
                <span className="truncate">{item.title}</span>
                {item.hint && <span className="ml-3 shrink-0 text-[11px] text-base-content/40">{item.hint}</span>}
              </button>
            </li>
          ))}
        </ul>
      </div>
    </div>
  )
}
