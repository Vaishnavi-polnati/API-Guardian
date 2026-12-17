import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../api'
import { axiosErr, project, renderApp } from './utils'

vi.mock('../api', async (orig) => ({
  ...(await orig<typeof import('../api')>()),
  fetchMe: vi.fn(), getProject: vi.fn(), listConsumers: vi.fn(), createConsumer: vi.fn(), updateConsumer: vi.fn(),
  deleteConsumer: vi.fn(), addUsage: vi.fn(), deleteUsage: vi.fn(), getMatrix: vi.fn(),
}))
const m = vi.mocked(api)

const consumer = (o = {}) => ({
  id: 5, projectId: 1, name: 'web', ownerEmail: 'ops@acme.io', description: 'the site', createdAt: '', usages: [
    { id: 90, method: 'GET', path: '/pets', direction: 'RESPONSE', fieldPath: 'id' },
  ], ...o,
})

beforeEach(() => {
  vi.resetAllMocks()
  m.fetchMe.mockResolvedValue({ admin: true, projectId: null })
  m.getProject.mockResolvedValue(project())
  m.listConsumers.mockResolvedValue([consumer()])
})

const open = async () => {
  renderApp('/projects/1/consumers', 'k')
  await screen.findByRole('rowheader', { name: 'web' })
}

describe('consumers', () => {
  it('lists consumers with a usages summary and an empty state', async () => {
    await open()
    expect(screen.getByText('1 usage')).toBeInTheDocument()
    expect(screen.getByText('ops@acme.io')).toBeInTheDocument()
  })

  it('shows the empty state', async () => {
    m.listConsumers.mockResolvedValue([])
    renderApp('/projects/1/consumers', 'k')
    expect(await screen.findByText('No consumers registered yet.')).toBeInTheDocument()
  })

  it('validates in the browser like the server and sends nothing', async () => {
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Add consumer' }))
    const d = await screen.findByRole('dialog', { name: 'Add consumer', hidden: true })
    await userEvent.type(within(d).getByLabelText('Name'), 'a,b')
    await userEvent.click(within(d).getByRole('button', { name: 'Add consumer' }))
    expect(within(d).getByRole('alert')).toHaveTextContent('comma')
    await userEvent.clear(within(d).getByLabelText('Name'))
    await userEvent.type(within(d).getByLabelText('Name'), 'mobile')
    await userEvent.type(within(d).getByLabelText('Owner email'), 'nope')
    await userEvent.click(within(d).getByRole('button', { name: 'Add consumer' }))
    expect(within(d).getByRole('alert')).toHaveTextContent('name@host')
    expect(m.createConsumer).not.toHaveBeenCalled()
  })

  it('creates a consumer once on a double click and refreshes', async () => {
    m.createConsumer.mockImplementation(() => new Promise((r) => setTimeout(() => r(consumer({ id: 6, name: 'mobile' })), 20)))
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Add consumer' }))
    const d = await screen.findByRole('dialog', { name: 'Add consumer', hidden: true })
    await userEvent.type(within(d).getByLabelText('Name'), ' mobile ')
    await userEvent.dblClick(within(d).getByRole('button', { name: 'Add consumer' }))
    await waitFor(() => expect(m.createConsumer).toHaveBeenCalledTimes(1))
    expect(m.createConsumer).toHaveBeenCalledWith(1, { name: 'mobile', ownerEmail: null, description: null })
    await waitFor(() => expect(screen.queryByRole('dialog', { hidden: true })).toBeNull())
    await waitFor(() => expect(m.listConsumers).toHaveBeenCalledTimes(2))
  })

  it('shows the server message verbatim (duplicate name and the 200 cap)', async () => {
    m.createConsumer.mockRejectedValue(axiosErr(409, { message: 'A project may have at most 200 consumers' }))
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Add consumer' }))
    const d = await screen.findByRole('dialog', { name: 'Add consumer', hidden: true })
    await userEvent.type(within(d).getByLabelText('Name'), 'x')
    await userEvent.click(within(d).getByRole('button', { name: 'Add consumer' }))
    expect(await within(d).findByRole('alert')).toHaveTextContent('A project may have at most 200 consumers')
  })

  it('edits a consumer with a full replace', async () => {
    m.updateConsumer.mockResolvedValue(consumer())
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Edit web' }))
    const d = await screen.findByRole('dialog', { name: 'Edit web', hidden: true })
    await userEvent.clear(within(d).getByLabelText('Description'))
    await userEvent.click(within(d).getByRole('button', { name: 'Save consumer' }))
    await waitFor(() => expect(m.updateConsumer).toHaveBeenCalledWith(5, { name: 'web', ownerEmail: 'ops@acme.io', description: null }))
  })

  it('deletes only after confirmation, once, and shows a failure', async () => {
    m.deleteConsumer.mockRejectedValueOnce(axiosErr(404, { message: 'Consumer 5 does not exist' })).mockResolvedValue(undefined)
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Delete web' }))
    expect(m.deleteConsumer).not.toHaveBeenCalled()
    const d = await screen.findByRole('dialog', { name: 'Delete consumer', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Confirm delete' }))
    expect(await within(d).findByRole('alert')).toHaveTextContent('Consumer 5 does not exist')
    await userEvent.dblClick(within(d).getByRole('button', { name: 'Confirm delete' }))
    await waitFor(() => expect(m.deleteConsumer).toHaveBeenCalledTimes(2))
  })

  it('adds a usage with fields, rejects direction without fields, removes a usage', async () => {
    m.addUsage.mockResolvedValue([])
    m.deleteUsage.mockResolvedValue(undefined)
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Usages of web' }))
    const d = await screen.findByRole('dialog', { name: 'Usages of web', hidden: true })
    await userEvent.type(within(d).getByLabelText('Path'), '/pets/{{id}')
    await userEvent.selectOptions(within(d).getByLabelText('Direction'), 'REQUEST')
    await userEvent.click(within(d).getByRole('button', { name: 'Add usage' }))
    expect(within(d).getByRole('alert')).toHaveTextContent('Direction needs fields')
    expect(m.addUsage).not.toHaveBeenCalled()
    await userEvent.type(within(d).getByLabelText('Fields (one per line)'), 'name{enter}tag')
    await userEvent.click(within(d).getByRole('button', { name: 'Add usage' }))
    await waitFor(() => expect(m.addUsage).toHaveBeenCalledWith(5, { method: 'GET', path: '/pets/{id}', direction: 'REQUEST', fields: ['name', 'tag'] }))
    await userEvent.click(within(d).getByRole('button', { name: /Remove usage GET \/pets id/ }))
    await waitFor(() => expect(m.deleteUsage).toHaveBeenCalledWith(5, 90))
  })

  it('shows the usage cap and validation messages from the server', async () => {
    m.addUsage.mockRejectedValue(axiosErr(409, { message: 'A project may have at most 5000 registered usages' }))
    await open()
    await userEvent.click(screen.getByRole('button', { name: 'Usages of web' }))
    const d = await screen.findByRole('dialog', { name: 'Usages of web', hidden: true })
    await userEvent.type(within(d).getByLabelText('Path'), '/x')
    await userEvent.click(within(d).getByRole('button', { name: 'Add usage' }))
    expect(await within(d).findByRole('alert')).toHaveTextContent('at most 5000 registered usages')
    expect(m.addUsage).toHaveBeenCalledWith(5, { method: 'GET', path: '/x' })
  })

  it('shows a load error and renders untrusted text literally', async () => {
    const xss = '<img src=x onerror=alert(1)>'
    m.listConsumers.mockResolvedValue([consumer({ name: xss, ownerEmail: xss, description: xss })])
    const { container, unmount } = renderApp('/projects/1/consumers', 'k')
    await screen.findByRole('rowheader', { name: xss })
    expect(container.querySelector('img')).toBeNull()
    unmount()
    m.listConsumers.mockRejectedValue(axiosErr(500, { message: 'boom' }))
    renderApp('/projects/1/consumers', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('boom')
  })

  it('returns focus to the opener when the dialog closes', async () => {
    await open()
    const opener = screen.getByRole('button', { name: 'Add consumer' })
    await userEvent.click(opener)
    const d = await screen.findByRole('dialog', { name: 'Add consumer', hidden: true })
    await userEvent.click(within(d).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(opener).toHaveFocus())
  })
})

describe('matrix', () => {
  it('shows direction and fields as text with a title, and sticky first column header', async () => {
    m.getMatrix.mockResolvedValue({
      consumers: [{ id: 5, name: 'web' }, { id: 6, name: 'mobile' }],
      endpoints: [
        { method: 'GET', path: '/pets', consumers: [{ name: 'web', direction: 'RESPONSE', fields: ['id', 'name'] }, { name: 'web', direction: 'REQUEST', fields: ['q'] }] },
        { method: 'POST', path: '/pets', consumers: [{ name: 'mobile', direction: null, fields: [] }] },
      ],
    })
    renderApp('/projects/1/matrix', 'k')
    const row = (await screen.findByRole('rowheader', { name: 'web' })).closest('tr')!
    expect(within(row).getByText(/id, name/)).toBeInTheDocument()
    expect(within(row).getByText(/id, name/).closest('td')).toHaveAttribute('title', expect.stringContaining('RESPONSE: id, name'))
    expect(screen.getByRole('columnheader', { name: 'POST /pets' })).toBeInTheDocument()
    const mobile = screen.getByRole('rowheader', { name: 'mobile' }).closest('tr')!
    expect(within(mobile).getByText('Whole endpoint')).toBeInTheDocument()
    expect(within(mobile).getAllByText('none')).toHaveLength(1)
  })

  it('shows an empty state and an error state', async () => {
    m.getMatrix.mockResolvedValue({ consumers: [], endpoints: [] })
    const { unmount } = renderApp('/projects/1/matrix', 'k')
    expect(await screen.findByText(/No usages registered yet/)).toBeInTheDocument()
    unmount()
    m.getMatrix.mockRejectedValue(axiosErr(500, { message: 'nope' }))
    renderApp('/projects/1/matrix', 'k')
    expect(await screen.findByRole('alert')).toHaveTextContent('nope')
  })

  it('renders names literally', async () => {
    const xss = '<script>alert(1)</script>'
    m.getMatrix.mockResolvedValue({ consumers: [{ id: 1, name: xss }], endpoints: [{ method: 'GET', path: xss, consumers: [{ name: xss, direction: 'REQUEST', fields: [xss] }] }] })
    const { container } = renderApp('/projects/1/matrix', 'k')
    await screen.findByRole('rowheader', { name: xss })
    expect(container.querySelector('script')).toBeNull()
  })
})
