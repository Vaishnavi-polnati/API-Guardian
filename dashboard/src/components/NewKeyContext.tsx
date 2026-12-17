import { createContext, useContext, useState, type ReactNode } from 'react'
import { ApiKeyModal } from './ApiKeyModal'

interface Shown { key: string; label: string | null }
const Ctx = createContext<((k: Shown) => void) | null>(null)

/**
 * Mounted in the layout so a key created just before the user leaves the Settings page is still shown. The key lives
 * in this state until the modal closes; it is never put in storage, a query key or the query cache.
 */
export function NewKeyProvider({ children }: { children: ReactNode }) {
  const [shown, setShown] = useState<Shown | null>(null)
  return (
    <Ctx.Provider value={setShown}>
      {children}
      {shown && <ApiKeyModal apiKey={shown.key} label={shown.label} onClose={() => setShown(null)} />}
    </Ctx.Provider>
  )
}

export function useShowNewKey() {
  const v = useContext(Ctx)
  if (!v) throw new Error('useShowNewKey outside NewKeyProvider')
  return v
}
