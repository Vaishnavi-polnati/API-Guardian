import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { axiosErr, project, renderApp, run } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), listProjects: vi.fn(), getProject: vi.fn(), listRuns: vi.fn(), createProject: vi.fn(), deleteProject: vi.fn(),
}))
const m = vi.mocked(api)

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.listRuns.mockResolvedValue([run()])
})

describe('projects list', () => {
  it('shows loading then cards with link, last result and repo link', async () => {
    m.listProjects.mockResolvedValue([project()])
    renderApp('/', 'k')
    expect(await screen.findByRole('link', { name: 'Shop API' })).toHaveAttribute('href', '/projects/1')
    expect(screen.getByRole('link', { name: 'acme/shop' })).toHaveAttribute('href', 'https://github.com/acme/shop')
    expect(await screen.findByText(/Failed/)).toBeInTheDocument()
  })

  it('shows the empty state', async () => {
    m.listProjects.mockResolvedValue([])
    renderApp('/', 'k')
    expect(await screen.findByText('No projects yet.')).toBeInTheDocument()
  })

  it('shows the server error message', async () => {
    m.listProjects.mockRejectedValue(axiosErr(500, { message: 'Database unavailable' }))
    renderApp('/', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Database unavailable')
  })

  it('admin can create and delete with a confirm dialog', async () => {
    m.listProjects.mockResolvedValue([project()])
    m.createProject.mockResolvedValue(project({ id: 2, name: 'New' }))
    m.deleteProject.mockResolvedValue(undefined)
    renderApp('/', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'New project' }))
    const dialog = await screen.findByRole('dialog', { name: 'New project', hidden: true })
    await userEvent.type(within(dialog).getByLabelText('Name'), 'New')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create project' }))
    expect(m.createProject.mock.calls[0][0]).toMatchObject({ name: 'New', failOn: 'BREAKING' })

    await userEvent.click(await screen.findByRole('button', { name: 'Delete Shop API' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Confirm delete', hidden: true }))
    expect(m.deleteProject).toHaveBeenCalled()
    expect(m.deleteProject.mock.calls[0][0]).toBe(1)
  })

  it('project-key users see only their project and no admin controls', async () => {
    m.fetchMe.mockResolvedValue({ admin: false, projectId: 1 })
    m.getProject.mockResolvedValue(project())
    renderApp('/', 'k')
    expect(await screen.findByRole('link', { name: 'Shop API' })).toBeInTheDocument()
    expect(m.listProjects).not.toHaveBeenCalled()
    expect(screen.queryByRole('button', { name: 'New project' })).toBeNull()
    expect(screen.queryByRole('button', { name: /^Delete/ })).toBeNull()
  })

  it('last-run badge shows Failed (not a severity) when failed with zero breaking', async () => {
    m.listProjects.mockResolvedValue([project()])
    m.listRuns.mockResolvedValue([run({ passed: false, summary: { breaking: 0, risky: 0, safe: 0 } })])
    renderApp('/', 'k')
    expect(await screen.findByText('Failed')).toBeInTheDocument()
    expect(screen.queryByText('BREAKING', { selector: 'span' })).toBeNull()
    expect(screen.getByText('Failed').closest('li')!.querySelector('time')).toHaveAttribute('title', '2026-03-01T10:00:00Z')
  })

  it('last-run badge shows Unknown when passed is null', async () => {
    m.listProjects.mockResolvedValue([project()])
    m.listRuns.mockResolvedValue([run({ passed: null, status: 'FAILED' })])
    renderApp('/', 'k')
    expect(await screen.findByText('Unknown')).toBeInTheDocument()
    expect(screen.queryByText('SAFE', { selector: 'span' })).toBeNull()
  })

  it('a failed runs query shows an inline error, not "none yet"', async () => {
    m.listProjects.mockResolvedValue([project()])
    m.listRuns.mockRejectedValue(axiosErr(500, { message: 'runs broke' }))
    renderApp('/', 'k')
    expect(await screen.findByText(/runs broke/)).toBeInTheDocument()
    expect(screen.queryByText('none yet')).toBeNull()
  })

  it('a double click on Create sends one request', async () => {
    m.listProjects.mockResolvedValue([])
    m.createProject.mockReturnValue(new Promise(() => {}))
    renderApp('/', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'New project' }))
    const dialog = await screen.findByRole('dialog', { hidden: true })
    await userEvent.type(within(dialog).getByLabelText('Name'), 'X')
    await userEvent.dblClick(within(dialog).getByRole('button', { name: 'Create project' }))
    expect(m.createProject).toHaveBeenCalledTimes(1)
    expect(within(dialog).getByRole('button', { name: 'Create project' })).toBeDisabled()
  })

  it('a double click on Confirm delete sends one request', async () => {
    m.listProjects.mockResolvedValue([project()])
    m.deleteProject.mockReturnValue(new Promise(() => {}))
    renderApp('/', 'k')
    await userEvent.click(await screen.findByRole('button', { name: 'Delete Shop API' }))
    await userEvent.dblClick(await screen.findByRole('button', { name: 'Confirm delete', hidden: true }))
    expect(m.deleteProject).toHaveBeenCalledTimes(1)
  })

  it('returns focus to the opener when the modal closes', async () => {
    m.listProjects.mockResolvedValue([])
    renderApp('/', 'k')
    const opener = await screen.findByRole('button', { name: 'New project' })
    await userEvent.click(opener)
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel', hidden: true }))
    await waitFor(() => expect(screen.queryByRole('dialog', { hidden: true })).toBeNull())
    expect(opener).toHaveFocus()
  })
})
