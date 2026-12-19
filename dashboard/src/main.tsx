import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Bootstrap } from './Bootstrap'
import '@fontsource-variable/schibsted-grotesk'
import '@fontsource-variable/jetbrains-mono'
import './index.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode><Bootstrap rawApiUrl={import.meta.env.VITE_API_URL} /></StrictMode>,
)
