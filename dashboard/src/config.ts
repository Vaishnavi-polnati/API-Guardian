export const DEFAULT_API_URL = 'http://localhost:8080'

export type ApiUrlResult = { ok: true; url: string } | { ok: false; error: string }

/** VITE_API_URL must be an absolute http(s) URL; the key is only ever sent there. */
export function resolveApiUrl(raw: string | undefined): ApiUrlResult {
  const value = (raw ?? '').trim() || DEFAULT_API_URL
  let parsed: URL
  try {
    parsed = new URL(value)
  } catch {
    return { ok: false, error: 'VITE_API_URL is not a valid URL.' }
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return { ok: false, error: 'VITE_API_URL must start with http:// or https://.' }
  }
  if (parsed.username || parsed.password) {
    return { ok: false, error: 'VITE_API_URL must not contain credentials.' }
  }
  return { ok: true, url: parsed.origin + parsed.pathname.replace(/\/+$/, '') }
}
