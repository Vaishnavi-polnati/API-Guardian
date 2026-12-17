import type { Severity } from '../api'
import s from './common.module.css'

/** Text plus colour, never colour alone. */
export function SeverityBadge({ severity }: { severity: Severity }) {
  return <span className={`${s.badge} ${s[severity]}`}>{severity}</span>
}
