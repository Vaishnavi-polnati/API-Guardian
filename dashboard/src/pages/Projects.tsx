import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createProject, deleteProject, getProject, listProjects, listRuns, type Project } from '../api'
import { useAuth } from '../auth/AuthContext'
import { errorMessage } from '../api'
import { formatDate, githubUrl, runResult } from '../format'
import { Empty, ErrorBox, Loading } from '../components/Status'
import { Modal } from '../components/Modal'
import { ProjectForm } from '../components/ProjectForm'
import { ResultBadge } from '../components/ResultBadge'
import s from '../components/common.module.css'

function Sparkline({ values }: { values: number[] }) {
  const max = Math.max(1, ...values)
  const pts = values.map((v, i) => `${(i / Math.max(1, values.length - 1)) * 100},${46 - (v / max) * 42}`).join(' ')
  return <svg className={s.spark} viewBox="0 0 100 48" preserveAspectRatio="none" role="img" aria-label={`Breaking changes, last ${values.length} runs: ${values.join(', ')}`}><polygon points={`0,48 ${pts} 100,48`} fill="currentColor" opacity="0.14" /><polyline points={pts} fill="none" stroke="currentColor" strokeWidth="2" vectorEffect="non-scaling-stroke" /></svg>
}

function ProjectCard({ project, admin, onDelete }: { project: Project; admin: boolean; onDelete: (p: Project) => void }) {
  // note: one runs request per card (N+1); fine for the handful of projects an admin has
  const runs = useQuery({ queryKey: ['runs', project.id], queryFn: () => listRuns(project.id) })
  const last = runs.data?.[0]
  const repo = githubUrl(project.repoFullName)
  return (
    <li className={`${s.card} ${s.project}`} data-result={last ? runResult(last.passed) : undefined}>
      <h2><Link to={`/projects/${project.id}`}>{project.name}</Link></h2>
      <div>{repo ? <a href={repo} target="_blank" rel="noopener noreferrer">{project.repoFullName}</a> : 'No repository'}</div>
      <div>Spec: <code>{project.specPath}</code> | Fail on: {project.failOn}</div>
      <div>
        Last run:{' '}
        {runs.isPending ? 'loading...' : runs.isError ? <span role="alert">Could not load runs: {errorMessage(runs.error)}</span> : last ? (
          <><ResultBadge passed={last.passed} /> <span className={last.summary.breaking ? s.red : undefined}>{last.summary.breaking} breaking</span> <time dateTime={last.createdAt} title={last.createdAt}>{formatDate(last.createdAt)}</time></>
        ) : 'none yet'}
      </div>
      {runs.data && runs.data.length > 1 && <Sparkline values={[...runs.data].slice(0, 10).reverse().map((r) => r.summary.breaking)} />}
      {admin && <button type="button" onClick={() => onDelete(project)}>Delete {project.name}</button>}
    </li>
  )
}

export function Projects() {
  const { me } = useAuth()
  const admin = !!me?.admin
  const qc = useQueryClient()
  const [creating, setCreating] = useState(false)
  const [toDelete, setToDelete] = useState<Project | null>(null)
  const projects = useQuery({
    queryKey: ['projects', admin ? 'all' : me?.projectId],
    queryFn: async () => (admin ? listProjects() : [await getProject(me!.projectId!)]),
  })
  const create = useMutation({
    mutationFn: createProject,
    onSuccess: () => { setCreating(false); void qc.invalidateQueries({ queryKey: ['projects'] }) },
  })
  const remove = useMutation({
    mutationFn: (id: number) => deleteProject(id),
    onSuccess: () => { setToDelete(null); void qc.invalidateQueries({ queryKey: ['projects'] }) },
  })
  return (
    <>
      <h1>Projects</h1>
      {admin && <button type="button" onClick={() => { create.reset(); setCreating(true) }}>New project</button>}
      {projects.isPending && <Loading what="projects" />}
      {projects.isError && <ErrorBox error={projects.error} />}
      {projects.data?.length === 0 && <Empty>No projects yet.</Empty>}
      <ul className={s.cards}>
        {projects.data?.map((p) => <ProjectCard key={p.id} project={p} admin={admin} onDelete={(x) => { remove.reset(); setToDelete(x) }} />)}
      </ul>
      {creating && (
        <Modal title="New project" onClose={() => setCreating(false)}>
          <ProjectForm onSubmit={(b) => create.mutate(b)} onCancel={() => setCreating(false)} error={create.error} pending={create.isPending} />
        </Modal>
      )}
      {toDelete && (
        <Modal title="Delete project" onClose={() => setToDelete(null)}>
          <p>Delete {toDelete.name} and all its runs, specs and consumers?</p>
          {remove.isError && <ErrorBox error={remove.error} />}
          <button type="button" disabled={remove.isPending} onClick={() => { if (!remove.isPending) remove.mutate(toDelete.id) }}>Confirm delete</button>{' '}
          <button type="button" onClick={() => setToDelete(null)}>Cancel</button>
        </Modal>
      )}
    </>
  )
}
