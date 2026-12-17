import { useId, useState, type FormEvent } from 'react'
import type { FailOn, ProjectRequest } from '../api'
import { validateProject, type Problem } from '../lib/validate'
import { ErrorBox } from './Status'
import s from './common.module.css'

export function ProjectForm({ onSubmit, onCancel, error, pending = false, initial, submitLabel = 'Create project' }: {
  pending?: boolean
  onSubmit: (body: ProjectRequest) => void
  onCancel?: () => void
  error?: unknown
  initial?: ProjectRequest
  submitLabel?: string
}) {
  const [name, setName] = useState(initial?.name ?? '')
  const [repo, setRepo] = useState(initial?.repoFullName ?? '')
  const [specPath, setSpecPath] = useState(initial?.specPath ?? 'openapi.yaml')
  const [branch, setBranch] = useState(initial?.defaultBranch ?? 'main')
  const [failOn, setFailOn] = useState<FailOn>(initial?.failOn ?? 'BREAKING')
  const [problem, setProblem] = useState<Problem | null>(null)
  const errId = useId()
  const bad = (f: string) => (problem?.field === f ? { 'aria-invalid': true as const, 'aria-describedby': errId } : {})
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (pending) return
    const p = validateProject({ name, repo: repo.trim(), specPath, branch })
    setProblem(p)
    if (p) return
    onSubmit({ name: name.trim(), repoFullName: repo.trim() || null, specPath, defaultBranch: branch, failOn })
  }
  return (
    <form className={s.form} onSubmit={submit} noValidate>
      <label>Name<input required maxLength={120} {...bad('name')} value={name} onChange={(e) => setName(e.target.value)} /></label>
      <label>Repository (owner/repo)
        <input {...bad('repo')} value={repo} onChange={(e) => setRepo(e.target.value)} />
      </label>
      <label>Spec path<input required {...bad('specPath')} value={specPath} onChange={(e) => setSpecPath(e.target.value)} /></label>
      <label>Default branch<input required {...bad('branch')} value={branch} onChange={(e) => setBranch(e.target.value)} /></label>
      <label>Fail on
        <select value={failOn} onChange={(e) => setFailOn(e.target.value as FailOn)}>
          <option>BREAKING</option><option>RISKY</option><option>NONE</option>
        </select>
      </label>
      {problem && <p role="alert" id={errId} className={s.error}>{problem.message}</p>}
      {error != null && <ErrorBox error={error} />}
      <div><button type="submit" disabled={pending}>{submitLabel}</button>{onCancel && <> <button type="button" onClick={onCancel}>Cancel</button></>}</div>
    </form>
  )
}
