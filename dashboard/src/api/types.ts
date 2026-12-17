// Mirrors the server DTO records and core enums exactly. Instants are ISO-8601 strings.
export type Severity = 'BREAKING' | 'RISKY' | 'SAFE'
export type Direction = 'REQUEST' | 'RESPONSE' | 'NONE'
export type HttpMethod = 'GET' | 'PUT' | 'POST' | 'DELETE' | 'OPTIONS' | 'HEAD' | 'PATCH' | 'TRACE'
export type FailOn = 'BREAKING' | 'RISKY' | 'NONE'
export type Bump = 'NONE' | 'PATCH' | 'MINOR' | 'MAJOR'
export type RunStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'FAILED'

export type ChangeType =
  | 'PATH_REMOVED' | 'PATH_ADDED' | 'OPERATION_REMOVED' | 'OPERATION_ADDED' | 'OPERATION_DEPRECATED'
  | 'OPERATION_UNDEPRECATED' | 'OPERATION_ID_CHANGED' | 'DOC_CHANGED'
  | 'PARAM_ADDED_REQUIRED' | 'PARAM_ADDED_OPTIONAL' | 'PARAM_REMOVED' | 'PARAM_BECAME_REQUIRED'
  | 'PARAM_BECAME_OPTIONAL' | 'PARAM_LOCATION_CHANGED'
  | 'REQUEST_BODY_ADDED' | 'REQUEST_BODY_ADDED_REQUIRED' | 'REQUEST_BODY_REMOVED'
  | 'REQUEST_BODY_BECAME_REQUIRED' | 'REQUEST_BODY_BECAME_OPTIONAL'
  | 'MEDIA_TYPE_ADDED' | 'MEDIA_TYPE_REMOVED'
  | 'RESPONSE_STATUS_ADDED' | 'RESPONSE_STATUS_REMOVED' | 'RESPONSE_SUCCESS_STATUS_REMOVED'
  | 'TYPE_CHANGED' | 'FORMAT_CHANGED' | 'NULLABLE_ADDED' | 'NULLABLE_REMOVED' | 'DEFAULT_CHANGED'
  | 'ENUM_VALUE_ADDED' | 'ENUM_VALUE_REMOVED' | 'CONSTRAINT_TIGHTENED' | 'CONSTRAINT_LOOSENED'
  | 'PROPERTY_ADDED_REQUIRED' | 'PROPERTY_ADDED_OPTIONAL' | 'PROPERTY_REMOVED' | 'PROPERTY_REMOVED_STRICT'
  | 'PROPERTY_BECAME_REQUIRED' | 'PROPERTY_BECAME_OPTIONAL'
  | 'COMPOSITION_MEMBER_ADDED' | 'COMPOSITION_MEMBER_REMOVED'
  | 'SECURITY_REQUIREMENT_ADDED' | 'SECURITY_REQUIREMENT_REMOVED' | 'SECURITY_SCOPE_ADDED'

export interface Change {
  type: ChangeType
  severity: Severity
  direction: Direction
  method: HttpMethod | null // null for path-level changes
  path: string
  location: string | null
  fieldPath: string | null
  oldValue: string | null
  newValue: string | null
  message: string
  affectedConsumers: string[] | null
}

export interface Me { admin: boolean; projectId: number | null }

export interface Summary { breaking: number; risky: number; safe: number }

/** `changes` is absent from the history list. */
export interface AnalysisResponse {
  runId: number
  status: RunStatus
  passed: boolean | null
  suggestedBump: Bump | null
  suggestedVersion: string | null
  prNumber: number | null
  createdAt: string
  summary: Summary
  warnings: string[]
  baseSpecId: number | null
  headSpecId: number | null
  changes?: Change[]
}

export interface Project {
  id: number
  name: string
  repoFullName: string | null
  specPath: string
  defaultBranch: string
  failOn: FailOn
  createdAt: string
}

export interface ProjectRequest {
  name: string
  repoFullName?: string | null
  specPath?: string
  defaultBranch?: string
  failOn?: FailOn
}

export interface ApiKeyResponse { id: number; key: string; label: string | null; createdAt: string }
export interface ApiKeySummary { id: number; label: string | null; createdAt: string; revoked: boolean }

export interface SpecSummary {
  id: number
  versionLabel: string | null
  specHash: string
  branch: string | null
  gitSha: string | null
  createdAt: string
}
/** SpecSummary fields are unwrapped; content only when reading one version, warnings only on upload. */
export interface SpecResponse extends SpecSummary { content?: string; warnings?: string[] }

export interface UsageResponse { id: number; method: string; path: string; direction: string | null; fieldPath: string | null }
export interface UsageRequest { method: string; path: string; direction?: string | null; fields?: string[] }
export interface ConsumerResponse {
  id: number
  projectId: number
  name: string
  ownerEmail: string | null
  description: string | null
  createdAt: string
  usages: UsageResponse[]
}
export interface ConsumerRequest { name: string; ownerEmail?: string | null; description?: string | null }

export interface MatrixUse { name: string; direction: string | null; fields: string[] }
export interface MatrixResponse {
  consumers: { id: number; name: string }[]
  endpoints: { method: string; path: string; consumers: MatrixUse[] }[]
}

/** Body of every server error. */
export interface ApiError {
  timestamp: string
  status: number
  error: string
  message: string
  path: string
}
