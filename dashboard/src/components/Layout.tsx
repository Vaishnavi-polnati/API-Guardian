import { Link, Outlet } from 'react-router-dom'
import { NewKeyProvider } from './NewKeyContext'
import { useAuth } from '../auth/AuthContext'
import s from './common.module.css'

export function Layout() {
  const { me, signOut } = useAuth()
  return (
    <>
      <a href="#main" className="skip">Skip to content</a>
      <header className={s.header}>
        <Link to="/"><strong>API Guardian</strong></Link>
        <nav aria-label="Account">
          <span>{me?.admin ? 'Admin' : `Project ${me?.projectId}`}</span>{' '}
          <button type="button" onClick={signOut}>Sign out</button>
        </nav>
      </header>
      <main id="main" className={s.page}><NewKeyProvider><Outlet /></NewKeyProvider></main>
    </>
  )
}
