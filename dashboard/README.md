# API Guardian dashboard

A single-page app (React 18, Vite, TypeScript, React Router, TanStack Query, Axios, Recharts, `diff`) for the API
Guardian server: projects, run history and details, spec history and diff, consumer registry and matrix, settings
(project, API keys, GitHub connection). It only talks to the server's REST API.

## Requirements

Node 22.22+ or 24.15+ (developed on node 24, npm 11). The server must be running and reachable from the browser.

## Run

```
cd dashboard
npm ci
VITE_API_URL=http://localhost:8080 npm run dev     # http://localhost:5173
```

`VITE_API_URL` is the server origin (default `http://localhost:8080`). It must be an `http(s)` URL without
credentials; anything else stops the app at startup with an error screen. It is read at build time.
The server's `DASHBOARD_URL` must equal the dashboard's origin (for `npm run dev`: `http://localhost:5173`), or the
browser blocks the calls (CORS).

## Sign in

Paste an API key: the admin key (sees all projects, can create projects, edit settings, create and revoke keys) or a
project key (sees its own project; settings and keys are read-only). The key is checked with `GET /api/v1/me`, kept in
`sessionStorage` for this tab only, and sent only to `VITE_API_URL`. Sign out, or any 401, clears it. A new key from
Settings is shown once in a dialog and never stored.

## Pages

- `/` projects (admin: create, delete). `/projects/:id` overview with the trend chart and recent runs.
- `/projects/:id/runs/:runId` run details: change list, consumer impact, report download.
- `/projects/:id/specs` spec versions; `/projects/:id/diff?base=ID&head=ID[&run=ID]` line diff (`specs/diff` redirects).
- `/projects/:id/consumers` registry (consumers and usages), `/matrix` who uses which endpoint.
- `/projects/:id/settings` project settings, API keys, GitHub connection (webhook URL `<API origin>/webhooks/github`).

## Tests and build

```
npm run lint
npm test          # Vitest + React Testing Library, API mocked, 107 tests
npm run build     # tsc -b && vite build, output in dist/
npm audit --omit=dev --audit-level=high
```

## Host the build

`dist/` is plain static files; any static host works (S3 + CloudFront, nginx, GitHub Pages). It is a SPA with
client-side routes, so unknown paths must fall back to `index.html`. Suggested response headers:

```
Content-Security-Policy: default-src 'self'; connect-src 'self' https://api.example.com; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'
```

Replace `https://api.example.com` with the API origin. Recharts writes inline styles, hence `style-src 'unsafe-inline'`.

## Notes

- `package.json` has `"overrides": {"rollup": "npm:@rollup/wasm-node@^4"}`. On the development machine a Windows
  application-control policy blocks unsigned native addons, so the native rollup binding cannot load. The wasm build
  works everywhere and is only a little slower; remove the override (and regenerate the lock) if you do not need it.
- Known limits: the line diff runs on the main thread (at most 20,000 lines per side, a 2 s budget, then it asks you to
  compare locally); the matrix renders the first 100 endpoints (all up to 500); the projects page makes one runs
  request per project card (N+1); lists show what the server caps (latest 100 runs and specs, 200 consumers).
- All spec text, consumer names and owners are rendered as plain text, never as markup.
