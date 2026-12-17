/** Digits only and a safe integer, else NaN: 1e3, 0x1F and 1.0 are not ids. */
export const parseId = (v: string | null | undefined) => (v != null && /^\d+$/.test(v) && Number.isSafeInteger(Number(v)) ? Number(v) : NaN)

export const formatDate = (iso: string) => new Date(iso).toLocaleString()

export const methodPath = (method: string | null, path: string) => (method ? `${method} ${path}` : path)

/** Only a validated owner/repo becomes a GitHub link. */
const REPO = /^[\w.-]+\/[\w.-]+$/
export function githubUrl(repoFullName: string | null): string | null {
  if (!repoFullName || !REPO.test(repoFullName) || repoFullName.split('/').some((p) => p === '.' || p === '..')) return null
  return `https://github.com/${repoFullName}`
}

export const runResult = (passed: boolean | null): 'Passed' | 'Failed' | 'Unknown' =>
  passed === null ? 'Unknown' : passed ? 'Passed' : 'Failed'
