import type { Change } from '../api'
import { SeverityBadge } from './SeverityBadge'
import s from './common.module.css'

export function ChangeCard({ change }: { change: Change }) {
  const where = [change.location, change.fieldPath].filter(Boolean).join(' / ')
  return (
    <li className={s.card}>
      <SeverityBadge severity={change.severity} /> <code>{change.type}</code>
      {where && <div className={s.where}>Location: {where}</div>}
      <p>{change.message}</p>
      {(change.oldValue !== null || change.newValue !== null) && (
        <div>
          Old: <code>{change.oldValue ?? '-'}</code> New: <code>{change.newValue ?? '-'}</code>
        </div>
      )}
    </li>
  )
}
