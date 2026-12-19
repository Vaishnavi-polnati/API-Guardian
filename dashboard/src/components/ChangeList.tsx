import { useState } from 'react'
import type { Change, Severity } from '../api'
import { ChangeCard } from './ChangeCard'
import { Empty } from './Status'
import { methodPath } from '../format'
import s from './common.module.css'

const ORDER: Severity[] = ['BREAKING', 'RISKY', 'SAFE']

function byEndpoint(items: Change[]) {
  const groups = new Map<string, Change[]>()
  for (const c of items) {
    const key = methodPath(c.method, c.path)
    groups.set(key, [...(groups.get(key) ?? []), c])
  }
  return groups
}

export function ChangeList({ changes }: { changes: Change[] }) {
  const [filter, setFilter] = useState<Severity | 'ALL'>('ALL')
  if (changes.length === 0) return <Empty>No changes detected.</Empty>
  return (
    <section aria-labelledby="changes-h">
      <h2 id="changes-h">Changes</h2>
      <fieldset className={s.chips}>
        <legend>Severity</legend>
        {(['ALL', ...ORDER] as const).map((v) => (
          <label key={v}>
            <input type="radio" name="severity" className="sr-only" checked={filter === v} onChange={() => setFilter(v)} />
            {v === 'ALL' ? 'All' : v} {v === 'ALL' ? changes.length : changes.filter((c) => c.severity === v).length}
          </label>
        ))}
      </fieldset>
      {!changes.some((c) => filter === 'ALL' || c.severity === filter) && <Empty>No changes with this severity</Empty>}
      {ORDER.filter((v) => filter === 'ALL' || filter === v).map((v) => {
        const items = changes.filter((c) => c.severity === v)
        if (items.length === 0) return null
        return (
          <section key={v} aria-label={`${v} changes`}>
            <h3>{v} ({items.length})</h3>
            {[...byEndpoint(items)].map(([endpoint, group]) => (
              <div key={endpoint}>
                <h4>{endpoint}</h4>
                <ul className={s.changes}>
                  {group.map((c, i) => <ChangeCard key={i} change={c} />)}
                </ul>
              </div>
            ))}
          </section>
        )
      })}
    </section>
  )
}
