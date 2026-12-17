import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { BrowserRouter } from 'react-router-dom'
import { setBaseUrl } from './api/client'
import { AuthProvider } from './auth/AuthContext'
import { resolveApiUrl } from './config'
import { App } from './App'

const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } } })

export function Bootstrap({ rawApiUrl }: { rawApiUrl: string | undefined }) {
  const cfg = resolveApiUrl(rawApiUrl)
  if (!cfg.ok) {
    return (
      <main>
        <h1>Dashboard configuration error</h1>
        <p role="alert">{cfg.error} Set a valid VITE_API_URL and rebuild.</p>
      </main>
    )
  }
  setBaseUrl(cfg.url)
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider><App /></AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  )
}
