import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createApiKey, getBaseUrl, listApiKeys, revokeApiKey, updateProject, type ApiKeySummary } from '../api'
import { useAuth } from '../auth/AuthContext'
import { useShowNewKey } from '../components/NewKeyContext'
import { Modal } from '../components/Modal'
import { validateLabel } from '../lib/validate'
import { ProjectForm } from '../components/ProjectForm'
import { Empty, ErrorBox, Loading } from '../components/Status'
import { formatDate, githubUrl } from '../format'
import { useProject } from './ProjectLayout'
import s from '../components/common.module.css'

function Keys({ projectId, admin }: { projectId: number; admin: boolean }) {
  const qc = useQueryClient()
  const q = useQuery({ queryKey: ['apiKeys', projectId], queryFn: () => listApiKeys(projectId) })
  const [label, setLabel] = useState('')
  const [problem, setProblem] = useState<string | null>(null)
  const showKey = useShowNewKey()
  const [toRevoke, setToRevoke] = useState<ApiKeySummary | null>(null)
  const create = useMutation({ mutationFn: (l: string) => createApiKey(projectId, l.trim() || undefined), gcTime: 0,
    // hook-level, so it still runs when the user left the page while the request was pending
    onSuccess: (r) => { showKey({ key: r.key, label: r.label }); void qc.invalidateQueries({ queryKey: ['apiKeys', projectId] }) },
  })
  const revoke = useMutation({
    mutationFn: (id: number) => revokeApiKey(projectId, id),
    onSuccess: () => { setToRevoke(null); void qc.invalidateQueries({ queryKey: ['apiKeys', projectId] }) },
  })
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (create.isPending) return
    const p = validateLabel(label)
    setProblem(p?.message ?? null)
    if (p) return
    create.mutate(label, {
      onSuccess: () => {
        setLabel('')
        create.reset() // the mutation cache must not keep the key
      },
    })
  }
  return (
    <section aria-labelledby="keys-h">
      <h3 id="keys-h" tabIndex={-1}>API keys</h3>
      {q.isPending && <Loading what="API keys" />}
      {q.isError && <ErrorBox error={q.error} />}
      {q.data?.length === 0 && <Empty>No API keys.</Empty>}
      {q.data && q.data.length > 0 && (
        <table className={s.table}>
          <thead><tr><th scope="col">Label</th><th scope="col">Created</th><th scope="col">State</th>{admin && <th scope="col">Actions</th>}</tr></thead>
          <tbody>
            {q.data.map((k) => (
              <tr key={k.id}>
                <th scope="row">{k.label ?? `(no label) #${k.id}`}</th>
                <td><time dateTime={k.createdAt} title={k.createdAt}>{formatDate(k.createdAt)}</time></td>
                <td>{k.revoked ? 'Revoked' : 'Active'}</td>
                {admin && <td>{!k.revoked && <button type="button" onClick={() => { revoke.reset(); setToRevoke(k) }}>Revoke {k.label ?? `key #${k.id}`}</button>}</td>}
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {admin ? (
        <form className={s.form} onSubmit={submit} noValidate>
          <label>New key label (optional)<input value={label} aria-invalid={problem ? true : undefined} aria-describedby={problem ? 'label-err' : undefined} onChange={(e) => setLabel(e.target.value)} /></label>
          {problem && <p role="alert" id="label-err" className={s.error}>{problem}</p>}
          {create.isError && <ErrorBox error={create.error} />}
          <div><button type="submit" disabled={create.isPending}>Create key</button></div>
        </form>
      ) : <p>Only an admin key can create or revoke keys.</p>}
      {toRevoke && (
        <Modal title="Revoke API key" onClose={() => setToRevoke(null)} returnTo="keys-h">
          <p>Revoke {toRevoke.label ?? `key #${toRevoke.id}`}? Anything using it stops working.</p>
          {revoke.isError && <ErrorBox error={revoke.error} />}
          <button type="button" disabled={revoke.isPending} onClick={() => { if (!revoke.isPending) revoke.mutate(toRevoke.id) }}>Confirm revoke</button>{' '}
          <button type="button" onClick={() => setToRevoke(null)}>Cancel</button>
        </Modal>
      )}
    </section>
  )
}

export function Settings() {
  const project = useProject()
  const { me } = useAuth()
  const admin = !!me?.admin
  const qc = useQueryClient()
  const [saved, setSaved] = useState(false)
  const save = useMutation({
    mutationFn: (b: Parameters<typeof updateProject>[1]) => updateProject(project.id, b),
    onSuccess: () => {
      setSaved(true)
      void qc.invalidateQueries({ queryKey: ['project', project.id] })
      void qc.invalidateQueries({ queryKey: ['projects'] })
    },
  })
  const repo = githubUrl(project.repoFullName)
  return (
    <section aria-labelledby="set-h">
      <h2 id="set-h">Settings</h2>
      <section aria-labelledby="proj-h">
        <h3 id="proj-h">Project settings</h3>
        {admin ? (
          <>
            <ProjectForm
              key={`${project.name}|${project.repoFullName}|${project.specPath}|${project.defaultBranch}|${project.failOn}`}
              initial={project} submitLabel="Save settings" pending={save.isPending} error={save.error}
              onSubmit={(b) => { setSaved(false); save.mutate(b) }}
            />
            {saved && <p role="status">Settings saved.</p>}
          </>
        ) : (
          <dl>
            <dt>Name</dt><dd>{project.name}</dd>
            <dt>Repository</dt><dd>{project.repoFullName ?? '-'}</dd>
            <dt>Spec path</dt><dd>{project.specPath}</dd>
            <dt>Default branch</dt><dd>{project.defaultBranch}</dd>
            <dt>Fail on</dt><dd>{project.failOn}</dd>
          </dl>
        )}
        {!admin && <p>Only an admin key can change project settings.</p>}
      </section>
      <Keys projectId={project.id} admin={admin} />
      <section aria-labelledby="gh-h">
        <h3 id="gh-h">GitHub connection</h3>
        <dl>
          <dt>Repository</dt>
          <dd>{repo ? <a href={repo} target="_blank" rel="noopener noreferrer">{project.repoFullName}</a> : 'Not connected (no valid owner/repo set)'}</dd>
          <dt>Webhook URL</dt>
          <dd><code>{getBaseUrl()}/webhooks/github</code></dd>
        </dl>
        <p>Add this URL as a webhook in the repository and set the same secret as the server&apos;s GITHUB_WEBHOOK_SECRET. The secret is never shown here. See docs/github-setup.md in the API Guardian repository.</p>
      </section>
    </section>
  )
}
