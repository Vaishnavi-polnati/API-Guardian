import { diffArrays } from 'diff'

export const MAX_LINES = 20000
const CONTEXT = 3
// the diff is synchronous, so the budget bounds how long the page can be blocked in the worst case
const BUDGET_MS = 2000

export type Cell = { n: number; text: string } | null
export type Row = { kind: 'same' | 'change'; left: Cell; right: Cell }
export type Item = { type: 'row'; row: Row } | { type: 'fold'; id: number; rows: Row[] }

export type DiffResult =
  | { ok: true; rows: Row[]; identical: boolean; exact: boolean }
  | { ok: false; reason: 'too-large' | 'too-slow'; lines: number }

/** CRLF and CR become LF so a line-ending change alone is no difference; one trailing newline is not a line. */
export function toLines(text: string): string[] {
  if (text === '') return []
  const lines = text.replace(/\r\n?/g, '\n').split('\n')
  if (lines[lines.length - 1] === '') lines.pop()
  return lines
}

type Op = { t: '=' | '-' | '+'; v: string }

/** Myers on one gap (common head and tail matched directly). False when the time budget ran out. */
function myers(x: string[], y: string[], deadline: number, ops: Op[]): boolean {
  let head = 0
  while (head < x.length && head < y.length && x[head] === y[head]) head++
  let tail = 0
  while (tail < x.length - head && tail < y.length - head && x[x.length - 1 - tail] === y[y.length - 1 - tail]) tail++
  for (let i = 0; i < head; i++) ops.push({ t: '=', v: x[i] })
  const mx = x.slice(head, x.length - tail)
  const my = y.slice(head, y.length - tail)
  const inY = new Set(my)
  if (!mx.some((l) => inY.has(l))) {
    // nothing in common (also covers an empty side): all removed, then all added, no search needed
    for (const v of mx) ops.push({ t: '-', v })
    for (const v of my) ops.push({ t: '+', v })
  } else {
    const left = deadline - Date.now()
    const parts = left > 0 ? diffArrays(mx, my, { timeout: left }) : undefined
    if (!parts) return false
    for (const p of parts) for (const v of p.value) ops.push({ t: p.added ? '+' : p.removed ? '-' : '=', v })
  }
  for (let i = x.length - tail; i < x.length; i++) ops.push({ t: '=', v: x[i] })
  return true
}

/**
 * Patience-style anchors first (lines that occur once on each side, longest increasing run), then Myers on the
 * gaps: a spec with edits spread over 20,000 lines is many small diffs, not one expensive one.
 */
function diffOps(x: string[], y: string[], deadline: number): Op[] | null {
  const countX = new Map<string, number>()
  const countY = new Map<string, number>()
  x.forEach((l) => countX.set(l, (countX.get(l) ?? 0) + 1))
  y.forEach((l) => countY.set(l, (countY.get(l) ?? 0) + 1))
  const posY = new Map<string, number>()
  y.forEach((l, j) => { if (countY.get(l) === 1) posY.set(l, j) })
  const cand: [number, number][] = []
  x.forEach((l, i) => { if (countX.get(l) === 1 && posY.has(l)) cand.push([i, posY.get(l)!]) })
  // longest increasing subsequence on the y positions
  const tails: number[] = []
  const prev: number[] = new Array(cand.length).fill(-1)
  cand.forEach(([, j], k) => {
    let lo = 0
    let hi = tails.length
    while (lo < hi) { const mid = (lo + hi) >> 1; if (cand[tails[mid]][1] < j) lo = mid + 1; else hi = mid }
    if (lo > 0) prev[k] = tails[lo - 1]
    tails[lo] = k
  })
  const anchors: [number, number][] = []
  for (let k = tails.length ? tails[tails.length - 1] : -1; k >= 0; k = prev[k]) anchors.push(cand[k])
  anchors.reverse()
  const ops: Op[] = []
  let px = 0
  let py = 0
  for (const [i, j] of anchors) {
    if (!myers(x.slice(px, i), y.slice(py, j), deadline, ops)) return null
    ops.push({ t: '=', v: x[i] })
    px = i + 1
    py = j + 1
  }
  return myers(x.slice(px), y.slice(py), deadline, ops) ? ops : null
}

export function computeDiff(a: string, b: string): DiffResult {
  const x = toLines(a)
  const y = toLines(b)
  const biggest = Math.max(x.length, y.length)
  if (biggest > MAX_LINES) return { ok: false, reason: 'too-large', lines: biggest }
  const ops = diffOps(x, y, Date.now() + BUDGET_MS)
  if (!ops) return { ok: false, reason: 'too-slow', lines: biggest }
  const rows: Row[] = []
  let ln = 0
  let rn = 0
  for (let i = 0; i < ops.length;) {
    if (ops[i].t === '=') { rows.push({ kind: 'same', left: { n: ++ln, text: ops[i].v }, right: { n: ++rn, text: ops[i].v } }); i++; continue }
    const dels: string[] = []
    const adds: string[] = []
    for (; i < ops.length && ops[i].t !== '='; i++) (ops[i].t === '-' ? dels : adds).push(ops[i].v)
    for (let k = 0; k < Math.max(dels.length, adds.length); k++) {
      rows.push({
        kind: 'change',
        left: k < dels.length ? { n: ++ln, text: dels[k] } : null,
        right: k < adds.length ? { n: ++rn, text: adds[k] } : null,
      })
    }
  }
  return { ok: true, rows, identical: !rows.some((r) => r.kind === 'change'), exact: a === b }
}

/** Unchanged runs longer than 2 x context + 1 fold away, keeping CONTEXT lines next to a change. */
export function fold(rows: Row[], expanded: ReadonlySet<number>): Item[] {
  const out: Item[] = []
  let i = 0
  while (i < rows.length) {
    if (rows[i].kind === 'change') { out.push({ type: 'row', row: rows[i++] }); continue }
    let j = i
    while (j < rows.length && rows[j].kind === 'same') j++
    const keepStart = i === 0 ? 0 : CONTEXT
    const keepEnd = j === rows.length ? 0 : CONTEXT
    const hidden = j - i - keepStart - keepEnd
    if (hidden < 2 || expanded.has(i)) {
      for (let k = i; k < j; k++) out.push({ type: 'row', row: rows[k] })
    } else {
      for (let k = i; k < i + keepStart; k++) out.push({ type: 'row', row: rows[k] })
      out.push({ type: 'fold', id: i, rows: rows.slice(i + keepStart, j - keepEnd) })
      for (let k = j - keepEnd; k < j; k++) out.push({ type: 'row', row: rows[k] })
    }
    i = j
  }
  return out
}
