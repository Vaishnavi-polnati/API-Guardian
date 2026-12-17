import { render } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../auth/AuthContext'
import { keyStore } from '../auth/keyStore'
import { App } from '../App'
import type { AnalysisResponse, Change, Project } from '../api'

export function renderApp(path = '/', signedInKey: string | null = null) {
  if (signedInKey) keyStore.set(signedInKey)
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <AuthProvider><App /></AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { ...view, client }
}

export const axiosErr = (status: number, data: unknown = {}) =>
  Object.assign(new Error(`HTTP ${status}`), { isAxiosError: true, response: { status, data } })

export const project = (o: Partial<Project> = {}): Project => ({
  id: 1, name: 'Shop API', repoFullName: 'acme/shop', specPath: 'openapi.yaml', defaultBranch: 'main',
  failOn: 'BREAKING', createdAt: '2026-01-01T00:00:00Z', ...o,
})

export const run = (o: Partial<AnalysisResponse> = {}): AnalysisResponse => ({
  runId: 10, status: 'COMPLETED', passed: false, suggestedBump: 'MAJOR', suggestedVersion: '2.0.0', prNumber: 7,
  createdAt: '2026-03-01T10:00:00Z', summary: { breaking: 1, risky: 1, safe: 1 }, warnings: [],
  baseSpecId: 1, headSpecId: 2, ...o,
})

export const change = (o: Partial<Change> = {}): Change => ({
  type: 'PATH_REMOVED', severity: 'BREAKING', direction: 'NONE', method: 'GET', path: '/pets', location: null,
  fieldPath: null, oldValue: null, newValue: null, message: 'Path removed', affectedConsumers: null, ...o,
})
