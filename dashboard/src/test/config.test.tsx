import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Bootstrap } from '../Bootstrap'
import { resolveApiUrl } from '../config'

describe('VITE_API_URL', () => {
  it('defaults and accepts http(s)', () => {
    expect(resolveApiUrl(undefined)).toEqual({ ok: true, url: 'http://localhost:8080' })
    expect(resolveApiUrl('https://api.example.com/')).toEqual({ ok: true, url: 'https://api.example.com' })
  })
  it.each(['javascript:alert(1)', 'ftp://x.com', 'not a url', 'https://u:p@x.com'])('rejects %s', (v) => {
    expect(resolveApiUrl(v).ok).toBe(false)
  })
  it('shows a clear screen instead of the app', () => {
    render(<Bootstrap rawApiUrl="javascript:alert(1)" />)
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(/configuration error/i)
    expect(screen.getByRole('alert')).toHaveTextContent('VITE_API_URL')
  })
})
