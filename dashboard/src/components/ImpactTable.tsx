import type { Change, ConsumerResponse } from '../api'
import { methodPath } from '../format'
import { Empty } from './Status'

/** Consumers named on changes; the owner email comes from the registry and is plain text. */
export function ImpactTable({ changes, consumers }: { changes: Change[]; consumers: ConsumerResponse[] }) {
  const counts = new Map<string, { breaking: number; endpoints: Set<string> }>()
  for (const c of changes) {
    for (const name of c.affectedConsumers ?? []) {
      const e = counts.get(name) ?? { breaking: 0, endpoints: new Set<string>() }
      if (c.severity === 'BREAKING') e.breaking++
      e.endpoints.add(methodPath(c.method, c.path))
      counts.set(name, e)
    }
  }
  const owner = (n: string) => consumers.find((c) => c.name === n)?.ownerEmail ?? '-'
  return (
    <section aria-labelledby="impact-h">
      <h2 id="impact-h">Impact by consumer</h2>
      {counts.size === 0 ? (
        <Empty>No registered consumer is affected.</Empty>
      ) : (
        <table>
          <caption className="visually-hidden">Consumers affected by this run</caption>
          <thead>
            <tr>
              <th scope="col">Consumer</th><th scope="col">Owner</th>
              <th scope="col">Affected changes</th><th scope="col">Breaking</th><th scope="col">Endpoints</th>
            </tr>
          </thead>
          <tbody>
            {[...counts].map(([name, e]) => (
              <tr key={name}>
                <th scope="row">{name}</th>
                <td>{owner(name)}</td>
                <td>{changes.filter((c) => c.affectedConsumers?.includes(name)).length}</td>
                <td>{e.breaking}</td>
                <td>{e.endpoints.size}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  )
}
