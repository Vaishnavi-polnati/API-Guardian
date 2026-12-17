import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Bootstrap } from './Bootstrap'
import './index.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode><Bootstrap rawApiUrl={import.meta.env.VITE_API_URL} /></StrictMode>,
)
