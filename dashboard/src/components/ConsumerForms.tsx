import { useId, useState, type FormEvent } from 'react'
import type { ConsumerRequest, ConsumerResponse, HttpMethod, UsageRequest } from '../api'
import { stripName, validateConsumer, validateUsage, type Problem } from '../lib/validate'
import { ErrorBox } from './Status'
import s from './common.module.css'

const METHODS: HttpMethod[] = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS', 'TRACE']

export function ConsumerForm({ initial, onSubmit, onCancel, error, pending }: {
  initial?: ConsumerResponse
  onSubmit: (b: ConsumerRequest) => void
  onCancel: () => void
  error?: unknown
  pending: boolean
}) {
  const [name, setName] = useState(initial?.name ?? '')
  const [ownerEmail, setOwner] = useState(initial?.ownerEmail ?? '')
  const [description, setDescription] = useState(initial?.description ?? '')
  const [problem, setProblem] = useState<Problem | null>(null)
  const errId = useId()
  const bad = (f: string) => (problem?.field === f ? { 'aria-invalid': true as const, 'aria-describedby': errId } : {})
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (pending) return
    const p = validateConsumer({ name, ownerEmail, description })
    setProblem(p)
    if (!p) onSubmit({ name: stripName(name), ownerEmail: ownerEmail || null, description: description || null })
  }
  return (
    <form className={s.form} onSubmit={submit} noValidate>
      <label>Name<input required maxLength={120} {...bad('name')} value={name} onChange={(e) => setName(e.target.value)} /></label>
      <label>Owner email<input {...bad('ownerEmail')} value={ownerEmail} onChange={(e) => setOwner(e.target.value)} /></label>
      <label>Description<textarea maxLength={2000} {...bad('description')} value={description} onChange={(e) => setDescription(e.target.value)} /></label>
      {problem && <p role="alert" id={errId} className={s.error}>{problem.message}</p>}
      {error != null && <ErrorBox error={error} />}
      <div><button type="submit" disabled={pending}>{initial ? 'Save consumer' : 'Add consumer'}</button> <button type="button" onClick={onCancel}>Cancel</button></div>
    </form>
  )
}

export function UsageForm({ onSubmit, error, pending }: { onSubmit: (b: UsageRequest) => void; error?: unknown; pending: boolean }) {
  const [method, setMethod] = useState<HttpMethod>('GET')
  const [path, setPath] = useState('')
  const [direction, setDirection] = useState('')
  const [fieldsText, setFieldsText] = useState('')
  const [problem, setProblem] = useState<Problem | null>(null)
  const errId = useId()
  const bad = (f: string) => (problem?.field === f ? { 'aria-invalid': true as const, 'aria-describedby': errId } : {})
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (pending) return
    const fields = fieldsText.split('\n').map((f) => f.trim()).filter(Boolean)
    const p = validateUsage({ path, direction, fields })
    setProblem(p)
    if (p) return
    onSubmit(fields.length ? { method, path, direction, fields } : { method, path })
  }
  return (
    <form className={s.form} onSubmit={submit} noValidate>
      <label>Method
        <select value={method} onChange={(e) => setMethod(e.target.value as HttpMethod)}>{METHODS.map((m) => <option key={m}>{m}</option>)}</select>
      </label>
      <label>Path<input {...bad('path')} value={path} placeholder="/pets/{id}" onChange={(e) => setPath(e.target.value)} /></label>
      <label>Direction
        <select {...bad('direction')} value={direction} onChange={(e) => setDirection(e.target.value)}>
          <option value="">None (whole endpoint)</option><option>REQUEST</option><option>RESPONSE</option>
        </select>
      </label>
      <label>Fields (one per line)<textarea {...bad('fields')} value={fieldsText} onChange={(e) => setFieldsText(e.target.value)} /></label>
      {problem && <p role="alert" id={errId} className={s.error}>{problem.message}</p>}
      {error != null && <ErrorBox error={error} />}
      <div><button type="submit" disabled={pending}>Add usage</button></div>
    </form>
  )
}
