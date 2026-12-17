import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  addUsage, createConsumer, deleteConsumer, deleteUsage, listConsumers, updateConsumer, type ConsumerResponse,
} from '../api'
import { ConsumerForm, UsageForm } from '../components/ConsumerForms'
import { Modal } from '../components/Modal'
import { Empty, ErrorBox, Loading } from '../components/Status'
import { useProjectId } from './ProjectLayout'
import s from '../components/common.module.css'

type Dialog = { kind: 'new' } | { kind: 'edit' | 'usages' | 'delete'; id: number }

function UsagesDialog({ consumer, onClose }: { consumer: ConsumerResponse; onClose: () => void }) {
  const qc = useQueryClient()
  const refresh = () => Promise.all([
    qc.invalidateQueries({ queryKey: ['consumers', consumer.projectId] }),
    qc.invalidateQueries({ queryKey: ['matrix', consumer.projectId] }),
  ])
  const [formKey, setFormKey] = useState(0) // a new key empties the usage form after a successful add
  const add = useMutation({ mutationFn: (b: Parameters<typeof addUsage>[1]) => addUsage(consumer.id, b), onSuccess: refresh })
  const remove = useMutation({ mutationFn: (uid: number) => deleteUsage(consumer.id, uid), onSuccess: refresh })
  return (
    <Modal title={`Usages of ${consumer.name}`} onClose={onClose}>
      {consumer.usages.length === 0 ? <Empty>No usages registered.</Empty> : (
        <table className={s.table}>
          <thead><tr><th scope="col">Method</th><th scope="col">Path</th><th scope="col">Direction</th><th scope="col">Field</th><th scope="col">Actions</th></tr></thead>
          <tbody>
            {consumer.usages.map((u) => (
              <tr key={u.id}>
                <td>{u.method}</td><td>{u.path}</td><td>{u.direction ?? 'whole endpoint'}</td><td>{u.fieldPath ?? '-'}</td>
                <td><button type="button" disabled={remove.isPending} onClick={() => remove.mutate(u.id)}>Remove usage {u.method} {u.path}{u.fieldPath ? ` ${u.fieldPath}` : ''}</button></td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {remove.isError && <ErrorBox error={remove.error} />}
      <h3>Add usage</h3>
      <UsageForm key={formKey} onSubmit={(b) => add.mutate(b, { onSuccess: () => setFormKey((k) => k + 1) })} error={add.error} pending={add.isPending} />
      <p><button type="button" onClick={onClose}>Close</button></p>
    </Modal>
  )
}

export function Consumers() {
  const projectId = useProjectId()
  const qc = useQueryClient()
  const q = useQuery({ queryKey: ['consumers', projectId], queryFn: () => listConsumers(projectId) })
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const done = () => {
    setDialog(null)
    void qc.invalidateQueries({ queryKey: ['consumers', projectId] })
    void qc.invalidateQueries({ queryKey: ['matrix', projectId] })
  }
  const create = useMutation({ mutationFn: (b: Parameters<typeof createConsumer>[1]) => createConsumer(projectId, b), onSuccess: done })
  const update = useMutation({ mutationFn: (v: { id: number; b: Parameters<typeof updateConsumer>[1] }) => updateConsumer(v.id, v.b), onSuccess: done })
  const remove = useMutation({ mutationFn: (id: number) => deleteConsumer(id), onSuccess: done })
  const open = (d: Dialog) => { create.reset(); update.reset(); remove.reset(); setDialog(d) }
  const target = dialog && dialog.kind !== 'new' ? q.data?.find((c) => c.id === dialog.id) : undefined
  return (
    <section aria-labelledby="cons-h">
      <h2 id="cons-h" tabIndex={-1}>Consumers</h2>
      <p><button type="button" onClick={() => open({ kind: 'new' })}>Add consumer</button> (up to 200 consumers and 5,000 usages per project)</p>
      {q.isPending && <Loading what="consumers" />}
      {q.isError && <ErrorBox error={q.error} />}
      {q.data?.length === 0 && <Empty>No consumers registered yet.</Empty>}
      {q.data && q.data.length > 0 && (
        <table className={s.table}>
          <thead><tr><th scope="col">Name</th><th scope="col">Owner</th><th scope="col">Description</th><th scope="col">Usages</th><th scope="col">Actions</th></tr></thead>
          <tbody>
            {q.data.map((c) => (
              <tr key={c.id}>
                <th scope="row">{c.name}</th>
                <td>{c.ownerEmail ?? '-'}</td>
                <td>{c.description ?? '-'}</td>
                <td>{c.usages.length} {c.usages.length === 1 ? 'usage' : 'usages'}</td>
                <td>
                  <button type="button" onClick={() => open({ kind: 'edit', id: c.id })}>Edit {c.name}</button>{' '}
                  <button type="button" onClick={() => open({ kind: 'usages', id: c.id })}>Usages of {c.name}</button>{' '}
                  <button type="button" onClick={() => open({ kind: 'delete', id: c.id })}>Delete {c.name}</button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {dialog?.kind === 'new' && (
        <Modal title="Add consumer" onClose={() => setDialog(null)}>
          <ConsumerForm onSubmit={(b) => create.mutate(b)} onCancel={() => setDialog(null)} error={create.error} pending={create.isPending} />
        </Modal>
      )}
      {dialog?.kind === 'edit' && target && (
        <Modal title={`Edit ${target.name}`} onClose={() => setDialog(null)}>
          <ConsumerForm initial={target} onSubmit={(b) => update.mutate({ id: target.id, b })} onCancel={() => setDialog(null)} error={update.error} pending={update.isPending} />
        </Modal>
      )}
      {dialog?.kind === 'usages' && target && <UsagesDialog consumer={target} onClose={() => setDialog(null)} />}
      {dialog?.kind === 'delete' && target && (
        <Modal title="Delete consumer" onClose={() => setDialog(null)} returnTo="cons-h">
          <p>Delete {target.name} and its {target.usages.length} registered usages?</p>
          {remove.isError && <ErrorBox error={remove.error} />}
          <button type="button" disabled={remove.isPending} onClick={() => { if (!remove.isPending) remove.mutate(target.id) }}>Confirm delete</button>{' '}
          <button type="button" onClick={() => setDialog(null)}>Cancel</button>
        </Modal>
      )}
    </section>
  )
}
