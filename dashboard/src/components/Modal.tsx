import { useEffect, useRef, useState, type ReactNode } from 'react'
import s from './common.module.css'

function focusStable(id?: string) {
  const el = (id ? document.getElementById(id) : null) ?? document.querySelector<HTMLElement>('main h2')
  if (el) {
    el.setAttribute('tabindex', '-1')
    el.focus()
  }
}

/**
 * Native dialog: modal, focus trap and Escape come with showModal(). On close focus goes back to the opener; when
 * the opener is gone or disabled (a deleted row, a button disabled while pending) or `returnTo` names a heading
 * id, it goes to that stable heading, else to the page's first h2.
 */
export function Modal({ title, onClose, children, returnTo }: { title: string; onClose: () => void; children: ReactNode; returnTo?: string }) {
  const ref = useRef<HTMLDialogElement>(null)
  const [opener] = useState(() => document.activeElement as HTMLElement | null)
  useEffect(() => {
    const d = ref.current
    if (d && !d.open) {
      if (typeof d.showModal === 'function') d.showModal()
      else d.setAttribute('open', '')
    }
    return () => {
      const usable = opener && opener !== document.body && opener.isConnected && !(opener as HTMLButtonElement).disabled
      if (usable && !returnTo) opener.focus()
      else focusStable(returnTo)
    }
  }, [opener, returnTo])
  return (
    <dialog ref={ref} className={s.modal} aria-label={title} onClose={onClose} onCancel={onClose}>
      <h2>{title}</h2>
      {children}
    </dialog>
  )
}
