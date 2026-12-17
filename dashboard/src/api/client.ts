import axios, { isAxiosError } from 'axios'
import { keyStore } from '../auth/keyStore'
import type { ApiError } from './types'

export const http = axios.create({ timeout: 30000 })

let onUnauthorized: () => void = () => {}
export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler
}

http.interceptors.request.use((config) => {
  const key = keyStore.get()
  if (key && !config.headers.has('X-API-Key')) config.headers.set('X-API-Key', key)
  return config
})

http.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (isAxiosError(error) && error.response?.status === 401) {
      keyStore.clear()
      onUnauthorized()
    }
    return Promise.reject(error)
  },
)

/** A message for the user from the server error body; never a stack or a header. */
export function errorMessage(error: unknown): string {
  if (isAxiosError(error)) {
    let data: unknown = error.response?.data
    if (typeof data === 'string') {
      try { data = JSON.parse(data) } catch { data = undefined } // report downloads come back as text
    }
    const body = data as Partial<ApiError> | undefined
    if (body && typeof body.message === 'string' && body.message) return body.message
    if (!error.response) return 'Cannot reach the server.'
    return `Request failed (${error.response.status}).`
  }
  return 'Something went wrong.'
}

export function setBaseUrl(url: string) {
  http.defaults.baseURL = url
}

export const getBaseUrl = () => http.defaults.baseURL ?? ''
