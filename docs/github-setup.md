# GitHub setup

## 1. Publish the CLI jar

Push a tag such as `v0.1.0`. `.github/workflows/release.yml` builds the project and attaches
`api-guardian-cli.jar` to the GitHub release.

## 2. Add the check to the API repository

Copy `.github/workflows/api-guardian-check.yml` to the repository that owns `openapi.yaml`. It downloads the
release jar of `Vaishnavi-polnati/api-guardian`; change that URL if you publish your own. The workflow:

1. runs only when `openapi.yaml` changes in a pull request,
2. reads the base spec with `git show origin/<base branch>:openapi.yaml`,
3. runs `diff ... --format markdown --fail-on breaking`,
4. creates the PR comment, or **updates** the earlier one (found by the `<!-- api-guardian -->` marker),
5. fails the job when breaking changes were found.

Different spec path or threshold: edit `paths:` and the `diff` command. For consumer impact, commit a
`consumers.yml` and add `--consumers consumers.yml`.

## 3. Make it block merges

Repository Settings, Branches, add a rule for `main`, enable **Require status checks to pass**, and select the
`check` job of the **API Guardian** workflow.

## 4. Server-connected workflow (optional)

With an API Guardian server the workflow does not need the jar: it sends both specs to the server, which stores
the run, applies your consumer registry and posts the PR comment itself. Copy
`samples/workflows/api-guardian-server.yml`, set the secrets `AG_URL` and `AG_API_KEY` (a project key) and the
variable `AG_PROJECT_ID`. The job reads `.passed` from the response and fails when it is false.

Rules for `"postToGitHub": true` on `POST /api/v1/projects/{id}/analyses`:

- It needs `prNumber`, a project with `repoFullName` (`owner/name`) and GitHub configured on the server. Otherwise the
  answer is 400 and nothing is stored.
- After the run is stored the markdown report is posted as the PR comment; an earlier comment starting with
  `<!-- api-guardian -->` is updated instead of adding a new one.
- If GitHub refuses (bad token, repository not reachable, outage) the answer is still 201 and `warnings` has one more
  entry, `GitHub comment not posted: ...`. That entry is not stored: `GET /analyses/{id}` does not show it. A workflow
  that must notice a missing comment has to read `warnings` from the POST response.

Pull requests from forks get no repository secrets, so this workflow cannot call the server (or post) for them.

### Server configuration

| Environment variable | Property | Meaning |
| --- | --- | --- |
| `APIGUARDIAN_GITHUB_TOKEN` | `apiguardian.github.token` | A personal or fine-grained token with pull request write access. PR comments only. |
| `GITHUB_APP_ID` | `apiguardian.github.app-id` | GitHub App id. Set together with the private key. |
| `GITHUB_PRIVATE_KEY` | `apiguardian.github.private-key` | The App's PEM key (PKCS#1 as GitHub hands it out, or PKCS#8). A single line with `\n` for line breaks works. An unreadable key stops startup. |
| `GITHUB_WEBHOOK_SECRET` | `apiguardian.github.webhook-secret` | Secret of the webhook; empty means `/webhooks/github` answers 404. |
| - | `apiguardian.github.api-url` | Default `https://api.github.com`; for GitHub Enterprise. |
| - | `apiguardian.github.queue-capacity` | Default 50, at least 1. |
| - | `apiguardian.analysis.executor-threads` | Default 4, at least 1. |

Token or App: the token is the least work (one secret) and enough for comments. A GitHub App (permissions: pull
requests read and write, contents read, checks read and write) works across many repositories without a person's token,
and is needed for check runs. When both are set the App is used. Tokens and keys are never logged or returned.

## 5. Webhook and check runs (GitHub App)

The server can react to pull requests by itself, with no workflow in the API repository.

1. GitHub, Settings, Developer settings, GitHub Apps, New GitHub App.
2. Webhook URL `https://<host>/webhooks/github`, webhook secret = `GITHUB_WEBHOOK_SECRET`.
3. Repository permissions: Pull requests read and write, Contents read, Checks read and write. Subscribe to the
   **Pull request** event.
4. Generate a private key (the downloaded PKCS#1 `.pem` is accepted as is, no conversion) and set `GITHUB_APP_ID` and
   `GITHUB_PRIVATE_KEY`. Install the App on the repositories.
5. In API Guardian, give each project its `repoFullName` and `specPath`.

For `opened`, `reopened`, `synchronize` and `ready_for_review` the server answers 202 and a background job
(`apiguardian.analysis.executor-threads` threads, `apiguardian.github.queue-capacity` waiting) lists the changed files
and reads the spec at the base and head commits, both from the base repository (GitHub serves a fork's head commit
there, so private and deleted forks work). Exactly one project per repository (`repoFullName`, case-insensitive) is
supported. The check run **API Guardian** on the head commit always gets a result:

| Situation | Check run | PR comment |
| --- | --- | --- |
| Spec path not in the changed files (if GitHub's 3,000 file cap may hide it, both versions are fetched and compared) | `success`, "<path> not changed in this pull request" | none |
| Spec changed, comparison done | `success` or `failure` (the project's `failOn`), counts as title, report as summary, up to 50 annotations (breaking first) | created or updated |
| New spec file (status `added`, or renamed onto the path; none on the base branch) | `neutral`, "No spec at <path> on the base branch, nothing to compare" | none |
| Spec deleted (status `removed`, or renamed away) | `neutral`, "<path> was removed in this pull request" | none |
| Invalid or too large spec, server busy, spec unreadable | `failure` with the reason | none |
| A missing spec the file list does not explain (a 404 on a modified file, a race, a force-push) | `failure`, "Could not read <path> at the base/head commit; push a new commit" | none |
| The changed files cannot be listed | `failure`, "Could not list the changed files; push a new commit" | none |
| The project's `specPath` is not a valid file path | `failure`, "project misconfigured: specPath is not a valid file path" | none |
| Unexpected server error | `failure`, "API Guardian hit an internal error; push a new commit" | none |
| More than one project for the repository | `failure`, "More than one API Guardian project is configured for <repo>; only one project per repository is supported" | none |

If creating the check run itself fails (for example only a token, no App), the server logs a warning with the
repository, PR number and HTTP status.

Delivery rules: a valid `X-Hub-Signature-256` over the exact body is required (401 otherwise), the body is limited to
1 MiB (413) and at most 8 bodies are read at once (503 with `Retry-After: 5`). A full job queue answers 503 with
`Retry-After: 30`. **GitHub does not redeliver a 503 by itself**: push a new commit or redeliver manually (App settings,
Advanced, Recent deliveries). The endpoint is anonymous, so run the server behind a buffering reverse proxy and/or
allow only GitHub's hook IP ranges (`https://api.github.com/meta`, `hooks`).

Make it block merges: Settings, Branches, rule for `main`, **Require status checks to pass**, select **API Guardian**.

Limits:

- The check run is not re-run from GitHub's **Re-run** button (the App does not subscribe to `check_run` events): push a
  new commit.
- Any commenter can post a comment starting with `<!-- api-guardian -->` and take the comment slot. The check run is
  unaffected, so the merge gate holds.
- The report names the consumer owners from the registry; on a public repository they are public.
- With a token and a repository (not App) webhook, set the content type to `application/json`; App webhooks always use it.
- One project per repository: a second project on the same repo turns the check into a failure until one is deleted.
- Annotations are all on line 1 of the spec file (changes have no line numbers), at most 50, breaking first.
- If two pushes finish out of order the older report can overwrite the newer comment; the check run is per commit.
- The comment lock is in memory: run a single server instance.
- With only a personal token the webhook still posts comments, but check runs need the App.

## Notes

- If the PR adds `openapi.yaml` for the first time, `git show` fails because there is no base spec; the job fails
  clearly instead of passing.
- The workflow needs `pull-requests: write` only to post the comment.
