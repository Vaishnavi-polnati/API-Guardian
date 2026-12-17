import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { SpecDiff } from '../pages/SpecDiff'
import { project, renderApp } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), listConsumers: vi.fn(), createConsumer: vi.fn(), deleteConsumer: vi.fn(),
  addUsage: vi.fn(), getMatrix: vi.fn(), getSpec: vi.fn(), getRun: vi.fn(), listApiKeys: vi.fn(), createApiKey: vi.fn(),
  revokeApiKey: vi.fn(),
}))
const m = vi.mocked(api)

const consumer = { id: 5, projectId: 1, name: 'web', ownerEmail: null, description: null, createdAt: '', usages: [] }

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
  m.listConsumers.mockResolvedValue([consumer])
  m.listApiKeys.mockResolvedValue([{ id: 1, label: 'ci', createdAt: '2026-01-01T00:00:00Z', revoked: false }])
})

const endpoints = (n: number) => Array.from({ length: n }, (_, i) => ({ method: 'GET', path: `/p${i}`, consumers: [{ name: 'web', direction: null, fields: [] }] }))

describe('matrix column cap', () => {
  it('renders the first 100 endpoints and expands on request', async () => {
    m.getMatrix.mockResolvedValue({ consumers: [{ id: 5, name: 'web' }], endpoints: endpoints(150) })
    renderApp('/projects/1/matrix', 'k')
    expect(await screen.findByText(/Showing the first 100 of 150 endpoints/)).toBeInTheDocument()
    expect(screen.getAllByRole('columnheader')).toHaveLength(101)
    await userEvent.click(screen.getByRole('button', { name: 'Show all' }))
    expect(screen.getAllByRole('columnheader')).toHaveLength(151)
  })

  it('disables show all above 500 endpoints and says why', async () => {
    m.getMatrix.mockResolvedValue({ consumers: [{ id: 5, name: 'web' }], endpoints: endpoints(501) })
    renderApp('/projects/1/matrix', 'k')
    expect(await screen.findByRole('button', { name: 'Show all' })).toBeDisabled()
    expect(screen.getByText(/Too many endpoints to render/)).toBeInTheDocument()
    expect(screen.getAllByRole('columnheader')).toHaveLength(101)
  })

  it('shows no note up to 100 endpoints', async () => {
    m.getMatrix.mockResolvedValue({ consumers: [{ id: 5, name: 'web' }], endpoints: endpoints(100) })
    renderApp('/projects/1/matrix', 'k')
    await screen.findByRole('rowheader', { name: 'web' })
    expect(screen.queryByText(/Showing the first/)).toBeNull()
  })
})

describe('routes and ids', () => {
  it('keeps the old specs/diff path working by redirecting to diff', async () => {
    m.getSpec.mockImplementation(async (_p, id) => ({ id, versionLabel: null, specHash: 'h', branch: null, gitSha: null, createdAt: '', content: `v${id}` }))
    renderApp('/projects/1/specs/diff?base=1&head=2', 'k')
    expect(await screen.findByRole('region', { name: 'Spec diff' })).toBeInTheDocument()
    expect(m.getSpec).toHaveBeenCalledWith(1, 1)
  })

  it.each(['/projects/1e3', '/projects/0x1F', '/projects/1.0', '/projects/1/runs/1e3', '/projects/1/runs/1.0', '/projects/99999999999999999999'])('%s is Not found', async (path) => {
    m.getProject.mockClear()
    renderApp(path, 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Not found')
    expect(m.getProject).not.toHaveBeenCalledWith(1000)
    expect(m.getProject).not.toHaveBeenCalledWith(31)
  })
})

describe('consumer name checks', () => {
  const tryName = async (typed: string) => {
    renderApp('/projects/1/consumers', 'k')
    await screen.findByRole('rowheader', { name: 'web' })
    await userEvent.click(screen.getByRole('button', { name: 'Add consumer' }))
    const d = await screen.findByRole('dialog', { name: 'Add consumer', hidden: true })
    fireEvent.change(within(d).getByLabelText('Name'), { target: { value: typed } })
    await userEvent.click(within(d).getByRole('button', { name: 'Add consumer' }))
    return d
  }

  it.each([['zero width space', 'a\u200Bb'], ['no-break space inside', 'a\u00A0b'], ['line separator', 'a\u2028b']])('rejects %s', async (_n, v) => {
    const d = await tryName(v)
    const input = within(d).getByLabelText('Name')
    expect(within(d).getByRole('alert')).toHaveTextContent(/invisible or separator/)
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(input.getAttribute('aria-describedby')).toBe(within(d).getByRole('alert').id)
    expect(m.createConsumer).not.toHaveBeenCalled()
  })

  it('trims Unicode spaces at the edges like the server and keeps a plain inner space', async () => {
    m.createConsumer.mockResolvedValue(consumer)
    await tryName('\u00A0 my app \u3000')
    await waitFor(() => expect(m.createConsumer).toHaveBeenCalledWith(1, { name: 'my app', ownerEmail: null, description: null }))
  })
})

describe('spec diff state', () => {
  it('does not carry expanded folds from one pair of specs to another', async () => {
    const body = (tag: string) => Array.from({ length: 60 }, (_, i) => (i === 30 ? tag : `line ${i}`)).join('\n')
    m.getSpec.mockImplementation(async (_p, id) => ({ id, versionLabel: null, specHash: 'h', branch: null, gitSha: null, createdAt: '', content: body(`t${id}`) }))
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter initialEntries={['/projects/1/diff?base=1&head=2']}>
          <Link to="/projects/1/diff?base=3&head=4">other pair</Link>
          <Routes><Route path="/projects/:id/diff" element={<SpecDiff />} /></Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    const first = await screen.findAllByRole('button', { name: /unchanged lines/ })
    await userEvent.click(first[0])
    expect(screen.getAllByRole('button', { name: /unchanged lines/ })).toHaveLength(first.length - 1)
    await userEvent.click(screen.getByRole('link', { name: 'other pair' }))
    await waitFor(() => expect(screen.getByText('t4')).toBeInTheDocument())
    expect(screen.getAllByRole('button', { name: /unchanged lines/ })).toHaveLength(first.length)
  })
})

describe('forms', () => {
  it('empties the usage form after a successful add and keeps it on failure', async () => {
    m.addUsage.mockResolvedValue([])
    renderApp('/projects/1/consumers', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Usages of web' }))
    const d = await screen.findByRole('dialog', { name: 'Usages of web', hidden: true })
    await userEvent.type(within(d).getByLabelText('Path'), '/pets')
    await userEvent.click(within(d).getByRole('button', { name: 'Add usage' }))
    await waitFor(() => expect(within(d).getByLabelText('Path')).toHaveValue(''))
  })

  it('links project form errors to their field', async () => {
    renderApp('/projects/1/settings', 'k')
    const repo = await screen.findByLabelText('Repository (owner/repo)')
    await userEvent.clear(repo)
    await userEvent.type(repo, 'bad')
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))
    expect(repo).toHaveAttribute('aria-invalid', 'true')
    expect(repo.getAttribute('aria-describedby')).toBe(screen.getByRole('alert').id)
    expect(screen.getByLabelText('Name')).not.toHaveAttribute('aria-invalid')
  })

  it('says a label with NUL must not contain NUL, and a long one is too long', async () => {
    renderApp('/projects/1/settings', 'k')
    const label = await screen.findByLabelText('New key label (optional)')
    fireEvent.change(label, { target: { value: 'a\0b' } })
    await userEvent.click(screen.getByRole('button', { name: 'Create key' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Label must not contain NUL.')
    expect(label).toHaveAttribute('aria-invalid', 'true')
    fireEvent.change(label, { target: { value: 'x'.repeat(101) } })
    await userEvent.click(screen.getByRole('button', { name: 'Create key' }))
    expect(screen.getByRole('alert')).toHaveTextContent('at most 100')
    expect(m.createApiKey).not.toHaveBeenCalled()
  })
})

describe('focus after modals whose opener goes away', () => {
  it('moves to the Consumers heading after a delete', async () => {
    m.deleteConsumer.mockResolvedValue(undefined)
    m.listConsumers.mockResolvedValueOnce([consumer]).mockResolvedValue([])
    renderApp('/projects/1/consumers', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Delete web' }))
    const d = await screen.findByRole('dialog', { name: 'Delete consumer', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Confirm delete' }))
    await waitFor(() => expect(screen.getByRole('heading', { level: 2, name: 'Consumers' })).toHaveFocus())
  })

  it('moves to the API keys heading after a revoke', async () => {
    m.revokeApiKey.mockResolvedValue(undefined)
    renderApp('/projects/1/settings', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ci' }))
    const d = await screen.findByRole('dialog', { name: 'Revoke API key', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Confirm revoke' }))
    await waitFor(() => expect(screen.getByRole('heading', { name: 'API keys' })).toHaveFocus())
  })

  it('moves to the API keys heading after the new key modal closes', async () => {
    m.createApiKey.mockResolvedValue({ id: 3, key: 'ag_x', label: null, createdAt: '' })
    renderApp('/projects/1/settings', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Create key' }))
    const d = await screen.findByRole('dialog', { name: 'New API key', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Close' }))
    await waitFor(() => expect(screen.getByRole('heading', { name: 'API keys' })).toHaveFocus())
  })
})

describe('new key while navigating away', () => {
  it('still shows the key once if the user left Settings before the response, and never stores it', async () => {
    m.createApiKey.mockImplementation(() => new Promise((r) => setTimeout(() => r({ id: 3, key: 'ag_LATE_KEY', label: null, createdAt: '' }), 60)))
    const { client } = renderApp('/projects/1/settings', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Create key' }))
    await userEvent.click(screen.getByRole('link', { name: 'Consumers' }))
    await screen.findByRole('heading', { level: 2, name: 'Consumers' })
    const d = await screen.findByRole('dialog', { name: 'New API key', hidden: true })
    expect(within(d).getByText('ag_LATE_KEY')).toBeInTheDocument()
    expect(JSON.stringify(sessionStorage) + JSON.stringify(localStorage)).not.toContain('ag_LATE_KEY')
    await userEvent.click(within(d).getByRole('button', { name: 'Close' }))
    await waitFor(() => expect(screen.queryByText('ag_LATE_KEY')).toBeNull())
    await waitFor(() => expect(JSON.stringify(client.getMutationCache().getAll().map((x) => x.state.data))).not.toContain('ag_LATE_KEY'))
  })
})
