import React from 'react'

const formatTime = (value) => {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString('ko-KR')
}

/** Dock → Data: current page metadata and save state. */
export function DataTab ({ context }) {
  const { pagePath, pageMeta, space, savedAt, dirty, text } = context
  if (!pagePath) return <p className="text-sm text-base-content/40">No page open.</p>
  const frontmatter = pageMeta?.frontmatter ?? {}
  const entries = Object.entries(frontmatter)

  return (
    <div className="flex flex-col gap-3 text-sm">
      <dl className="grid grid-cols-[100px_1fr] gap-x-3 gap-y-1.5">
        <dt className="text-base-content/50">space</dt>
        <dd className="font-mono text-xs">{space}</dd>
        <dt className="text-base-content/50">page</dt>
        <dd className="font-mono text-xs">{pagePath}</dd>
        <dt className="text-base-content/50">state</dt>
        <dd>{dirty ? <span className="text-warning">unsaved changes</span> : <span className="text-success">saved</span>}</dd>
        <dt className="text-base-content/50">last saved</dt>
        <dd className="font-mono text-xs">{formatTime(savedAt)}</dd>
        <dt className="text-base-content/50">bytes</dt>
        <dd className="font-mono text-xs">{new TextEncoder().encode(text ?? '').length}</dd>
      </dl>
      <div>
        <div className="mb-1 text-[11px] uppercase tracking-wider text-base-content/50">frontmatter</div>
        {entries.length === 0 ? (
          <p className="text-xs text-base-content/40">none</p>
        ) : (
          <dl className="grid grid-cols-[100px_1fr] gap-x-3 gap-y-1">
            {entries.map(([key, value]) => (
              <React.Fragment key={key}>
                <dt className="font-mono text-xs text-base-content/50">{key}</dt>
                <dd className="font-mono text-xs">{String(value)}</dd>
              </React.Fragment>
            ))}
          </dl>
        )}
      </div>
    </div>
  )
}
