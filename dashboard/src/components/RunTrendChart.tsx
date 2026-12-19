import { Bar, CartesianGrid, ComposedChart, Line, ResponsiveContainer, XAxis, YAxis, Tooltip, Legend } from 'recharts'
import type { AnalysisResponse } from '../api'
import { formatDate, runResult } from '../format'
import s2 from './common.module.css'

/** Oldest to newest. Passed/failed as 1/0 bars, breaking count as a line. */
export function RunTrendChart({ runs, width }: { runs: AnalysisResponse[]; width?: number }) {
  const data = [...runs].reverse().map((r) => ({
    run: `#${r.runId}`,
    passed: r.passed === true ? 1 : 0,
    failed: r.passed === false ? 1 : 0,
    breaking: r.summary.breaking,
  }))
  const passed = runs.filter((r) => r.passed === true).length
  const failed = runs.filter((r) => r.passed === false).length
  const chart = (size?: { width: number; height: number }) => (
    <ComposedChart {...size} data={data}>
          <CartesianGrid stroke="var(--line)" vertical={false} />
          <XAxis dataKey="run" tick={{ fill: 'var(--muted)', fontSize: 12 }} stroke="var(--line)" />
          <YAxis allowDecimals={false} tick={{ fill: 'var(--muted)', fontSize: 12 }} stroke="var(--line)" />
          <Tooltip contentStyle={{ background: 'var(--s3)', border: '1px solid var(--line)', borderRadius: 8 }} cursor={{ fill: 'var(--s2)' }} />
          <Legend />
          <Bar dataKey="passed" stackId="r" fill="var(--green)" maxBarSize={36} isAnimationActive={false} />
          <Bar dataKey="failed" stackId="r" fill="var(--red)" maxBarSize={36} isAnimationActive={false} />
          <Line dataKey="breaking" stroke="var(--accent)" strokeWidth={2} isAnimationActive={false} />
        </ComposedChart>
  )
  return (
    <section aria-labelledby="trend-h">
      <h2 id="trend-h">Trend</h2>
      <p>
        {runs.length} runs shown: {passed} passed, {failed} failed. Latest run breaking changes:{' '}
        {runs[0]?.summary.breaking ?? 0}.
      </p>
      <div className={s2.panel} role="img" aria-label="Chart of passed and failed runs and breaking changes per run, oldest to newest">
        {width === undefined && typeof ResizeObserver !== 'undefined' ? (
          <ResponsiveContainer width="100%" height={260}>{chart()}</ResponsiveContainer>
        ) : chart({ width: width ?? 640, height: 260 })}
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
