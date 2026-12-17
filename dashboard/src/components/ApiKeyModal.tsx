import { useState } from 'react'
import { Modal } from './Modal'
import s from './common.module.css'

/** The key is a prop of this modal only: it is shown once and lives nowhere else (not in the query cache, not in storage). */
export function ApiKeyModal({ apiKey, label, onClose }: { apiKey: string; label: string | null; onClose: () => void }) {
  const [copy, setCopy] = useState<'idle' | 'ok' | 'failed'>('idle')
  const doCopy = async () => {
    try {
      await navigator.clipboard.writeText(apiKey)
      setCopy('ok')
    } catch {
      setCopy('failed')
    }
  }
  return (
    <Modal title="New API key" onClose={onClose} returnTo="keys-h">
      <p>Copy this key now{label ? ` (${label})` : ''}. It is shown only once and cannot be retrieved later.</p>
      <p><code className={s.secret}>{apiKey}</code></p>
      <p role="status">{copy === 'ok' ? 'Copied to the clipboard.' : copy === 'failed' ? 'Could not copy automatically; select the key and copy it by hand.' : ''}</p>
      <button type="button" onClick={doCopy}>Copy key</button>{' '}
      <button type="button" onClick={onClose}>Close</button>
    </Modal>
  )
}
