import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { render } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SpecDiffViewer } from '../components/SpecDiffViewer'
import { computeDiff, fold, MAX_LINES, toLines } from '../lib/lineDiff'

const lines = (n: number, f: (i: number) => string = (i) => `line ${i}`) => Array.from({ length: n }, (_, i) => f(i)).join('\n')

describe('computeDiff', () => {
  it('marks added, removed and unchanged lines with numbers', () => {
    const r = computeDiff('a\nb\nc\n', 'a\nB\nc\nd\n')
    if (!r.ok) throw new Error('not ok')
    expect(r.rows.map((x) => [x.kind, x.left?.text ?? null, x.right?.text ?? null])).toEqual([
      ['same', 'a', 'a'], ['change', 'b', 'B'], ['same', 'c', 'c'], ['change', null, 'd'],
    ])
    expect(r.rows[3].right?.n).toBe(4)
  })

  it('shows a moved line as a removal and an addition', () => {
    const r = computeDiff('a\nb\nc', 'b\nc\na')
    if (!r.ok) throw new Error('not ok')
    expect(r.identical).toBe(false)
    expect(r.rows.filter((x) => x.kind === 'change').length).toBeGreaterThanOrEqual(2)
    // rebuild invariant: the left cells give back the old text and the right cells the new text
    expect(r.rows.flatMap((x) => (x.left ? [x.left.text] : []))).toEqual(['a', 'b', 'c'])
    expect(r.rows.flatMap((x) => (x.right ? [x.right.text] : []))).toEqual(['b', 'c', 'a'])
    expect(r.rows.flatMap((x) => (x.left ? [x.left.n] : []))).toEqual([1, 2, 3])
  })

  it('treats identical specs and CRLF-only differences as identical', () => {
    expect(computeDiff('a\nb', 'a\nb')).toMatchObject({ ok: true, identical: true })
    expect(computeDiff('a\r\nb\r\n', 'a\nb\n')).toMatchObject({ ok: true, identical: true })
    expect(toLines('a\r\nb\rc\n')).toEqual(['a', 'b', 'c'])
  })

  it('handles an empty side', () => {
    const r = computeDiff('', 'a\nb')
    if (!r.ok) throw new Error('not ok')
    expect(r.rows.every((x) => x.kind === 'change' && x.left === null)).toBe(true)
    expect(computeDiff('', '')).toMatchObject({ identical: true })
  })

  it('refuses more than 20,000 lines on either side', () => {
    expect(computeDiff(lines(MAX_LINES + 1), 'a')).toMatchObject({ ok: false, reason: 'too-large' })
    expect(computeDiff('a', lines(MAX_LINES + 1))).toMatchObject({ ok: false, reason: 'too-large' })
    expect(computeDiff(lines(MAX_LINES), lines(MAX_LINES)).ok).toBe(true)
  })

  it('folds long unchanged runs and expands them', () => {
    const base = lines(100)
    const head = lines(100, (i) => (i === 50 ? 'changed' : `line ${i}`))
    const r = computeDiff(base, head)
    if (!r.ok) throw new Error('not ok')
    const folded = fold(r.rows, new Set())
    const folds = folded.filter((x) => x.type === 'fold')
    expect(folds).toHaveLength(2)
    expect(folded.length).toBeLessThan(20)
    const expanded = fold(r.rows, new Set(folds.map((f) => (f as { id: number }).id)))
    expect(expanded).toHaveLength(r.rows.length)
  })

  it('diffs two 20,000-line specs without freezing (timing)', () => {
    const a = lines(MAX_LINES, (i) => `  field${i}: string`)
    const b = lines(MAX_LINES, (i) => (i % 7 === 0 ? `  other${i}: integer` : `  field${i}: string`))
    const t0 = performance.now()
    const r = computeDiff(a, b)
    const ms = performance.now() - t0
    expect(r.ok).toBe(true)
    expect(ms).toBeLessThan(10000)
    const t1 = performance.now()
    const worst = computeDiff(lines(MAX_LINES, (i) => `a${i}`), lines(MAX_LINES, (i) => `b${i}`))
    const ms2 = performance.now() - t1
    expect(ms2).toBeLessThan(10000)
    expect(worst.ok).toBe(true)
    // few distinct lines (no anchors) with many differences: the worst case for Myers, bounded by the budget
    let seed = 1
    const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) % 3
    const t2 = performance.now()
    const hard = computeDiff(lines(MAX_LINES, () => `x${rnd()}`), lines(MAX_LINES, () => `x${rnd()}`))
    const ms3 = performance.now() - t2
    expect(ms3).toBeLessThan(10000)
    if (!hard.ok) expect(hard.reason).toBe('too-slow')
  }, 30000)
})

describe('SpecDiffViewer', () => {
  it('shows markers as text, line numbers and folds with an expand button', async () => {
    const base = lines(60)
    const head = lines(60, (i) => (i === 30 ? 'new <b>x</b>' : `line ${i}`))
    const { container } = render(<SpecDiffViewer base={base} head={head} />)
    const region = screen.getByRole('region', { name: 'Spec diff' })
    expect(within(region).getByText('new <b>x</b>')).toBeInTheDocument()
    expect(container.querySelector('b')).toBeNull()
    expect(within(region).getByText('removed')).toBeInTheDocument()
    expect(within(region).getByText('added')).toBeInTheDocument()
    const btns = within(region).getAllByRole('button', { name: /unchanged lines/ })
    expect(btns[0]).toHaveTextContent('27 unchanged lines')
    await userEvent.click(btns[0])
    expect(within(region).getAllByText('line 5')).toHaveLength(2)
  })

  it('fixes column widths with a colgroup of six columns so a spanning header cannot distort them', () => {
    const { container } = render(<SpecDiffViewer base="a" head="b" />)
    expect(container.querySelectorAll('colgroup col')).toHaveLength(6)
  })

  it('says identical, too large and handles an empty side', () => {
    const { unmount } = render(<SpecDiffViewer base="a" head="a" />)
    expect(screen.getByRole('status')).toHaveTextContent('identical')
    unmount()
    const big = render(<SpecDiffViewer base={lines(MAX_LINES + 1)} head="x" />)
    expect(screen.getByRole('alert')).toHaveTextContent('Spec too large to compare in the browser')
    big.unmount()
    render(<SpecDiffViewer base="" head="a: 1" />)
    expect(screen.getByText('a: 1')).toBeInTheDocument()
  })

  it('pages very long diffs instead of rendering every row at once', async () => {
    render(<SpecDiffViewer base={lines(3000, (i) => `a${i}`)} head={lines(3000, (i) => `b${i}`)} />)
    expect(screen.getAllByRole('row').length).toBeLessThan(1100)
    await userEvent.click(screen.getByRole('button', { name: /more rows/ }))
    expect(screen.getAllByRole('row').length).toBeGreaterThan(1500)
  })
})

describe('time budget', () => {
  // a gap with repeated lines needs the Myers search; with the clock past the deadline it must give up
  const x = 'a\nb\na\nc'
  const y = 'b\na\nb\nc'
  const pastDeadline = () => {
    let first = true
    vi.spyOn(Date, 'now').mockImplementation(() => (first ? ((first = false), 0) : 10_000_000))
  }
  afterEach(() => vi.restoreAllMocks())

  it('gives up with too-slow when the budget is spent', () => {
    pastDeadline()
    expect(computeDiff(x, y)).toMatchObject({ ok: false, reason: 'too-slow' })
  })

  it('shows the too-slow message in the viewer', () => {
    pastDeadline()
    render(<SpecDiffViewer base={x} head={y} />)
    expect(screen.getByRole('alert')).toHaveTextContent('differ too much to compare in the browser')
  })

  it('says "ignoring line endings" only when the texts are not byte-equal', () => {
    const { unmount } = render(<SpecDiffViewer base={'a\r\nb\r\n'} head={'a\nb'} />)
    expect(screen.getByText('The two versions have identical content (ignoring line endings).')).toBeInTheDocument()
    unmount()
    render(<SpecDiffViewer base="a" head="a" />)
    expect(screen.getByText('The two versions have identical content.')).toBeInTheDocument()
  })
})
