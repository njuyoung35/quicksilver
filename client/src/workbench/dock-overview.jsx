import React from 'react'

function StatCard ({ label, value, detail }) {
  return (
    <div className="rounded-box border border-base-300 bg-base-100 px-3.5 py-3 text-left">

      <div className="text-[11px] uppercase tracking-wider text-base-content/50">{label}</div>
      <div className="mt-0.5 text-2xl font-semibold leading-tight">{value}</div>
      {detail && <div className="mt-0.5 text-xs text-base-content/50">{detail}</div>}
    </div>
  )
}

/** Dock → Overview: the space at a glance. */
export function OverviewTab ({ context }) {
  const { overview, space } = context
  if (!overview) return <p className="text-sm text-base-content/40">Loading overview…</p>
  const tasks = overview.tasks ?? { open: 0, done: 0 }
  const tags = overview.tags ?? []

  return (
    <div className="flex flex-col gap-3">
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
        <StatCard label="Pages" value={overview.pages ?? 0} detail={`space ${space}`} />
        <StatCard label="Tasks" value={tasks.open + tasks.done} detail={`${tasks.open} open · ${tasks.done} done`} />
        <StatCard label="Links" value={overview.links ?? 0} detail="wiki links" />
        <StatCard label="Tags" value={tags.length} detail="in use" />
      </div>
      {tags.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          {tags.map((entry) => (
            <span key={entry.tag} className="badge badge-ghost badge-sm">
              #{entry.tag} <b className="ml-1 opacity-60">{entry.count}</b>
            </span>
          ))}
        </div>
      )}
    </div>
  )
}
