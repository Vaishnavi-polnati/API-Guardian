# Phase 8: Dashboard

**Goal:** A React dashboard (`dashboard/`) over the existing server API: sign in with an API key, see projects and
their runs, read a run, browse spec history and a side-by-side spec diff, manage consumers, see the consumer matrix,
change project settings and API keys.

**Spec (binding authority):** `API_GUARDIAN_PROJECT_GUIDE.md` section 20 (pages 20.1, components 20.2, tech 20.3),
21 (security), 25 Phase 8.

**Builds on:** Phases 5-7 (server API under `/api/v1`, `X-API-Key`, CORS from `DASHBOARD_URL`).

**Out of scope:** serving the dashboard from the Spring Boot jar, S3/CloudFront deployment (Phase 10), a dashboard
login page with passwords (the API key IS the login), i18n, dark mode, real-time updates (no websockets/polling
beyond TanStack Query refetch on focus), editing spec content, GitHub App management UI.

## Global Constraints

- No commits and no pushes unless the user asks. Leave changes in the working tree.
- Java side (Task 1) is verified from the repo root in Git Bash:
  `export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot"; export PATH="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot/bin:/c/Users/VYSHU/tools/apache-maven-3.9.9/bin:$PATH"; mvn -B -q clean verify`
  (exit 0, about 4 minutes). All earlier tests stay green; the Maven build must NOT depend on node or npm.
- Dashboard (Tasks 2-3) lives in `dashboard/` only, is verified with `npm ci && npm run lint && npm test && npm run build`
  from `dashboard/` (node 24, npm 11 are installed), and every command exits 0 with no warnings that mean errors.
- Stack (guide 20.3, no more): React 18, Vite, TypeScript (strict), React Router, TanStack Query, Axios, Recharts,
  `diff` (line diff for the viewer), plain CSS modules (no Tailwind). Tests: Vitest + React Testing Library +
  jsdom + `@testing-library/user-event` + `@testing-library/jest-dom`. Commit `package-lock.json`. Pin dependency
  versions with `^` ranges from the registry as of today; no dependency with a known critical advisory
  (`npm audit --omit=dev` must report no high or critical).
- **Security (guide 21 applies to the browser too):**
  - Never `dangerouslySetInnerHTML`, never `innerHTML`, never render a string as markup. All spec text, change
    messages, consumer names and owners are untrusted text and are rendered as React text nodes only.
  - The API key lives in `sessionStorage` only (not `localStorage`, not a cookie, not the URL, not logs, not
    query keys, not error messages). Sign out clears it and the query cache. A 401 from any call clears it and
    returns to the sign-in page.
  - `VITE_API_URL` (default `http://localhost:8080`) must be an `http(s)` URL; anything else fails at startup with
    a clear screen. The key is sent only to that origin.
  - A new API key returned by the server is shown once in a modal with a copy button, never stored by the app.
  - Links to GitHub built from `repoFullName` use `https://github.com/` + the validated `owner/repo` only.
- Accessibility: semantic landmarks, one `h1` per page, labelled form controls, visible focus, severity shown with
  text AND colour (never colour alone), tables with `th scope`, modals with focus trap and Escape, keyboard
  operable everywhere, `aria-live` for loading/error status.
- Robustness: every query shows loading, error (message from the server error body `message`, never a stack) and
  empty states. Lists the server caps (100 runs, 200 consumers) are not paginated client-side but the UI says
  "latest 100". Large specs: the diff viewer refuses more than 20,000 lines per side (message, no freeze); a diff
  is computed only on demand, in the page, on at most 20,000 x 20,000 lines.
- Style: functional components + hooks, no class components, no global state library (TanStack Query + React
  context for auth), small files, the components named in guide 20.2 (`SeverityBadge`, `ChangeList`, `ChangeCard`,
  `ImpactTable`, `SpecDiffViewer`, `RunTrendChart`, `ConsumerMatrix`, `ProjectForm`, `ApiKeyModal`).
- Docs: `dashboard/README.md` (run, env var, build, host as static files, CORS note: set the server's
  `DASHBOARD_URL` to the dashboard origin), root README section, `docs/decisions.md` rows, CI job.

## Rulings recorded before the work starts

- Ruling: the dashboard is served as static files by any web server; no embedding in the Spring Boot jar — keeps the
  Maven build free of node and Phase 10 can choose S3/CloudFront — cost if wrong: two deployables instead of one.
- Ruling: the sign-in is "paste an API key"; admin keys and project keys both work, and the UI learns the role from
  a new `GET /api/v1/me` instead of guessing from failed calls — cost if wrong: one extra endpoint.
- Ruling: project keys cannot be listed today, so a read-only `GET /projects/{id}/api-keys` (id, label, createdAt,
  revoked; never the hash) is added so the Settings page can revoke — cost if wrong: one extra endpoint.
- Ruling: the diff viewer shows a line diff of the two stored spec texts next to the run's change list (it does not
  try to map changes onto lines) — consistent with Phase 7's "annotations on line 1" — cost if wrong: less precise
  highlighting than path-aware mapping.
- Ruling: plain CSS modules, no UI kit — fewer dependencies — cost if wrong: more hand-written CSS.

## Task 1: Server additions for the dashboard

**Files:** server only (`controller`, `dto`, `service`, tests, docs).

1. `AnalysisResponse` gains `baseSpecId` and `headSpecId` (`Long`, from the run). Phase 5's `GET`/`POST` shape
   otherwise unchanged; update tests that compare exact JSON if any.
2. `GET /api/v1/me` → `{"admin": boolean, "projectId": number|null}` for any authenticated caller; unauthenticated
   gets the usual 401. Exposes nothing else.
3. `GET /api/v1/projects/{id}/api-keys` → list of `{id, label, createdAt, revoked}` (newest first, at most 200;
   never `keyHash` or the key), allowed for the admin and for a key of that project (access checked BEFORE the
   lookup like the other project routes; another project's key gets 403 as elsewhere). Revoking stays as is.
4. Verify CORS still allows the dashboard origin for `GET/POST/PUT/DELETE` with `X-API-Key` and `Content-Type`
   (preflight test through MockMvc with the configured origin and with a foreign origin).
5. springdoc/OpenAPI picks the new endpoints up (no manual doc work); README API list updated.
Tests: shape and access rules for 2 and 3 (admin, own key, foreign key, no key, revoked key, a key list that never
contains hashes or keys), the new fields on both analysis endpoints, CORS preflight.

## Task 2: Dashboard foundation, projects, project overview, run details

**Files:** everything under `dashboard/` for these pages: tooling (`package.json`, `vite.config.ts`, `tsconfig`,
`eslint` flat config, `index.html`), `src/api/` (axios instance with `X-API-Key` request interceptor and a 401
response interceptor, typed functions and types mirroring the server DTOs: read the DTO records under
`server/src/main/java/dev/apiguardian/server/dto/`), `src/auth/` (context, sessionStorage, `/me`), router, layout
with navigation and sign-out, pages and components:
- **Sign-in** (`/login`): key field (type password), validates with `GET /me`; errors shown; redirects back.
- **Projects** (`/`): cards (name, repo link, spec path, fail-on, last run result badge, mini trend from the latest
  runs). Admin sees "New project" (`ProjectForm`, POST) and delete (confirm dialog); project-key users see their
  one project. Empty and error states.
- **Project overview** (`/projects/:id`): recent runs table (latest 100: id, PR, result, breaking/risky/safe,
  suggested bump, date) linking to the run, `RunTrendChart` (Recharts: passed/failed per run and breaking-change
  count over time, accessible: a text summary and a data table alternative), project header with tabs for the
  other pages.
- **Run details** (`/projects/:id/runs/:runId`): summary (result, bump and suggested version, counts, warnings, PR,
  created), changes grouped by severity (`ChangeList` of `ChangeCard`: type, method+path, location/field, message,
  old/new value) with a severity filter, `ImpactTable` (consumers affected, owner email as text, counts), link to
  the diff viewer (built in Task 3: render the link only if `baseSpecId` and `headSpecId` are present), "Download
  report" for markdown/json via the report endpoint (authenticated fetch -> blob; no key in a URL).
- **Shared:** `SeverityBadge`, loading/error/empty components, formatters (dates in the browser locale with the ISO
  time in `title`).
Tests (Vitest + RTL, API module mocked): sign-in success/failure/401 redirect, key never in storage other than
sessionStorage and cleared on sign-out, projects list states, role-dependent controls, overview chart renders data
and the table alternative, run details grouping and filter, XSS check (a change message and consumer name containing
`<img src=x onerror=...>` and `<script>` render as literal text, no element created), invalid `VITE_API_URL`
screen, accessibility smoke (roles/labels via RTL queries).

## Task 3: Spec history, diff viewer, consumers, matrix, settings

**Files:** `dashboard/src/` pages and components.
- **Spec history** (`/projects/:id/specs`): timeline of versions (version label, hash short form, branch, git SHA
  short form with a link to the commit on GitHub when `repoFullName` is valid, created); two selectors or row
  actions to "compare" any two versions.
- **Diff viewer** (`/projects/:id/diff?base=ID&head=ID` and from a run): loads both specs (`GET specs/{id}`),
  side-by-side line diff (`diff` library, `diffLines`), added/removed/unchanged shown with text markers (+/-) and
  colour, line numbers, collapse of long unchanged runs ("N unchanged lines", expandable), the run's change list
  alongside when opened from a run (`SpecDiffViewer` + `ChangeList`), the 20,000-line guard, a "Spec too large to
  compare in the browser" message beyond it.
- **Consumers** (`/projects/:id/consumers`): table (name, owner, description, usages summary), add/edit/delete
  consumer (forms with the server's validation messages shown), add/remove usages (`method`, `path`, `direction`,
  `fields`), the 200-consumer / 5,000-usage caps shown from 409 messages.
- **Matrix** (`/projects/:id/matrix`): `ConsumerMatrix` grid, consumers as rows and endpoints as columns (from
  `GET .../consumers/matrix`), cells show direction and fields in text with a tooltip/`title`, horizontal scroll
  with sticky first column, accessible table; an empty state when no usages.
- **Settings** (`/projects/:id/settings`): edit name, repo (`owner/repo`), spec path, default branch, fail-on
  (full PUT with client validation mirroring `ProjectRequest`); API keys section: list (from Task 1's endpoint),
  create with label (admin or project key as the server allows) showing the key once in `ApiKeyModal` with copy,
  revoke with confirm; "GitHub connection" panel: shows repo, whether the webhook URL path is
  `<API origin>/webhooks/github`, and a link to `docs/github-setup.md` text (no secrets ever displayed).
Tests: as Task 2 style, plus diff correctness on small fixtures (added/removed/moved lines, identical specs, CRLF,
empty side), the line guard, collapse/expand, consumer CRUD flows with server error display, matrix with fields and
directions, key creation modal (key visible once, copy, gone after close), revoke confirm, settings validation.

## Task 4 (controller): CI, docs, real-browser verification

CI job for the dashboard in `.github/workflows/ci.yml` (setup-node 22 or 24 with npm cache, `npm ci`, lint, test,
build; separate job so the Java job is unchanged); README and `dashboard/README.md`; decisions rows. Then the
controller starts the real server with sample data and the built dashboard and checks every page in a browser.

## Final whole-phase review checklist (for the controller)

No raw HTML anywhere; key only in sessionStorage and only sent to the API origin; 401 handling; role-dependent UI;
no secret in URLs, logs, query keys; diff guard and performance on 20,000 lines; accessibility basics; the new
endpoints leak nothing; Maven build unchanged and green; `npm audit --omit=dev` clean; every page reached and
screenshot-checked in a real browser against a real server.
