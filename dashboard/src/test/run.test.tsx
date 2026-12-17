import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { change, project, renderApp, run } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), getRun: vi.fn(), listConsumers: vi.fn(), fetchReport: vi.fn(),
}))
const m = vi.mocked(api)

const XSS = '<img src=x onerror=alert(1)><script>alert(2)</script>'

const urlOrig = { c: URL.createObjectURL, r: URL.revokeObjectURL }
afterEach(() => {
  URL.createObjectURL = urlOrig.c
  URL.revokeObjectURL = urlOrig.r
  vi.restoreAllMocks()
})

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
  m.listConsumers.mockResolvedValue([])
})

const changes = [
  change({ severity: 'BREAKING', message: 'removed pets', affectedConsumers: ['web'] }),
  change({ severity: 'RISKY', type: 'ENUM_VALUE_ADDED', message: 'enum grew', oldValue: 'a', newValue: 'b', method: null, path: '/x' }),
  change({ severity: 'SAFE', type: 'PATH_ADDED', message: 'added thing' }),
]

describe('run details', () => {
  it('groups changes by severity and filters', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    renderApp('/projects/1/runs/10', 'k')
    expect(await screen.findByRole('region', { name: 'BREAKING changes' })).toHaveTextContent('removed pets')
    expect(screen.getByRole('region', { name: 'RISKY changes' })).toHaveTextContent('Old: a New: b')
    expect(screen.getByRole('region', { name: 'SAFE changes' })).toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Severity'), 'RISKY')
    expect(screen.queryByRole('region', { name: 'BREAKING changes' })).toBeNull()
    expect(screen.getByRole('region', { name: 'RISKY changes' })).toBeInTheDocument()
  })

  it('links the diff only when both spec ids are present', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    const { unmount } = renderApp('/projects/1/runs/10', 'k')
    expect(await screen.findByRole('link', { name: 'View spec diff' })).toHaveAttribute('href', expect.stringContaining('/projects/1/diff?base=1&head=2'))
    unmount()
    m.getRun.mockResolvedValue(run({ changes, baseSpecId: null }))
    renderApp('/projects/1/runs/10', 'k')
    await screen.findByRole('heading', { name: 'Run #10' })
    expect(screen.queryByRole('link', { name: 'View spec diff' })).toBeNull()
  })

  it('shows impact with owner email as text', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    m.listConsumers.mockResolvedValue([{ id: 1, projectId: 1, name: 'web', ownerEmail: 'ops@acme.io', description: null, createdAt: '', usages: [] }])
    renderApp('/projects/1/runs/10', 'k')
    const row = (await screen.findByRole('rowheader', { name: 'web' })).closest('tr')!
    expect(within(row).getByText('ops@acme.io')).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'ops@acme.io' })).toBeNull()
  })

  it('renders untrusted text literally, creating no elements', async () => {
    m.getRun.mockResolvedValue(run({ changes: [change({ message: XSS, affectedConsumers: [XSS] })], warnings: [XSS] }))
    m.listConsumers.mockResolvedValue([{ id: 1, projectId: 1, name: XSS, ownerEmail: XSS, description: XSS, createdAt: '', usages: [] }])
    const { container } = renderApp('/projects/1/runs/10', 'k')
    await screen.findByRole('rowheader', { name: XSS })
    expect(screen.getAllByText(XSS, { exact: false }).length).toBeGreaterThan(2)
    expect(container.querySelector('img, script')).toBeNull()
  })

  it('downloads the report through the authenticated api as a blob', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    m.fetchReport.mockResolvedValue('# report')
    const create = vi.fn(() => 'blob:x')
    const revoke = vi.fn()
    Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke })
    let connected = false
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { connected = this.isConnected })
    renderApp('/projects/1/runs/10', 'k')
    await userEvent.click(await screen.findByRole('button', { name: /markdown/ }))
    expect(m.fetchReport).toHaveBeenCalledWith(10, 'markdown')
    expect(create).toHaveBeenCalled()
    expect(click).toHaveBeenCalled()
    expect(connected).toBe(true)
    await waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:x'))
  })

  it('has one h1 and labelled landmarks (accessibility smoke)', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    renderApp('/projects/1/runs/10', 'k')
    await screen.findByRole('heading', { name: 'Run #10' })
    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1)
    expect(screen.getByRole('main')).toBeInTheDocument()
    expect(screen.getByRole('banner')).toBeInTheDocument()
    expect(screen.getByRole('navigation', { name: 'Account' })).toBeInTheDocument()
  })

  it('shows a message when the severity filter has no matches', async () => {
    m.getRun.mockResolvedValue(run({ changes: [changes[0]] }))
    renderApp('/projects/1/runs/10', 'k')
    await userEvent.selectOptions(await screen.findByLabelText('Severity'), 'SAFE')
    expect(screen.getByText('No changes with this severity')).toBeInTheDocument()
  })

  it('a non-numeric run id is Not found', async () => {
    renderApp('/projects/1/runs/abc', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('Not found')
    expect(m.getRun).not.toHaveBeenCalled()
  })

  it('uses h2 sections, h3 groups and no pass/fail severity wording', async () => {
    m.getRun.mockResolvedValue(run({ changes, passed: false, summary: { breaking: 0, risky: 0, safe: 0 } }))
    renderApp('/projects/1/runs/10', 'k')
    await screen.findByRole('heading', { level: 2, name: 'Run #10' })
    expect(screen.getByRole('heading', { level: 2, name: 'Changes' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 2, name: 'Impact by consumer' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 3, name: /BREAKING \(1\)/ })).toBeInTheDocument()
    expect(screen.getByText('Failed')).toBeInTheDocument()
  })

  it('the skip link is a link to main', async () => {
    m.getRun.mockResolvedValue(run({ changes }))
    renderApp('/projects/1/runs/10', 'k')
    expect(await screen.findByRole('link', { name: 'Skip to content' })).toHaveAttribute('href', '#main')
  })
})
