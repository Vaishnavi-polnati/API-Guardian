# Phase 7: GitHub Deep Integration

**Goal:** The server can post and update the PR comment itself (`postToGitHub`), and a GitHub App can drive it by
webhook: verify the signature, fetch both specs, analyse, create a check run with annotations and keep one PR comment
up to date.

**Spec (binding authority):** `API_GUARDIAN_PROJECT_GUIDE.md` sections 12.3 (`GitHubService`, `WebhookService`), 12.4
(async), 14.5 (webhook endpoint), 15.2-15.5 (server-connected workflow, GitHub App, comment behaviour, branch
protection), 21 (webhook signature, constant-time compare), 22.1 (`apiguardian.github.*` config), 25 Phase 7.

**Builds on:** Phase 5 and 6 (same Global Constraints as `2026-12-15-phase6-consumers.md` apply unless changed here).

**Out of scope:** dashboard (Phase 8), notifications, AI notes, `check_suite`/`check_run` re-request events, mapping
changes to spec line numbers, a database table for GitHub jobs.

## Global Constraints

- No commits and no pushes unless the user asks. Leave changes in the working tree.
- Build and verify from the repo root in Git Bash:
  `export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot"; export PATH="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot/bin:/c/Users/VYSHU/tools/apache-maven-3.9.9/bin:$PATH"; mvn -B -q clean verify`
  It must exit 0 (about 110 s today). Every test that waits on another thread, a socket or an HTTP call needs a hard
  timeout (`@Timeout`) and bounded polling, never an unbounded wait.
- **No real network in tests.** GitHub is faked by a `com.sun.net.httpserver.HttpServer` on a free local port; the
  base URL is `apiguardian.github.api-url` (default `https://api.github.com`). No new dependency: use the JDK
  (`java.security` for RS256, `javax.crypto.Mac` for HMAC) and Spring's `RestClient`.
- No schema change is expected (no Flyway migration). If one turns out to be needed, add `V4__...sql`, never edit
  V1-V3.
- Secrets and content never reach logs, exception messages, error bodies or responses: no token, JWT, private key,
  webhook secret, webhook payload, GitHub response body or spec content. Log repo, PR number, HTTP status only.
- Every URL toward GitHub is built from validated parts: repo `owner/name` must match
  `[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+` and neither half may be `.` or `..`; a ref/sha must match `[0-9a-fA-F]{40,64}`;
  PR number and installation id are positive numbers; the spec path is split on `/`, each segment percent-encoded as
  one path segment, and a path with an empty, `.` or `..` segment is rejected (project misconfigured: skip, log a
  WARN with the project id). Nothing user-supplied becomes a host, a scheme or a query.
- Every call to GitHub has a 5 s connect and a 15 s read timeout. One publish operation (list pages, then write)
  has a 30 s overall deadline checked between calls. Pagination is capped: 100 per page, at most 30 pages of changed
  files and 10 pages of comments. No automatic retries.
- The comment marker is core's `MarkdownRenderer.MARKER` (`<!-- api-guardian -->`, always the first line of the
  report). Use the constant, do not retype it.
- Comment upsert: take the first comment whose body STARTS WITH the marker and update it; otherwise create one.
  Upserts for the same repo+PR are serialised with a striped lock (64 stripes keyed by hash of `repo#pr`).
- Style: match the server (records for DTOs, constructor injection, no Lombok, short why-comments, package
  `dev.apiguardian.server.github` for new GitHub classes).

## Rulings recorded before the work starts

- Ruling: a plain token (`apiguardian.github.token`, env `APIGUARDIAN_GITHUB_TOKEN`) is supported next to the App,
  for PR comments only (check runs need an App) — a self-hoster should not need an App just to get comments — cost if
  wrong: one extra config property.
- Ruling: no QUEUED/RUNNING rows in the database for webhook jobs; the check run on GitHub is the visible status and a
  run row exists only once an analysis completed — keeps Phase 5's "no run without its changes" — cost if wrong: no
  dashboard view of jobs in flight.
- Ruling: check-run annotations are all placed on line 1 of the spec file (changes carry no line numbers) — cost if
  wrong: less precise than inline annotations.
- Ruling: fail closed. Any problem that stops a webhook analysis from running on a spec that changed (invalid spec,
  busy server, unreadable file) ends in a check run with conclusion `failure` and a plain message. Only "no base spec"
  (new file) and "spec deleted" are `neutral`, because there is nothing to compare — cost if wrong: a
  deleted spec passes a required check.
- Ruling: `postToGitHub` problems after the run was stored do not fail the request: 201 plus one extra entry in
  `warnings` (not persisted). Problems detectable before any work (no `prNumber`, project has no `repoFullName`,
  GitHub not configured) are 400 and nothing is stored — cost if wrong: a workflow must read `warnings` to notice a
  missing comment.

## Task 1: GitHub client, comment upsert and `postToGitHub`

**Files:** `server/.../github/` (`GitHubClient`, `GitHubAuth`, `GitHubException`, `GitHubPublisher`, config
properties), `AnalysisService` (remove the "postToGitHub is not supported yet" warning), `AnalysisController`,
`application.yml`, `docker-compose.yml` (pass the new env vars through), tests, docs.

**Config (`application.yml`, guide 22.1):**

```yaml
apiguardian:
  github:
    api-url: https://api.github.com
    token: ${APIGUARDIAN_GITHUB_TOKEN:}
    app-id: ${GITHUB_APP_ID:}
    private-key: ${GITHUB_PRIVATE_KEY:}
    webhook-secret: ${GITHUB_WEBHOOK_SECRET:}
    queue-capacity: 50
  analysis:
    executor-threads: 4
```

(`queue-capacity` and `executor-threads` are used by Task 2; add them here so the file is edited once.)
Startup validation: `executor-threads >= 1`, `queue-capacity >= 1`; `app-id` and `private-key` must be both set or
both empty; an unparsable private key fails startup with a message that does not print the key.

**`GitHubAuth`:** `String tokenFor(String repo, Long installationId)`.
1. App configured (`app-id` + `private-key`): build a JWT (RS256, header `{"alg":"RS256","typ":"JWT"}`, claims `iss` =
   app id, `iat` = now - 60 s, `exp` = now + 540 s; base64url without padding; `SHA256withRSA`). The private key is
   PEM; accept PKCS#8 (`BEGIN PRIVATE KEY`) and PKCS#1 (`BEGIN RSA PRIVATE KEY`, what GitHub hands out: wrap it into
   PKCS#8 yourself, no library), and accept literal `\n` sequences in place of newlines (single-line env var).
   Installation id: the given one, else `GET /repos/{repo}/installation` (JWT) and cache by repo (bounded LRU, 1,000).
   Installation token: `POST /app/installations/{id}/access_tokens` (JWT); cache by installation id until 5 minutes
   before its `expires_at`; the cache is bounded and thread-safe; two concurrent callers may both fetch (harmless).
2. Else the static `token`.
3. Else throw `GitHubException` "GitHub is not configured". `boolean configured()` and `boolean appConfigured()`
   exist for the early 400 and for Task 2.
Requests carry `Authorization: Bearer <token>`, `Accept: application/vnd.github+json`,
`X-GitHub-Api-Version: 2022-11-28`, `User-Agent: api-guardian`.

**`GitHubClient`** (all methods take the repo and the installation id or null):
- `Optional<String> contents(repo, path, ref)`: `GET /repos/{repo}/contents/{path}?ref={ref}` with
  `Accept: application/vnd.github.raw+json`; 404 = empty; body read with a hard cap of `SpecParser.MAX_BYTES`
  (bigger = `GitHubException` "file is larger than the limit"), decoded as UTF-8.
- `List<String> changedFiles(repo, pr)`: `GET /repos/{repo}/pulls/{pr}/files?per_page=100&page=N`, returns each
  `filename` and `previous_filename`.
- `void upsertComment(repo, pr, markdown)`: lists `GET /repos/{repo}/issues/{pr}/comments?per_page=100&page=N`,
  `PATCH /repos/{repo}/issues/comments/{id}` or `POST /repos/{repo}/issues/{pr}/comments` with `{"body": ...}`. The
  body is cut at 65,000 characters by whole lines if longer (the reports are already under 60,100).
- `void createCheckRun(...)`: used by Task 2; implement the `POST /repos/{repo}/check-runs` call here only if the
  Task 2 brief says so. (Task 1 does not need it.)
- Any non-2xx (except the 404 above) or I/O failure becomes `GitHubException(status, message)` with a fixed short
  message ("GitHub answered 403 for listing comments"); never the response body.

**`postToGitHub` (analyses endpoint):**
- Before any parsing or storing: if `postToGitHub` is true and `prNumber` is null, 400 VALIDATION "postToGitHub
  requires prNumber"; project `repoFullName` null, 400 "postToGitHub requires the project to have a repoFullName";
  GitHub not configured, 400 "GitHub is not configured on this server". Nothing is stored in these cases.
- After the run is stored: render the markdown report (`ReportService.render(run, "markdown")`) and
  `upsertComment`. On `GitHubException` log a WARN (repo, PR, status) and return 201 with the response where
  `warnings` has one more entry "GitHub comment not posted: <fixed message>". On success no extra warning.
  The GET of the same run does not show this warning (not persisted); document it.
- The Phase 5 behaviour of `postToGitHub=false` is unchanged.

**Tests (fake GitHub; `FakeGitHub` helper in `server/src/test/java/dev/apiguardian/server/`):**
GitHubClient/GitHubAuth units (raw fetch, 404 empty, oversize, UTF-8, pagination of files and comments, cap on
pages, marker-prefix match only, update vs create, body cut, URL encoding of a path with spaces, `#`, `?`, `%`,
rejected `..` path, repo/sha validation, timeouts honoured with a hung fake, no secret in any exception message),
JWT (header and claims, signature verifies against the public key, `exp - iat <= 600`), installation lookup, token
cache reuse and refresh near expiry, PKCS#1 and PKCS#8 and `\n`-escaped key, static-token fallback, startup
validation failures. Integration (`SpringBootTest`, shared fake, one context for Task 1 and Task 2 tests): the
`postToGitHub` cases above including create then update of the same comment, GitHub 500 → 201 + warning, and the
three early 400s with no rows stored.

**Docs:** README section and `docs/github-setup.md`: server-connected workflow (guide 15.2) with an example
workflow at `samples/workflows/api-guardian-server.yml` (secrets `AG_URL`, `AG_API_KEY`, variable `AG_PROJECT_ID`;
sends both specs with `jq`; reads `.passed`; fails the job when false), the `postToGitHub` rules, token vs App,
config table. Replace `OWNER` with `Vaishnavi-polnati` in `.github/workflows/api-guardian-check.yml` and in the docs
that tell the reader to replace it.

## Task 2: Webhook, async processing, check runs

**Files:** `WebhookController`, `WebhookService`, executor bean, `GitHubClient.createCheckRun`, `SecurityConfig`
(`/webhooks/github` is `permitAll`), `ProjectRepository.findByRepoFullNameIgnoreCase`, tests, docs.

**Endpoint:** `POST /webhooks/github` (not under `/api/v1`, guide 14.5).
1. `webhook-secret` empty: 404 NOT_FOUND (the endpoint does not exist) before reading the body.
2. Read the raw body from the servlet stream with a hard cap of 1 MiB (413 PAYLOAD_TOO_LARGE above it; do not buffer
   more than the cap + 1 byte).
3. `X-Hub-Signature-256` must be `sha256=` + 64 hex characters equal to HMAC-SHA256(secret, raw body); compare with
   `MessageDigest.isEqual` on the decoded bytes. Missing, malformed or wrong: 401 UNAUTHORIZED with the usual error
   body, nothing else happens. The signature is checked before the JSON is parsed.
4. `X-GitHub-Event`: `ping` → 200 `{"status":"pong"}`; anything but `pull_request` → 200 `{"status":"ignored"}`.
   Malformed JSON (after a valid signature) → 400.
5. `pull_request` with `action` in `opened`, `reopened`, `synchronize`, `ready_for_review`; other actions 200
   ignored. Take: `number`, `pull_request.base.sha`, `pull_request.head.sha`, `pull_request.head.ref`,
   `pull_request.head.repo.full_name` (null/deleted fork = ignored), `repository.full_name`,
   `installation.id` (optional), validated as in Global Constraints (invalid = 400).
6. Projects: `findByRepoFullNameIgnoreCase(repository.full_name)`; none → 200 `{"status":"ignored"}` and no GitHub
   call. Otherwise submit one job per project to a bounded executor (`executor-threads` threads, queue
   `queue-capacity`, named threads, `AbortPolicy`): all accepted → 202 `{"status":"queued","projects":n}`; a
   rejection → 503 SERVICE_UNAVAILABLE with `Retry-After: 30` (jobs already submitted keep running).
   Shutdown waits for running jobs up to 30 s.

**Job (per project; runs on the executor; must never let an exception escape the thread):**
1. `changedFiles` contains `project.specPath` (or a rename's previous name) — else stop silently (no check, no
   comment), exactly "ignore events that do not touch the spec path".
2. `contents(baseRepo = repository.full_name, specPath, base.sha)` and
   `contents(head.repo.full_name, specPath, head.sha)` (the head may live in a fork).
   Base missing → check run `neutral` "No spec at <path> on the base branch, nothing to compare"; head missing →
   `neutral` "<path> was removed in this pull request". Both stop here (no analysis, no comment).
3. `AnalysisService.analyze(project, AnalysisRequest(baseContent, null, headContent, null, number, head.sha,
   head.ref, false))`. An `ApiException` (invalid spec, too large, busy) → check run `failure` with title
   "API Guardian could not analyse this pull request" and the exception's message as summary; no comment.
   Any other exception: log ERROR (class and message only, never the payload) and stop.
4. Report = `ReportService.render(run, "markdown")`. Check run on `head.sha`: name `API Guardian`, status
   `completed`, conclusion `success` if `run.getPassed()` else `failure`, `output.title` = "N breaking, N risky,
   N safe" (or "No breaking changes"), `output.summary` = the report, `output.annotations` = up to 50 changes,
   breaking first then risky (safe are not annotated), each `{path: specPath, start_line: 1, end_line: 1,
   annotation_level: failure|warning, title: change type (max 255 chars), message: change message (max 4,000
   chars)}`.
5. Then `upsertComment(repo, number, report)`. Each of steps 4 and 5 is attempted even if the other failed; a
   `GitHubException` is logged (WARN: repo, PR, status).
The check run needs an App token. With only the static token configured the webhook still works for comments, but a
`createCheckRun` 403/401 is simply logged as above.

**Tests (shared fake from Task 1, `WebhookTest`):** valid signature → 202 and, within a bounded poll, the fake
received files, two contents calls, a check run and a comment; wrong, missing, malformed signature, wrong prefix →
401 and zero GitHub calls; secret empty → 404 (unit-level); oversize body → 413 without reading it all; ping,
other events, other actions, unknown repo (case-insensitive match works), spec not touched, base missing, spec
removed → the stated outcomes; invalid head spec → failure check with a message; breaking pair → `failure`
conclusion, annotations breaking first and limited to 50 with a 60-change pair; fork head repo used for the head
fetch; two projects on one repo → two checks; a redelivery updates the same comment (one comment on the fake);
queue full → 503 (use a tiny executor or a unit test of the service) and `Retry-After`; a job that throws does not
kill the worker thread (the next job runs); signature compare is constant-time helper unit-tested; webhook
anonymous requests cannot reach any `/api/v1` data; no secret/payload in logs (capture log output once).

**Docs:** `docs/github-setup.md`: creating the GitHub App (permissions: Pull requests read/write, Contents read,
Checks read/write; event: Pull request; webhook URL `https://<host>/webhooks/github`; secret; private key
download), env vars, converting nothing (PKCS#1 accepted), branch protection ("Require status checks", select
`API Guardian`, guide 15.5), limits (annotations on line 1, comment staleness if two pushes finish out of order,
neutral cases, single-instance lock). `docs/decisions.md`: the five rulings above. README: test counts and Phase 7
status.

## Final whole-phase review checklist (for the controller)

Signature checked before parsing; body cap; no secret in logs; URL building from validated parts only; every
GitHub call bounded; failures fail closed; the executor survives job exceptions; the lock keys cannot starve
others; project isolation (a project key cannot make the server post to another repo); Phase 5/6 behaviour of
`postToGitHub=false` and all earlier tests unchanged.
