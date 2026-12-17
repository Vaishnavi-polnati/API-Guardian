import { useState } from 'react'
import type { Change, Severity } from '../api'
import { ChangeCard } from './ChangeCard'
import { Empty } from './Status'

const ORDER: Severity[] = ['BREAKING', 'RISKY', 'SAFE']

export function ChangeList({ changes }: { changes: Change[] }) {
  const [filter, setFilter] = useState<Severity | 'ALL'>('ALL')
  if (changes.length === 0) return <Empty>No changes detected.</Empty>
  return (
    <section aria-labelledby="changes-h">
      <h2 id="changes-h">Changes</h2>
      <label>
        Severity{' '}
        <select value={filter} onChange={(e) => setFilter(e.target.value as Severity | 'ALL')}>
          <option value="ALL">All</option>
          {ORDER.map((v) => <option key={v} value={v}>{v}</option>)}
        </select>
      </label>
      {!changes.some((c) => filter === 'ALL' || c.severity === filter) && <Empty>No changes with this severity</Empty>}
      {ORDER.filter((v) => filter === 'ALL' || filter === v).map((v) => {
        const items = changes.filter((c) => c.severity === v)
        if (items.length === 0) return null
        return (
          <section key={v} aria-label={`${v} changes`}>
            <h3>{v} ({items.length})</h3>
            <ul style={{ padding: 0, listStyle: 'none', display: 'grid', gap: 8 }}>
              {items.map((c, i) => <ChangeCard key={i} change={c} />)}
            </ul>
          </section>
        )
      })}
    </section>
  )
}
