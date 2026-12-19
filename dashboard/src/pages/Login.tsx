import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate } from 'react-router-dom'
import { isAxiosError } from 'axios'
import { errorMessage } from '../api'
import { useAuth } from '../auth/AuthContext'
import s from '../components/common.module.css'

export function Login() {
  const { me, signIn } = useAuth()
  const navigate = useNavigate()
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/'
  const [key, setKey] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  if (me) return <Navigate to={from} replace />

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await signIn(key.trim())
      navigate(from, { replace: true })
    } catch (err) {
      setError(isAxiosError(err) && err.response?.status === 401 ? 'That API key was not accepted.' : errorMessage(err))
    } finally {
      setBusy(false)
    }
  }
  return (
    <div className={s.login}>
      <aside className={s.pitch} aria-label="About API Guardian">
        <p>Know what breaks before your users do.</p>
        <ul>
          <li><span className={`${s.badge} ${s.BREAKING}`}>BREAKING</span> Existing clients will fail</li>
          <li><span className={`${s.badge} ${s.RISKY}`}>RISKY</span> Some clients may fail</li>
          <li><span className={`${s.badge} ${s.SAFE}`}>SAFE</span> Nothing to worry about</li>
        </ul>
      </aside>
      <main className={s.door}>
      <h1>Sign in to API Guardian</h1>
      <form className={s.form} onSubmit={submit}>
        <label>API key
          <input type="password" autoComplete="off" required value={key} onChange={(e) => setKey(e.target.value)} />
        </label>
        {error && <p role="alert" className={s.error}>{error}</p>}
        <button type="submit" disabled={busy || !key.trim()}>Sign in</button>
      </form>
      </main>
    </div>
  )
}
