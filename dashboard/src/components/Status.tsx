import { errorMessage } from '../api'
import s from './common.module.css'

export const Loading = ({ what = 'data' }: { what?: string }) => (
  <p role="status" aria-live="polite">Loading {what}...</p>
)

export const ErrorBox = ({ error }: { error: unknown }) => (
  <p role="alert" className={s.error}>{errorMessage(error)}</p>
)

export const Empty = ({ children }: { children: string }) => <p role="status">{children}</p>
