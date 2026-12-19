import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { listRuns } from '../api'
import { formatDate } from '../format'
import { ResultBadge } from '../components/ResultBadge'
import { Empty, ErrorBox, Loading } from '../components/Status'
import { RunTrendChart } from '../components/RunTrendChart'
import { useProjectId } from './ProjectLayout'
import s from '../components/common.module.css'

export function ProjectOverview() {
  const id = useProjectId()
  const runs = useQuery({ queryKey: ['runs', id], queryFn: () => listRuns(id) })
  if (runs.isPending) return <Loading what="runs" />
  if (runs.isError) return <ErrorBox error={runs.error} />
  if (runs.data.length === 0) return <Empty>No analysis runs yet.</Empty>
  const last = runs.data[0]
  return (
    <>
      <dl className={s.readout} aria-label="Latest run">
        <div><dt>Latest verdict</dt><dd><ResultBadge passed={last.passed} /></dd></div>
        <div><dt>Breaking now</dt><dd className={last.summary.breaking ? s.red : undefined}>{last.summary.breaking}</dd></div>
        <div><dt>Risky now</dt><dd className={last.summary.risky ? s.amber : undefined}>{last.summary.risky}</dd></div>
        <div><dt>Version bump</dt><dd>{last.suggestedBump ?? '-'}</dd></div>
      </dl>
      <RunTrendChart runs={runs.data} />
      <section aria-labelledby="runs-h">
        <h2 id="runs-h">Recent runs (latest 100)</h2>
        <table>
          <thead>
            <tr>
              <th scope="col">Run</th><th scope="col">PR</th><th scope="col">Result</th><th scope="col">Breaking</th>
              <th scope="col">Risky</th><th scope="col">Safe</th><th scope="col">Suggested bump</th><th scope="col">Date</th>
            </tr>
          </thead>
          <tbody>
            {runs.data.map((r) => (
              <tr key={r.runId}>
                <th scope="row"><Link to={`runs/${r.runId}`}>#{r.runId}</Link></th>
                <td>{r.prNumber ?? '-'}</td>
                <td><ResultBadge passed={r.passed} /></td>
                <td>{r.summary.breaking}</td><td>{r.summary.risky}</td><td>{r.summary.safe}</td>
                <td>{r.suggestedBump ?? '-'}</td>
                <td><time dateTime={r.createdAt} title={r.createdAt}>{formatDate(r.createdAt)}</time></td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </>
  )
}
