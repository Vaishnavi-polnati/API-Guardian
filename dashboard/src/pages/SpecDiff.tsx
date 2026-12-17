import { parseId } from '../format'
import { useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { getRun, getSpec } from '../api'
import { ChangeList } from '../components/ChangeList'
import { SpecDiffViewer } from '../components/SpecDiffViewer'
import { ErrorBox, Loading } from '../components/Status'
import { NotFound } from './NotFound'
import { useProjectId } from './ProjectLayout'

export function SpecDiff() {
  const projectId = useProjectId()
  const [params] = useSearchParams()
  const base = parseId(params.get('base'))
  const head = parseId(params.get('head'))
  const runParam = params.get('run')
  const runId = parseId(runParam)
  const valid = Number.isInteger(base) && Number.isInteger(head) && (runParam === null || Number.isInteger(runId))
  const b = useQuery({ queryKey: ['spec', projectId, base], queryFn: () => getSpec(projectId, base), enabled: valid })
  const h = useQuery({ queryKey: ['spec', projectId, head], queryFn: () => getSpec(projectId, head), enabled: valid })
  const run = useQuery({ queryKey: ['run', runId], queryFn: () => getRun(runId), enabled: valid && runParam !== null })
  if (!valid) return <NotFound as="h2" />
  return (
    <>
      <h2>Spec diff: #{base} to #{head}</h2>
      {(b.isPending || h.isPending) && !b.isError && !h.isError && <Loading what="specs" />}
      {b.isError && <ErrorBox error={b.error} />}
      {h.isError && <ErrorBox error={h.error} />}
      {b.data && h.data && <SpecDiffViewer key={`${base}-${head}`} base={b.data.content ?? ''} head={h.data.content ?? ''} />}
      {run.isError && <ErrorBox error={run.error} />}
      {run.data && <ChangeList changes={run.data.changes ?? []} />}
    </>
  )
}
