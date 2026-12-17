import { Bar, CartesianGrid, ComposedChart, Line, XAxis, YAxis, Tooltip, Legend } from 'recharts'
import type { AnalysisResponse } from '../api'
import { formatDate, runResult } from '../format'

// shortcut: fixed chart width instead of ResponsiveContainer, upgrade if narrow screens matter
/** Oldest to newest. Passed/failed as 1/0 bars, breaking count as a line. */
export function RunTrendChart({ runs, width = 640 }: { runs: AnalysisResponse[]; width?: number }) {
  const data = [...runs].reverse().map((r) => ({
    run: `#${r.runId}`,
    passed: r.passed === true ? 1 : 0,
    failed: r.passed === false ? 1 : 0,
    breaking: r.summary.breaking,
  }))
  const passed = runs.filter((r) => r.passed === true).length
  const failed = runs.filter((r) => r.passed === false).length
  return (
    <section aria-labelledby="trend-h">
      <h2 id="trend-h">Trend</h2>
      <p>
        {runs.length} runs shown: {passed} passed, {failed} failed. Latest run breaking changes:{' '}
        {runs[0]?.summary.breaking ?? 0}.
      </p>
      <div role="img" aria-label="Chart of passed and failed runs and breaking changes per run, oldest to newest">
        <ComposedChart width={width} height={220} data={data}>
          <CartesianGrid strokeDasharray="3 3" />
          <XAxis dataKey="run" />
          <YAxis allowDecimals={false} />
          <Tooltip />
          <Legend />
          <Bar dataKey="passed" stackId="r" fill="#166534" isAnimationActive={false} />
          <Bar dataKey="failed" stackId="r" fill="#991b1b" isAnimationActive={false} />
          <Line dataKey="breaking" stroke="#1d4ed8" isAnimationActive={false} />
        </ComposedChart>
      </div>
      <details>
        <summary>Data table</summary>
        <table>
          <caption className="visually-hidden">Run results over time</caption>
          <thead>
            <tr><th scope="col">Run</th><th scope="col">Date</th><th scope="col">Result</th><th scope="col">Breaking</th></tr>
          </thead>
          <tbody>
            {[...runs].reverse().map((r) => (
              <tr key={r.runId}>
                <th scope="row">#{r.runId}</th>
                <td><time dateTime={r.createdAt} title={r.createdAt}>{formatDate(r.createdAt)}</time></td>
                <td>{runResult(r.passed)}</td>
                <td>{r.summary.breaking}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </details>
    </section>
  )
}
