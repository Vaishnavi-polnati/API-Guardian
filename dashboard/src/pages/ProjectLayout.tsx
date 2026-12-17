import { NavLink, Outlet, useOutletContext, useParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { getProject, type Project } from '../api'
import { githubUrl, parseId } from '../format'
import { ErrorBox, Loading } from '../components/Status'
import { NotFound } from './NotFound'
import s from '../components/common.module.css'

/** Add a tab here and a route in App.tsx; pages read the project with useProject(). */
const TABS = [
  { to: '', label: 'Overview', end: true },
  { to: 'specs', label: 'Specs' },
  { to: 'consumers', label: 'Consumers' },
  { to: 'matrix', label: 'Matrix' },
  { to: 'settings', label: 'Settings' },
]

export const useProject = () => useOutletContext<Project>()
export const useProjectId = () => parseId(useParams().id)

export function ProjectLayout() {
  const id = useProjectId()
  const q = useQuery({ queryKey: ['project', id], queryFn: () => getProject(id), enabled: Number.isInteger(id) })
  if (!Number.isInteger(id)) return <NotFound />
  if (q.isPending) return <Loading what="project" />
  if (q.isError) return <ErrorBox error={q.error} />
  const repo = githubUrl(q.data.repoFullName)
  return (
    <>
      <h1>{q.data.name}</h1>
      <p>{repo ? <a href={repo} target="_blank" rel="noopener noreferrer">{q.data.repoFullName}</a> : null} <code>{q.data.specPath}</code></p>
      <nav aria-label="Project" className={s.tabs}>
        {TABS.map((t) => <NavLink key={t.label} to={t.to} end={t.end}>{t.label}</NavLink>)}
      </nav>
      <Outlet context={q.data} />
    </>
  )
}
