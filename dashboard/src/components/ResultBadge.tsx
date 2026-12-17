import { runResult } from '../format'
import s from './common.module.css'

/** Pass/fail of a run: text plus colour, null/undefined is Unknown. Not a severity. */
export function ResultBadge({ passed }: { passed: boolean | null | undefined }) {
  const label = runResult(passed ?? null)
  return <span className={`${s.badge} ${s[label]}`}>{label}</span>
}
