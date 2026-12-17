import { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { errorMessage, http, setUnauthorizedHandler } from '../api/client'
import { keyStore } from '../auth/keyStore'

const original = http.defaults.adapter
afterEach(() => { http.defaults.adapter = original })

describe('http client', () => {
  it('sends X-API-Key from sessionStorage', async () => {
    keyStore.set('k1')
    let seen: string | undefined
    http.defaults.adapter = async (config: InternalAxiosRequestConfig) => {
      seen = config.headers.get('X-API-Key') as string
      return { data: {}, status: 200, statusText: 'OK', headers: {}, config }
    }
    await http.get('/x')
    expect(seen).toBe('k1')
  })

  it('on 401 clears the key and calls the handler', async () => {
    keyStore.set('k1')
    const handler = vi.fn()
    setUnauthorizedHandler(handler)
    http.defaults.adapter = async (config) => {
      throw new AxiosError('no', '401', config, null, { status: 401, statusText: '', headers: {}, config, data: {} })
    }
    await expect(http.get('/x')).rejects.toBeTruthy()
    expect(keyStore.get()).toBeNull()
    expect(handler).toHaveBeenCalledOnce()
  })

  it('uses the server message and never a stack', () => {
    const err = new AxiosError('boom', '400', undefined, null, {
      status: 400, statusText: '', headers: {}, config: {} as InternalAxiosRequestConfig, data: { message: 'name must not be blank' },
    })
    expect(errorMessage(err)).toBe('name must not be blank')
    expect(errorMessage(new AxiosError('net'))).toBe('Cannot reach the server.')
    const text = new AxiosError('boom', '400', undefined, null, {
      status: 400, statusText: '', headers: {}, config: {} as InternalAxiosRequestConfig, data: '{"message":"Unknown report format"}',
    })
    expect(errorMessage(text)).toBe('Unknown report format')
  })
})
