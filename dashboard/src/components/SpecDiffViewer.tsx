import { useMemo, useState } from 'react'
import { computeDiff, fold, MAX_LINES, type Cell, type Row } from '../lib/lineDiff'
import { Empty } from './Status'
import s from './common.module.css'

const PAGE = 1000

function Side({ cell, mark }: { cell: Cell; mark: '+' | '-' | ' ' }) {
  const cls = cell && mark === '+' ? s.add : cell && mark === '-' ? s.del : undefined
  return (
    <>
      <td className={`${s.ln} ${cls ?? ''}`}>{cell?.n}</td>
      <td className={`${s.mk} ${cls ?? ''}`}>{cell && mark !== ' ' ? <><span aria-hidden="true">{mark}</span><span className="sr-only">{mark === '+' ? 'added' : 'removed'}</span></> : null}</td>
      <td className={`${s.code} ${cls ?? ''}`}>{cell?.text}</td>
    </>
  )
}

const Cols = () => <><col className={s.cLn} /><col className={s.cMk} /><col /></>

const RowView = ({ row }: { row: Row }) => (
  <tr>
    <Side cell={row.left} mark={row.kind === 'same' ? ' ' : '-'} />
    <Side cell={row.right} mark={row.kind === 'same' ? ' ' : '+'} />
  </tr>
)

/** Both texts are untrusted: they only ever reach the page as text nodes. The diff runs here, on mount of this component. */
export function SpecDiffViewer({ base, head }: { base: string; head: string }) {
  const result = useMemo(() => computeDiff(base, head), [base, head])
  const [expanded, setExpanded] = useState<ReadonlySet<number>>(new Set())
  const [shown, setShown] = useState(PAGE)
  const items = useMemo(() => (result.ok ? fold(result.rows, expanded) : []), [result, expanded])

  if (!result.ok) {
    return (
      <p role="alert" className={s.error}>
        {result.reason === 'too-large'
          ? `Spec too large to compare in the browser (${result.lines.toLocaleString()} lines; the limit is ${MAX_LINES.toLocaleString()} per side).`
          : 'These specs differ too much to compare in the browser. Download both versions and compare them locally.'}
      </p>
    )
  }
  if (result.identical) return <Empty>{result.exact ? 'The two versions have identical content.' : 'The two versions have identical content (ignoring line endings).'}</Empty>
  const visible = items.slice(0, shown)
  return (
    <div className={s.diffWrap} role="region" aria-label="Spec diff" tabIndex={0}>
      <table className={s.diff}>
        <caption className="sr-only">Line diff, base on the left, head on the right</caption>
        <colgroup>
          {[0, 1].map((i) => <Cols key={i} />)}
        </colgroup>
        <thead>
          <tr><th scope="col" colSpan={3}>Base</th><th scope="col" colSpan={3}>Head</th></tr>
        </thead>
        <tbody>
          {visible.map((it) =>
            it.type === 'row' ? <RowView key={`r${it.row.left?.n ?? 'x'}-${it.row.right?.n ?? 'x'}`} row={it.row} /> : (
              <tr key={`f${it.id}`}>
                <td colSpan={6} className={s.fold}>
                  <button type="button" onClick={() => setExpanded(new Set(expanded).add(it.id))}>
                    {it.rows.length.toLocaleString()} unchanged lines (show)
                  </button>
                </td>
              </tr>
            ))}
        </tbody>
      </table>
      {items.length > shown && (
        <p><button type="button" onClick={() => setShown(shown + PAGE)}>Show {Math.min(PAGE, items.length - shown)} more rows ({(items.length - shown).toLocaleString()} left)</button></p>
      )}
    </div>
  )
}
