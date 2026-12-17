import { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { http } from '../api/client'
import { keyStore } from '../auth/keyStore'
import { renderApp } from './utils'

const original = http.defaults.adapter
afterEach(() => { http.defaults.adapter = original })

// real axios client and interceptors; only the adapter (the network) is faked
describe('401 from any call', () => {
  it('signs out, empties storage and cache and lands on /login', async () => {
    http.defaults.adapter = async (config: InternalAxiosRequestConfig) => {
      if (config.url === '/api/v1/me') return { data: { admin: true, projectId: null }, status: 200, statusText: 'OK', headers: {}, config }
      throw new AxiosError('no', '401', config, null, { status: 401, statusText: '', headers: {}, config, data: { message: 'bad' } })
    }
    const { client } = renderApp('/', 'k')
    expect(await screen.findByLabelText('API key')).toBeInTheDocument()
    await waitFor(() => expect(client.getQueryCache().getAll()).toHaveLength(0))
    expect(keyStore.get()).toBeNull()
    expect(sessionStorage.length).toBe(0)
  })
})
