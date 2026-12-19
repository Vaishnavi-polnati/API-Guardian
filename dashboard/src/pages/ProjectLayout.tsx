import { Outlet, useOutletContext, useParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { getProject, type Project } from '../api'
import { githubUrl, parseId } from '../format'
import { ErrorBox, Loading } from '../components/Status'
import { NotFound } from './NotFound'
import s from '../components/common.module.css'

/** The section links are in Layout's sidebar; pages read the project with useProject(). */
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
      <p className={s.repo}>{repo ? <a href={repo} target="_blank" rel="noopener noreferrer">{q.data.repoFullName}</a> : null} <code>{q.data.specPath}</code></p>
      <Outlet context={q.data} />
    </>
  )
}
