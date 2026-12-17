import { useState } from 'react'
import type { MatrixResponse } from '../api'
import { Empty } from './Status'
import s from './common.module.css'

export const MATRIX_COLUMNS = 100
export const MATRIX_MAX_COLUMNS = 500

/** Consumers are rows, endpoints are columns. Every name and path is untrusted text. */
export function ConsumerMatrix({ matrix }: { matrix: MatrixResponse }) {
  const [all, setAll] = useState(false)
  if (matrix.endpoints.length === 0 || matrix.consumers.length === 0) return <Empty>No usages registered yet, so there is nothing to show.</Empty>
  // 200 consumers x 5,000 endpoints would be a million cells: render the first columns, on request up to a limit
  const total = matrix.endpoints.length
  const endpoints = all ? matrix.endpoints : matrix.endpoints.slice(0, MATRIX_COLUMNS)
  return (
    <>
    {total > MATRIX_COLUMNS && (
      <p role="status">
        Showing the first {endpoints.length} of {total} endpoints.{' '}
        {all ? <button type="button" onClick={() => setAll(false)}>Show fewer</button> : (
          <button type="button" disabled={total > MATRIX_MAX_COLUMNS} onClick={() => setAll(true)}>Show all</button>
        )}
        {total > MATRIX_MAX_COLUMNS && ` Too many endpoints to render (more than ${MATRIX_MAX_COLUMNS}); use the API for the full matrix.`}
      </p>
    )}
    <div className={s.scroll} role="region" aria-label="Consumer matrix" tabIndex={0}>
      <table className={s.matrix}>
        <caption>Which consumer uses which endpoint</caption>
        <thead>
          <tr>
            <th scope="col">Consumer</th>
            {endpoints.map((e) => <th key={`${e.method} ${e.path}`} scope="col">{e.method} {e.path}</th>)}
          </tr>
        </thead>
        <tbody>
          {matrix.consumers.map((c) => (
            <tr key={c.id}>
              <th scope="row">{c.name}</th>
              {endpoints.map((e) => {
                const uses = e.consumers.filter((u) => u.name === c.name)
                const text = uses.map((u) => `${u.direction ?? 'whole endpoint'}${u.fields.length ? `: ${u.fields.join(', ')}` : ''}`).join('; ')
                return <td key={`${e.method} ${e.path}`} title={text || undefined}>{uses.length ? uses.map((u, i) => (
                  <div key={i}><strong>{u.direction ?? 'Whole endpoint'}</strong>{u.fields.length > 0 && <>: {u.fields.join(', ')}</>}</div>
                )) : <span title="not used">none</span>}</td>
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
    </>
  )
}
