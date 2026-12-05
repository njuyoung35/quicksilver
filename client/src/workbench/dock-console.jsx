import React from 'react'

/** Dock → Console: client-side activity log. */
export function ConsoleTab ({ context }) {
  const { logs } = context
  if (logs.length === 0) return <p className="text-sm text-base-content/40">No activity yet.</p>
  return (
    <ul className="font-mono text-xs leading-relaxed">
      {logs.map((entry) => (
        <li key={entry.id} className="flex gap-2 border-b border-base-200/50 py-0.5 last:border-0">
          <span className="shrink-0 text-base-content/40">{entry.at}</span>
          <span className={entry.level === 'error' ? 'text-error' : 'text-base-content/80'}>{entry.message}</span>
        </li>
      ))}
    </ul>
  )
}
