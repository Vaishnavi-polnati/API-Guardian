import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { isAxiosError } from 'axios'
import { errorMessage, fetchMe, setUnauthorizedHandler, type Me } from '../api'
import { keyStore } from './keyStore'

interface AuthState {
  me: Me | null
  /** Validates the key with GET /me, stores it in sessionStorage, and throws if it is rejected. */
  signIn: (key: string) => Promise<void>
  signOut: () => void
}

const AuthContext = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [me, setMe] = useState<Me | null>(null)
  // a key from this tab's earlier visit is checked once on load
  const [checking, setChecking] = useState(() => keyStore.get() !== null)
  const [startupError, setStartupError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  const signOut = useCallback(() => {
    keyStore.clear()
    queryClient.clear()
    setMe(null)
  }, [queryClient])

  useEffect(() => {
    setUnauthorizedHandler(signOut)
  }, [signOut])

  useEffect(() => {
    const key = keyStore.get()
    if (!key) return
    let live = true
    fetchMe(key)
      .then((m) => live && setMe(m))
      .catch((e: unknown) => {
        if (!live) return
        // only a 401 means the key is bad; a 503 or a network error keeps it and offers Retry
        if (isAxiosError(e) && e.response?.status === 401) signOut()
        else setStartupError(errorMessage(e))
      })
      .finally(() => live && setChecking(false))
    return () => {
      live = false
    }
  }, [signOut, attempt])

  const signIn = useCallback(async (key: string) => {
    const m = await fetchMe(key)
    keyStore.set(key)
    setMe(m)
  }, [])

  const value = useMemo(() => ({ me, signIn, signOut }), [me, signIn, signOut])
  if (checking) return <p role="status" aria-live="polite">Checking your session...</p>
  if (startupError) {
    return (
      <main>
        <h1>Cannot reach API Guardian</h1>
        <p role="alert">{startupError}</p>
        <button type="button" onClick={() => { setStartupError(null); setChecking(true); setAttempt((a) => a + 1) }}>Retry</button>{' '}
        <button type="button" onClick={() => { signOut(); setStartupError(null) }}>Sign out</button>
      </main>
    )
  }
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth outside AuthProvider')
  return ctx
}
