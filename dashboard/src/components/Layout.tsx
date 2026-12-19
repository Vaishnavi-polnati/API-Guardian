import { Link, NavLink, Outlet, useMatch } from 'react-router-dom'
import { NewKeyProvider } from './NewKeyContext'
import { useAuth } from '../auth/AuthContext'
import { parseId } from '../format'
import s from './common.module.css'

/** Add a section here and a route in App.tsx. */
const SECTIONS = [
  { to: '', label: 'Overview', end: true },
  { to: '/specs', label: 'Specs' },
  { to: '/consumers', label: 'Consumers' },
  { to: '/matrix', label: 'Matrix' },
  { to: '/settings', label: 'Settings' },
]

export function Layout() {
  const { me, signOut } = useAuth()
  const id = parseId(useMatch('/projects/:id/*')?.params.id)
  return (
    <div className={s.shell}>
      <a href="#main" className="skip">Skip to content</a>
      <header className={s.side}>
        <Link to="/" className={s.brand}>API Guardian</Link>
        <NavLink to="/" end className={s.navLink}>All projects</NavLink>
        {Number.isInteger(id) && (
          <nav aria-label="Project" className={s.tabs}>
            {SECTIONS.map((t) => <NavLink key={t.label} to={`/projects/${id}${t.to}`} end={t.end}>{t.label}</NavLink>)}
          </nav>
        )}
        <nav aria-label="Account" className={s.account}>
          <span>{me?.admin ? 'Admin' : `Project ${me?.projectId}`}</span>
          <button type="button" onClick={signOut}>Sign out</button>
        </nav>
      </header>
      <main id="main" className={s.page}><NewKeyProvider><Outlet /></NewKeyProvider></main>
    </div>
  )
}
