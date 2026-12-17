import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { Layout } from './components/Layout'
import { RequireAuth } from './components/RequireAuth'
import { Login } from './pages/Login'
import { Consumers } from './pages/Consumers'
import { Matrix } from './pages/Matrix'
import { Settings } from './pages/Settings'
import { SpecDiff } from './pages/SpecDiff'
import { SpecHistory } from './pages/SpecHistory'
import { ProjectLayout } from './pages/ProjectLayout'
import { NotFound } from './pages/NotFound'
import { Projects } from './pages/Projects'
import { RunDetails } from './pages/RunDetails'

// the overview pulls in Recharts, so it loads on demand to keep the first load small
const ProjectOverview = lazy(() => import('./pages/ProjectOverview').then((m) => ({ default: m.ProjectOverview })))

/** The first Phase 8 build linked specs/diff; keep those links working. */
function LegacyDiff() {
  return <Navigate to={`../diff${useLocation().search}`} replace />
}

export function App() {
  return (
    <Suspense fallback={<p role="status" aria-live="polite">Loading...</p>}>
    <Routes>
      <Route path="/login" element={<Login />} />
      <Route element={<RequireAuth />}>
        <Route element={<Layout />}>
          <Route index element={<Projects />} />
          <Route path="projects/:id" element={<ProjectLayout />}>
            <Route index element={<ProjectOverview />} />
            <Route path="runs/:runId" element={<RunDetails />} />
            <Route path="specs" element={<SpecHistory />} />
            <Route path="diff" element={<SpecDiff />} />
            <Route path="specs/diff" element={<LegacyDiff />} />
            <Route path="consumers" element={<Consumers />} />
            <Route path="matrix" element={<Matrix />} />
            <Route path="settings" element={<Settings />} />
          </Route>
          <Route path="*" element={<NotFound />} />
        </Route>
      </Route>
    </Routes>
    </Suspense>
  )
}
