import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { project, renderApp, run } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), listRuns: vi.fn(),
}))
const m = vi.mocked(api)

// the page is lazy-loaded and pulls in Recharts; warm it up so a cold transform is not counted against findBy
beforeAll(() => import('../pages/ProjectOverview'), 60000)

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
})

describe('project overview', () => {
  it('renders header tabs, trend summary, data table alternative and runs table', async () => {
    m.listRuns.mockResolvedValue([
      run({ runId: 12, passed: true, summary: { breaking: 0, risky: 0, safe: 2 } }),
      run({ runId: 11 }),
    ])
    renderApp('/projects/1', 'k')
    expect(await screen.findByRole('heading', { level: 1, name: 'Shop API' })).toBeInTheDocument()
    const tabs = screen.getByRole('navigation', { name: 'Project' })
    for (const t of ['Overview', 'Specs', 'Consumers', 'Matrix', 'Settings']) expect(within(tabs).getByRole('link', { name: t })).toBeInTheDocument()

    expect(await screen.findByText(/2 runs shown: 1 passed, 1 failed/)).toBeInTheDocument()
    expect(screen.getByRole('img', { name: /Chart of passed and failed runs/ })).toBeInTheDocument()
    await userEvent.click(screen.getByText('Data table'))
    expect(screen.getByRole('table', { name: 'Run results over time' })).toBeInTheDocument()

    const heading = screen.getByRole('heading', { name: /Recent runs \(latest 100\)/ })
    const table = heading.parentElement!.querySelector('table')!
    expect(within(table).getByRole('link', { name: '#12' })).toHaveAttribute('href', '/projects/1/runs/12')
    expect(within(table).getAllByRole('row')).toHaveLength(3)
  })

  it('shows the empty state', async () => {
    m.listRuns.mockResolvedValue([])
    renderApp('/projects/1', 'k')
    expect(await screen.findByText('No analysis runs yet.')).toBeInTheDocument()
  })

  it('shows pass/fail without severity wording and ISO dates in the trend table', async () => {
    m.listRuns.mockResolvedValue([run({ runId: 12, passed: false, summary: { breaking: 0, risky: 0, safe: 0 } })])
    renderApp('/projects/1', 'k')
    const heading = await screen.findByRole('heading', { name: /Recent runs/ })
    const table = heading.parentElement!.querySelector('table')!
    expect(within(table).getByText('Failed')).toBeInTheDocument()
    expect(within(table).queryByText('BREAKING', { selector: 'span' })).toBeNull()
    const trend = screen.getByRole('table', { name: 'Run results over time', hidden: true })
    expect(trend.querySelector('time')).toHaveAttribute('title', '2026-03-01T10:00:00Z')
  })

  it('a non-numeric project id is Not found', async () => {
    renderApp('/projects/abc', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Not found')
    expect(m.getProject).not.toHaveBeenCalled()
  })

  it('an unknown page has an h1 Not found', async () => {
    renderApp('/nope', 'k')
    expect(await screen.findByRole('heading', { level: 1, name: 'Not found' })).toBeInTheDocument()
  })
})
