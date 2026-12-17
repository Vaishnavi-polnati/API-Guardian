import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { keyStore } from '../auth/keyStore'
import { axiosErr, project, renderApp } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), listProjects: vi.fn(), getProject: vi.fn(), listRuns: vi.fn(),
}))
const m = vi.mocked(api)

beforeEach(() => {
  vi.resetAllMocks()
  m.listProjects.mockResolvedValue([project()])
  m.listRuns.mockResolvedValue([])
})

describe('sign-in', () => {
  it('redirects to /login when signed out and uses a password field', () => {
    renderApp('/projects/1')
    expect(screen.getByRole('heading', { level: 1, name: /sign in/i })).toBeInTheDocument()
    expect(screen.getByLabelText('API key')).toHaveAttribute('type', 'password')
  })

  it('stores the key in sessionStorage only and clears it on sign-out', async () => {
    m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
    const { client } = renderApp('/login')
    await userEvent.type(screen.getByLabelText('API key'), 'secret-key')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('heading', { name: 'Projects' })).toBeInTheDocument()
    expect(sessionStorage.getItem('apiguardian.apiKey')).toBe('secret-key')
    expect(JSON.stringify({ ...localStorage })).not.toContain('secret-key')
    expect(document.cookie).not.toContain('secret-key')

    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(await screen.findByLabelText('API key')).toBeInTheDocument()
    expect(keyStore.get()).toBeNull()
    expect(client.getQueryCache().getAll()).toHaveLength(0)
  })

  it('shows an error when the key is rejected and stores nothing', async () => {
    m.fetchMe.mockRejectedValue(Object.assign(new Error('x'), { isAxiosError: true, response: { status: 401, data: {} } }))
    renderApp('/login')
    await userEvent.type(screen.getByLabelText('API key'), 'bad')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('not accepted')
    expect(keyStore.get()).toBeNull()
  })

  it('a 401 on startup clears the stored key and shows sign-in', async () => {
    m.fetchMe.mockRejectedValue(axiosErr(401))
    renderApp('/', 'stale')
    await waitFor(() => expect(screen.getByLabelText('API key')).toBeInTheDocument())
    expect(keyStore.get()).toBeNull()
  })

  it('a 503 on startup keeps the key, shows an error and Retry works', async () => {
    m.fetchMe.mockRejectedValueOnce(axiosErr(503, { message: 'Server is down' }))
    m.fetchMe.mockResolvedValueOnce({ admin: true, projectId: null })
    renderApp('/', 'kept')
    expect(await screen.findByRole('alert')).toHaveTextContent('Server is down')
    expect(keyStore.get()).toBe('kept')
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByRole('heading', { name: 'Projects' })).toBeInTheDocument()
    expect(keyStore.get()).toBe('kept')
  })
})
