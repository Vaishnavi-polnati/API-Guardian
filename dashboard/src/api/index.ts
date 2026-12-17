import { http } from './client'
import type {
  AnalysisResponse, ApiKeyResponse, ApiKeySummary, ConsumerRequest, ConsumerResponse, MatrixResponse, Me, UsageResponse,
  Project, ProjectRequest, SpecResponse, SpecSummary, UsageRequest,
} from './types'

export { errorMessage, getBaseUrl, setUnauthorizedHandler } from './client'
export * from './types'

/** Validates a key before it is stored, by sending it explicitly. */
export const fetchMe = (key: string) =>
  http.get<Me>('/api/v1/me', { headers: { 'X-API-Key': key } }).then((r) => r.data)

export const listProjects = () => http.get<Project[]>('/api/v1/projects').then((r) => r.data)
export const getProject = (id: number) => http.get<Project>(`/api/v1/projects/${id}`).then((r) => r.data)
export const createProject = (body: ProjectRequest) => http.post<Project>('/api/v1/projects', body).then((r) => r.data)
export const updateProject = (id: number, body: ProjectRequest) =>
  http.put<Project>(`/api/v1/projects/${id}`, body).then((r) => r.data)
export const deleteProject = (id: number) => http.delete(`/api/v1/projects/${id}`).then(() => undefined)

export const listApiKeys = (id: number) => http.get<ApiKeySummary[]>(`/api/v1/projects/${id}/api-keys`).then((r) => r.data)
export const createApiKey = (id: number, label?: string) =>
  http.post<ApiKeyResponse>(`/api/v1/projects/${id}/api-keys`, label ? { label } : {}).then((r) => r.data)
export const revokeApiKey = (id: number, keyId: number) =>
  http.delete(`/api/v1/projects/${id}/api-keys/${keyId}`).then(() => undefined)

/** Latest 100 runs, newest first, without changes. */
export const listRuns = (projectId: number) =>
  http.get<AnalysisResponse[]>(`/api/v1/projects/${projectId}/analyses`).then((r) => r.data)
export const getRun = (runId: number) => http.get<AnalysisResponse>(`/api/v1/analyses/${runId}`).then((r) => r.data)

/** Authenticated fetch of the report as text; the caller makes a blob. No key ever goes in a URL. */
export const fetchReport = (runId: number, format: 'markdown' | 'json') =>
  http.get<string>(`/api/v1/analyses/${runId}/report`, { params: { format }, responseType: 'text', transformResponse: (d) => d }).then((r) => r.data)

export const listSpecs = (projectId: number) => http.get<SpecSummary[]>(`/api/v1/projects/${projectId}/specs`).then((r) => r.data)
export const getSpec = (projectId: number, specId: number) =>
  http.get<SpecResponse>(`/api/v1/projects/${projectId}/specs/${specId}`).then((r) => r.data)

export const listConsumers = (projectId: number) =>
  http.get<ConsumerResponse[]>(`/api/v1/projects/${projectId}/consumers`).then((r) => r.data)
export const getMatrix = (projectId: number) =>
  http.get<MatrixResponse>(`/api/v1/projects/${projectId}/consumers/matrix`).then((r) => r.data)
export const createConsumer = (projectId: number, body: ConsumerRequest) =>
  http.post<ConsumerResponse>(`/api/v1/projects/${projectId}/consumers`, body).then((r) => r.data)
export const updateConsumer = (id: number, body: ConsumerRequest) =>
  http.put<ConsumerResponse>(`/api/v1/consumers/${id}`, body).then((r) => r.data)
export const deleteConsumer = (id: number) => http.delete(`/api/v1/consumers/${id}`).then(() => undefined)
export const addUsage = (id: number, body: UsageRequest) =>
  http.post<UsageResponse[]>(`/api/v1/consumers/${id}/usages`, body).then((r) => r.data)
export const deleteUsage = (id: number, usageId: number) =>
  http.delete(`/api/v1/consumers/${id}/usages/${usageId}`).then(() => undefined)
