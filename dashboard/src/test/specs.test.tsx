import { screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { axiosErr, change, project, renderApp, run } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), listSpecs: vi.fn(), getSpec: vi.fn(), getRun: vi.fn(),
}))
const m = vi.mocked(api)

const spec = (id: number, o = {}) => ({ id, versionLabel: `1.${id}.0`, specHash: 'abcdef0123456789', branch: 'main', gitSha: 'deadbeefcafe', createdAt: '2026-03-01T10:00:00Z', ...o })

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
})

describe('spec history', () => {
  it('lists versions, links the commit on GitHub and defaults the comparison to the two newest', async () => {
    m.listSpecs.mockResolvedValue([spec(3), spec(2, { gitSha: 'not a sha<b>' }), spec(1, { gitSha: null, versionLabel: null })])
    renderApp('/projects/1/specs', 'k')
    const link = await screen.findByRole('link', { name: 'deadbee' })
    expect(link).toHaveAttribute('href', 'https://github.com/acme/shop/commit/deadbeefcafe')
    expect(screen.getAllByText('abcdef01').length).toBe(3)
    expect(screen.queryByRole('link', { name: /not a sha/ })).toBeNull()
    expect(screen.getByRole('link', { name: 'Compare selected versions' })).toHaveAttribute('href', '/projects/1/diff?base=2&head=3')
  })

  it('does not link commits without a valid repository', async () => {
    m.getProject.mockResolvedValue(project({ repoFullName: null }))
    m.listSpecs.mockResolvedValue([spec(1)])
    renderApp('/projects/1/specs', 'k')
    expect(await screen.findByText('deadbee')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'deadbee' })).toBeNull()
  })

  it('shows empty and error states', async () => {
    m.listSpecs.mockResolvedValue([])
    const { unmount } = renderApp('/projects/1/specs', 'k')
    expect(await screen.findByText(/No spec versions yet/)).toBeInTheDocument()
    unmount()
    m.listSpecs.mockRejectedValue(axiosErr(500, { message: 'db down' }))
    renderApp('/projects/1/specs', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('db down')
  })
})

describe('spec diff page', () => {
  it('diffs two specs next to the run change list', async () => {
    m.getSpec.mockImplementation(async (_p, id) => ({ ...spec(id), content: id === 1 ? 'a: 1\nb: 2' : 'a: 1\nb: 3' }))
    m.getRun.mockResolvedValue(run({ changes: [change({ message: 'removed pets' })] }))
    renderApp('/projects/1/diff?base=1&head=2&run=10', 'k')
    const region = await screen.findByRole('region', { name: 'Spec diff' })
    expect(within(region).getByText('b: 3')).toBeInTheDocument()
    expect(await screen.findByRole('region', { name: 'BREAKING changes' })).toHaveTextContent('removed pets')
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1)
    expect(m.getSpec).toHaveBeenCalledWith(1, 1)
  })

  it('says identical specs are identical, and shows the size refusal', async () => {
    m.getSpec.mockResolvedValue({ ...spec(1), content: 'x' })
    const { unmount } = renderApp('/projects/1/diff?base=1&head=2', 'k')
    expect(await screen.findByText(/identical content/)).toBeInTheDocument()
    unmount()
    m.getSpec.mockResolvedValue({ ...spec(1), content: Array(20001).fill('l').join('\n') })
    renderApp('/projects/1/diff?base=1&head=2', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Spec too large to compare in the browser')
  })

  it('shows the server error when a spec cannot be loaded', async () => {
    m.getSpec.mockRejectedValue(axiosErr(404, { message: 'Spec 9 does not exist' }))
    renderApp('/projects/1/diff?base=9&head=2', 'k')
    expect((await screen.findAllByRole('alert'))[0]).toHaveTextContent('Spec 9 does not exist')
  })

  it('non-numeric or missing ids are Not found and fetch nothing', async () => {
    renderApp('/projects/1/diff?base=x&head=2', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Not found')
    expect(m.getSpec).not.toHaveBeenCalled()
  })

  it('renders spec text literally', async () => {
    const xss = '<img src=x onerror=alert(1)>'
    m.getSpec.mockImplementation(async (_p, id) => ({ ...spec(id), content: id === 1 ? 'a' : xss }))
    const { container } = renderApp('/projects/1/diff?base=1&head=2', 'k')
    expect(await screen.findByText(xss)).toBeInTheDocument()
    expect(container.querySelector('img')).toBeNull()
  })
})
