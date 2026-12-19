import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { errorMessage, fetchReport, getRun, listConsumers } from '../api'
import { formatDate, parseId } from '../format'
import { ResultBadge } from '../components/ResultBadge'
import { NotFound } from './NotFound'
import { ErrorBox, Loading } from '../components/Status'
import { ChangeList } from '../components/ChangeList'
import { ImpactTable } from '../components/ImpactTable'
import { useProjectId } from './ProjectLayout'
import s from '../components/common.module.css'

export function RunDetails() {
  const projectId = useProjectId()
  const runId = parseId(useParams().runId)
  const run = useQuery({ queryKey: ['run', runId], queryFn: () => getRun(runId), enabled: Number.isInteger(runId) })
  const consumers = useQuery({ queryKey: ['consumers', projectId], queryFn: () => listConsumers(projectId) })
  const [dlError, setDlError] = useState<string | null>(null)

  const download = async (format: 'markdown' | 'json') => {
    setDlError(null)
    try {
      const text = await fetchReport(runId, format)
      const url = URL.createObjectURL(new Blob([text], { type: format === 'json' ? 'application/json' : 'text/markdown' }))
      const a = document.createElement('a')
      a.href = url
      a.download = `run-${runId}.${format === 'json' ? 'json' : 'md'}`
      document.body.appendChild(a)
      a.click()
      a.remove()
      setTimeout(() => URL.revokeObjectURL(url), 0)
    } catch (e) {
      setDlError(errorMessage(e))
    }
  }

  if (!Number.isInteger(runId)) return <NotFound as="h2" />
  if (run.isPending) return <Loading what="run" />
  if (run.isError) return <ErrorBox error={run.error} />
  const r = run.data
  const textOnly = (r.changes ?? []).filter((c) => c.severity === 'SAFE' && c.type === 'DOC_CHANGED').length
  return (
    <>
      <section aria-labelledby="sum-h">
        <h2 id="sum-h">Run #{r.runId}</h2>
        <dl className={s.readout}>
          <div><dt>Result</dt><dd><ResultBadge passed={r.passed} /><small>status {r.status}</small></dd></div>
          <div><dt>Suggested bump</dt><dd>{r.suggestedBump ?? '-'}{r.suggestedVersion ? ` (${r.suggestedVersion})` : ''}</dd></div>
          <div><dt>Breaking / risky / safe</dt><dd>{r.summary.breaking} / {r.summary.risky} / {r.summary.safe}{textOnly > 0 && <small>plus {textOnly} text-only edits</small>}</dd></div>
          <div><dt>Pull request</dt><dd>{r.prNumber ?? '-'}</dd></div>
          <div><dt>Created</dt><dd><time dateTime={r.createdAt} title={r.createdAt}>{formatDate(r.createdAt)}</time></dd></div>
        </dl>
        {r.warnings.length > 0 && (
          <div role="region" aria-label="Warnings" className={s.panel}><h3>Warnings</h3><ul>{r.warnings.map((w, i) => <li key={i}>{w}</li>)}</ul></div>
        )}
        <p>
          {r.baseSpecId != null && r.headSpecId != null && (
            <><Link to={`../diff?base=${r.baseSpecId}&head=${r.headSpecId}&run=${r.runId}`}>View spec diff</Link>{' '}</>
          )}
          <button type="button" onClick={() => download('markdown')}>Download report (markdown)</button>{' '}
          <button type="button" onClick={() => download('json')}>Download report (json)</button>
        </p>
        {dlError && <p role="alert">{dlError}</p>}
      </section>
      <ChangeList changes={r.changes ?? []} />
      <ImpactTable changes={r.changes ?? []} consumers={consumers.data ?? []} />
    </>
  )
}
