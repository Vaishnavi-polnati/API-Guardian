import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { axiosErr, project, renderApp } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), updateProject: vi.fn(), listApiKeys: vi.fn(), createApiKey: vi.fn(), revokeApiKey: vi.fn(),
  getBaseUrl: vi.fn(() => 'https://api.example.com'),
}))
const m = vi.mocked(api)

const keys = [
  { id: 1, label: 'ci', createdAt: '2026-01-01T00:00:00Z', revoked: false },
  { id: 2, label: 'old', createdAt: '2026-01-01T00:00:00Z', revoked: true },
]
const SECRET = 'ag_live_SECRETVALUE123'

beforeEach(() => {
  vi.resetAllMocks()
  m.getBaseUrl.mockReturnValue('https://api.example.com')
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
  m.listApiKeys.mockResolvedValue(keys)
})
afterEach(() => vi.restoreAllMocks())

describe('settings', () => {
  it('saves a full replace of the project settings', async () => {
    m.updateProject.mockImplementation(() => new Promise((r) => setTimeout(() => r(project({ name: 'Renamed' })), 30)))
    renderApp('/projects/1/settings', 'k')
    const name = await screen.findByLabelText('Name')
    expect(name).toHaveValue('Shop API')
    await userEvent.clear(name)
    await userEvent.type(name, 'Renamed')
    await userEvent.selectOptions(screen.getByLabelText('Fail on'), 'RISKY')
    await userEvent.dblClick(screen.getByRole('button', { name: 'Save settings' }))
    await waitFor(() => expect(m.updateProject).toHaveBeenCalledTimes(1))
    expect(m.updateProject).toHaveBeenCalledWith(1, { name: 'Renamed', repoFullName: 'acme/shop', specPath: 'openapi.yaml', defaultBranch: 'main', failOn: 'RISKY' })
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument()
  })

  it('validates like ProjectRequest and shows server errors', async () => {
    m.updateProject.mockRejectedValue(axiosErr(400, { message: 'name: must not be blank' }))
    renderApp('/projects/1/settings', 'k')
    const repo = await screen.findByLabelText('Repository (owner/repo)')
    await userEvent.clear(repo)
    await userEvent.type(repo, '../x')
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))
    expect(screen.getByRole('alert')).toHaveTextContent('owner/repo')
    expect(m.updateProject).not.toHaveBeenCalled()
    await userEvent.clear(repo)
    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))
    expect(await screen.findByText('name: must not be blank')).toBeInTheDocument()
    expect(m.updateProject).toHaveBeenCalledWith(1, expect.objectContaining({ repoFullName: null }))
  })

  it('lists keys with text state and shows the GitHub connection without secrets', async () => {
    renderApp('/projects/1/settings', 'k')
    expect(await screen.findByRole('rowheader', { name: 'ci' })).toBeInTheDocument()
    expect(screen.getByText('Revoked')).toBeInTheDocument()
    expect(screen.getByText('Active')).toBeInTheDocument()
    expect(screen.getByText('https://api.example.com/webhooks/github')).toBeInTheDocument()
    for (const l of screen.getAllByRole('link', { name: 'acme/shop' })) expect(l).toHaveAttribute('href', 'https://github.com/acme/shop')
    expect(screen.getByRole('heading', { level: 3, name: 'GitHub connection' })).toBeInTheDocument()
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1)
  })

  it('shows a new key once with a copy button and forgets it after close', async () => {
    m.createApiKey.mockImplementation(() => new Promise((r) => setTimeout(() => r({ id: 3, key: SECRET, label: 'deploy', createdAt: '' }), 30)))
    const write = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: write }, configurable: true })
    const { client } = renderApp('/projects/1/settings', 'k')
    await userEvent.type(await screen.findByLabelText('New key label (optional)'), 'deploy')
    await userEvent.dblClick(screen.getByRole('button', { name: 'Create key' }))
    const d = await screen.findByRole('dialog', { name: 'New API key', hidden: true })
    expect(m.createApiKey).toHaveBeenCalledTimes(1)
    expect(m.createApiKey).toHaveBeenCalledWith(1, 'deploy')
    expect(within(d).getByText(SECRET)).toBeInTheDocument()
    await userEvent.click(within(d).getByRole('button', { name: 'Copy key' }))
    expect(write).toHaveBeenCalledWith(SECRET)
    expect(await within(d).findByText('Copied to the clipboard.')).toBeInTheDocument()
    // not in the query or mutation cache, not in storage
    await waitFor(() => expect(JSON.stringify(client.getMutationCache().getAll().map((x) => x.state.data))).not.toContain(SECRET))
    expect(JSON.stringify(sessionStorage) + JSON.stringify(localStorage)).not.toContain(SECRET)
    await userEvent.click(within(d).getByRole('button', { name: 'Close' }))
    await waitFor(() => expect(screen.queryByText(SECRET)).toBeNull())
    expect(document.body.textContent).not.toContain(SECRET)
  })

  it('reports a copy failure and a create failure', async () => {
    m.createApiKey.mockRejectedValueOnce(axiosErr(403, { message: 'Admin key required' })).mockResolvedValue({ id: 3, key: SECRET, label: null, createdAt: '' })
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: vi.fn().mockRejectedValue(new Error('denied')) }, configurable: true })
    renderApp('/projects/1/settings', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Create key' }))
    expect(await screen.findByText('Admin key required')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Create key' }))
    const d = await screen.findByRole('dialog', { name: 'New API key', hidden: true })
    expect(m.createApiKey).toHaveBeenLastCalledWith(1, undefined)
    await userEvent.click(within(d).getByRole('button', { name: 'Copy key' }))
    expect(await within(d).findByText(/Could not copy automatically/)).toBeInTheDocument()
  })

  it('revokes only after confirmation, once, and shows a failure', async () => {
    m.revokeApiKey.mockRejectedValueOnce(axiosErr(404, { message: 'Key 1 does not exist' })).mockResolvedValue(undefined)
    renderApp('/projects/1/settings', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ci' }))
    expect(m.revokeApiKey).not.toHaveBeenCalled()
    const d = await screen.findByRole('dialog', { name: 'Revoke API key', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Confirm revoke' }))
    expect(await within(d).findByRole('alert')).toHaveTextContent('Key 1 does not exist')
    await userEvent.dblClick(within(d).getByRole('button', { name: 'Confirm revoke' }))
    await waitFor(() => expect(m.revokeApiKey).toHaveBeenCalledTimes(2))
    expect(m.revokeApiKey).toHaveBeenCalledWith(1, 1)
  })

  it('a project key sees settings and keys read-only', async () => {
    m.fetchMe.mockResolvedValue({ admin: false, projectId: 1 })
    renderApp('/projects/1/settings', 'k')
    expect(await screen.findByRole('rowheader', { name: 'ci' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save settings' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Create key' })).toBeNull()
    expect(screen.queryByRole('button', { name: /Revoke/ })).toBeNull()
    expect(screen.getByText('Only an admin key can change project settings.')).toBeInTheDocument()
  })

  it('shows a keys load error', async () => {
    m.listApiKeys.mockRejectedValue(axiosErr(500, { message: 'keys down' }))
    renderApp('/projects/1/settings', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('keys down')
  })
})
