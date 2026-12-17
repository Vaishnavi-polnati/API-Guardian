import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { listSpecs } from '../api'
import { formatDate, githubUrl } from '../format'
import { Empty, ErrorBox, Loading } from '../components/Status'
import { useProject } from './ProjectLayout'
import s from '../components/common.module.css'

const SHA = /^[0-9a-f]{7,64}$/i

export function SpecHistory() {
  const project = useProject()
  const q = useQuery({ queryKey: ['specs', project.id], queryFn: () => listSpecs(project.id) })
  const [base, setBase] = useState<string>('')
  const [head, setHead] = useState<string>('')
  if (q.isPending) return <Loading what="spec versions" />
  if (q.isError) return <ErrorBox error={q.error} />
  const specs = q.data
  if (specs.length === 0) return <Empty>No spec versions yet. Upload one with the CLI, the API or the GitHub integration.</Empty>
  // newest first from the server: default compares the previous version with the latest
  const b = base || String(specs[1]?.id ?? specs[0].id)
  const h = head || String(specs[0].id)
  const repo = githubUrl(project.repoFullName)
  const label = (x: (typeof specs)[number]) => `#${x.id} ${x.versionLabel ?? '(no version)'} - ${x.specHash.slice(0, 8)}`
  return (
    <section aria-labelledby="specs-h">
      <h2 id="specs-h">Spec versions</h2>
      <form onSubmit={(e) => e.preventDefault()} className={s.form}>
        <label>Base
          <select value={b} onChange={(e) => setBase(e.target.value)}>{specs.map((x) => <option key={x.id} value={x.id}>{label(x)}</option>)}</select>
        </label>
        <label>Head
          <select value={h} onChange={(e) => setHead(e.target.value)}>{specs.map((x) => <option key={x.id} value={x.id}>{label(x)}</option>)}</select>
        </label>
        <div><Link to={`../diff?base=${b}&head=${h}`}>Compare selected versions</Link></div>
      </form>
      <table className={s.table}>
        <caption>Newest first, latest 100</caption>
        <thead>
          <tr><th scope="col">Version</th><th scope="col">Hash</th><th scope="col">Branch</th><th scope="col">Commit</th><th scope="col">Created</th></tr>
        </thead>
        <tbody>
          {specs.map((x) => (
            <tr key={x.id}>
              <th scope="row">{x.versionLabel ?? '-'} <small>(#{x.id})</small></th>
              <td><code title={x.specHash}>{x.specHash.slice(0, 8)}</code></td>
              <td>{x.branch ?? '-'}</td>
              <td>
                {!x.gitSha ? '-' : repo && SHA.test(x.gitSha)
                  ? <a href={`${repo}/commit/${x.gitSha}`} target="_blank" rel="noopener noreferrer"><code>{x.gitSha.slice(0, 7)}</code></a>
                  : <code>{x.gitSha.slice(0, 7)}</code>}
              </td>
              <td><time dateTime={x.createdAt} title={x.createdAt}>{formatDate(x.createdAt)}</time></td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  )
}
