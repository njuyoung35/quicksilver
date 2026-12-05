import React from 'react'
import * as DropdownMenu from '@radix-ui/react-dropdown-menu'
import { Icon } from './icons.jsx'

/**
 * Top bar: space switcher, current page, and the main entry points
 * (home, page picker, command palette, save, dock, theme).
 */
export function TopBar ({
  spaces,
  space,
  onSelectSpace,
  pagePath,
  dirty,
  onSave,
  onOpenPages,
  onOpenCommands,
  onHome,
  onRefresh,
  dockOpen,
  onToggleDock,
  theme,
  onToggleTheme,
}) {
  return (
    <header className="flex h-12 shrink-0 items-center gap-2 border-b border-base-300 bg-base-100 px-3">
      <DropdownMenu.Root>
        <DropdownMenu.Trigger asChild>
          <button className="btn btn-ghost btn-sm gap-1 font-semibold" title="Switch space">
            <Icon name="book" size={16} />
            {space ?? 'space'}
            <Icon name="chevronDown" size={14} />
          </button>
        </DropdownMenu.Trigger>
        <DropdownMenu.Portal>
          <DropdownMenu.Content
            className="z-50 min-w-52 rounded-box border border-base-300 bg-base-100 p-1 shadow-xl"
            sideOffset={6}
            align="start"
          >
            {spaces.map((entry) => (
              <DropdownMenu.Item
                key={entry.name}
                onSelect={() => onSelectSpace(entry.name)}
                className="flex cursor-pointer items-center justify-between rounded-field px-3 py-1.5 text-sm outline-none data-[highlighted]:bg-base-200"
              >
                <span>{entry.name}</span>
                {entry.name === space && <span className="text-xs text-primary">current</span>}
              </DropdownMenu.Item>
            ))}
            <DropdownMenu.Separator className="my-1 h-px bg-base-300" />
            <DropdownMenu.Item
              onSelect={onRefresh}
              className="cursor-pointer rounded-field px-3 py-1.5 text-sm outline-none data-[highlighted]:bg-base-200"
            >
              Reload pages
            </DropdownMenu.Item>
          </DropdownMenu.Content>
        </DropdownMenu.Portal>
      </DropdownMenu.Root>

      <div className="min-w-0 flex-1 truncate text-sm text-base-content/70">
        {pagePath ? (
          <span>
            <span className="text-base-content/40">{space} / </span>
            <span className="text-base-content">{pagePath}</span>
            {dirty && <span className="ml-2 rounded-full bg-warning/20 px-2 py-0.5 text-[11px] text-warning">unsaved</span>}
          </span>
        ) : (
          <span className="text-base-content/40">no page</span>
        )}
      </div>

      <button className="btn btn-ghost btn-sm btn-square" title="Home (docs index)" onClick={onHome}>
        <Icon name="house" size={17} />
      </button>
      <button className="btn btn-ghost btn-sm btn-square" title="Open page (Ctrl+K)" onClick={onOpenPages}>
        <Icon name="search" size={17} />
      </button>
      <button className="btn btn-ghost btn-sm btn-square" title="Commands (Ctrl+/)" onClick={onOpenCommands}>
        <Icon name="terminal" size={17} />
      </button>
      <button
        className="btn btn-ghost btn-sm btn-square"
        title={dirty ? 'Save (Ctrl+S)' : 'Saved'}
        onClick={onSave}
        disabled={!dirty}
      >
        <Icon name="save" size={17} />
      </button>
      <button
        className={`btn btn-ghost btn-sm btn-square ${dockOpen ? 'text-primary' : ''}`}
        title={dockOpen ? 'Hide dock' : 'Show dock'}
        onClick={onToggleDock}
      >
        <Icon name="panel" size={17} />
      </button>
      <button className="btn btn-ghost btn-sm btn-square" title="Toggle theme" onClick={onToggleTheme}>
        <Icon name={theme === 'dark' ? 'sun' : 'moon'} size={17} />
      </button>
    </header>
  )
}
