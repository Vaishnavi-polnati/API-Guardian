# API Guardian

A CI check that tells you **which apps your API change will break, before you merge it.**

A developer renames a response field or makes a parameter required. The API's own tests pass, but other
applications that depend on it break in production. API Guardian compares the old and new OpenAPI spec on every
pull request, classifies each difference as **BREAKING**, **RISKY** or **SAFE** (request and response are judged
differently), names the registered consumers that would be hit, suggests the semver bump, and fails the check.

```
$ apiguardian diff samples/user-service-v1.yaml samples/user-service-v2-breaking.yaml --consumers samples/consumers.yml

BREAKING (3)
  ✗ POST /users  request.application/json  Request field "tenant" was added and is required
      affects: Admin Dashboard
  ✗ GET /users/{id}  response.200.application/json  Response field "email" was removed
      affects: Admin Dashboard, Billing Service
  ✗ GET /users/{id}  response.200.application/json  Response field "name" was removed
      affects: Admin Dashboard, Mobile App

Result: FAILED (3 breaking, 0 risky, 1 safe)      # exit code 1
```

## Status

This repository implements **phases 0-8** of the project guide: core library, rules, CLI, reports, semver
suggestion, consumer impact (from a local file), the GitHub Actions integration, and the Spring Boot server with
PostgreSQL storage (projects, API keys, spec versions, analysis runs, reports) and a consumer registry whose
usages show up as impact in every analysis, GitHub posting from the server (webhook, check runs, PR comments) and the React dashboard. The extras (rename detection, AI notes, drift checks, AWS) are not built yet.
Phase 8 status: done (dashboard in `dashboard/`).
See [Limitations](#limitations).

## Quick start

Requires Java 21 and Maven.

```bash
mvn verify                                   # build, run all tests, create cli/target/api-guardian-cli.jar
java -jar cli/target/api-guardian-cli.jar diff old.yaml new.yaml
```

| Option | Meaning |
|---|---|
| `--format console\|json\|markdown` | Report format (default console) |
| `--output <file>` | Write the report to a file |
| `--fail-on breaking\|risky\|none` | Threshold for exit code 1 (default breaking) |
| `--config <file>` | `apiguardian.yml`: severity overrides, ignored paths, default threshold |
| `--consumers <file>` | `consumers.yml`: which apps use which endpoints and fields |
| `--include-safe`, `--include-docs` | Show safe / documentation-only changes in console output |
| `--no-color` | Plain output |

Exit codes: `0` nothing at or above the threshold, `1` breaking (or risky with `--fail-on risky`) changes found,
`2` a spec could not be parsed or the command was used wrongly. An unreadable spec never passes silently.
`apiguardian validate <spec>` only checks that a spec parses. `apiguardian version` prints the version.

## Server

A REST service (`server/`, Spring Boot 3, PostgreSQL 16, Flyway) that stores projects, spec versions and analysis
runs behind API keys. Analysis called through the API runs synchronously inside the request; GitHub webhook
deliveries are analysed in the background (Phase 7: PR comment, `API Guardian` check run, see
[docs/github-setup.md](docs/github-setup.md)). Interactive API docs (no key needed to read
them): `/swagger-ui.html`, raw OpenAPI at `/v3/api-docs`. Health: `/health`.

**Run locally without Docker** (embedded PostgreSQL, data is lost on exit; admin key at least 16 characters):

```bash
mvn -B -DskipTests install                 # once: puts core in the local repository
export APIGUARDIAN_ADMIN_KEY=change-me-0123456789
mvn -pl server spring-boot:test-run        # http://localhost:8080
```

**Database (Supabase).** Supabase is hosted PostgreSQL, so only settings change (not yet tried against a real Supabase
project). Create a project, open **Connect**, and copy the **Session pooler** values (the direct connection is IPv6-only;
the transaction pooler on port 6543 breaks prepared statements):

```bash
export DB_URL='jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require&currentSchema=apiguardian'
export DB_USER='postgres.<project-ref>'
export DB_PASSWORD='<database password>'
export SPRING_FLYWAY_DEFAULT_SCHEMA=apiguardian   # created on first start
```

Keep the `apiguardian` schema: Supabase's web API exposes `public`, which would publish these tables. Do not add
`apiguardian` to the exposed schemas. Then run the jar, or compose:

**Run with Docker** (needs Docker; `Dockerfile` and `docker-compose.yml` were written on a machine without Docker
and have **not been run**):

```bash
export APIGUARDIAN_ADMIN_KEY=change-me-0123456789   # compose also needs the DB_URL, DB_USER, DB_PASSWORD above
docker compose up --build
```

The server healthcheck uses bash's
`/dev/tcp` because the JRE image has no curl or wget; it is as untested as the rest of the compose file.

Without compose, point the jar (`mvn -DskipTests package`, then `java -jar server/target/*.jar`) at Supabase (or any
PostgreSQL) with `DB_URL`, `DB_USER`, `DB_PASSWORD`. Other settings: `SERVER_PORT`, `DASHBOARD_URL` (the one allowed
CORS origin, default `http://localhost:5173`), `apiguardian.rate-limit.per-minute` (default 120 per key).

**Use it** (the admin key creates projects and keys; a project key sees only its own project):

```bash
A="X-API-Key: $APIGUARDIAN_ADMIN_KEY"; U=http://localhost:8080/api/v1
curl -s -X POST $U/projects -H "$A" -H 'Content-Type: application/json' -d '{"name":"user-service"}'
# -> {"id":1,...}
curl -s -X POST $U/projects/1/api-keys -H "$A" -H 'Content-Type: application/json' -d '{"label":"ci"}'
# -> {"key":"ag_..."}  shown once; only its hash is stored. Use it as X-API-Key from CI.
# a body with two specs as JSON strings: {"baseSpec": "...", "headSpec": "..."}
curl -s -X POST $U/projects/1/analyses -H "$A" -H 'Content-Type: application/json' --data-binary @analysis.json
curl -s -H "$A" "$U/analyses/1/report?format=markdown"      # also json, console
curl -s -H "$A" $U/me                                         # -> {"admin":true,"projectId":null}; a project key gets its projectId
curl -s -H "$A" $U/projects/1/api-keys                       # id, label, createdAt, revoked (newest first, max 200); never the key
# analysis responses also carry baseSpecId and headSpecId (the stored specs compared)
```

**Consumers and impact** (register who uses which endpoint and field; every later analysis names the consumers a
change breaks; the markdown and console reports have an "Impact by consumer" section with owners):

```bash
curl -s -X POST $U/projects/1/consumers -H "$A" -H 'Content-Type: application/json' \
  -d '{"name":"mobile-app","ownerEmail":"mobile@example.com"}'                        # -> {"id":7,...}
curl -s -X POST $U/consumers/7/usages -H "$A" -H 'Content-Type: application/json' \
  -d '{"method":"GET","path":"/users/{id}","direction":"RESPONSE","fields":["id","name"]}'   # one row per field
curl -s -X POST $U/consumers/7/usages -H "$A" -H 'Content-Type: application/json' \
  -d '{"method":"POST","path":"/users"}'            # no fields (and no direction): the whole endpoint, any change on it hits this consumer
curl -s -H "$A" $U/projects/1/consumers            # consumers with their usages
curl -s -H "$A" $U/projects/1/consumers/matrix     # endpoint -> consumers and fields, from the registry alone
curl -s -X PUT $U/consumers/7 -H "$A" -H 'Content-Type: application/json' -d '{"name":"mobile","ownerEmail":null}'  # full replace
curl -s -X DELETE $U/consumers/7/usages/12 -H "$A"; curl -s -X DELETE $U/consumers/7 -H "$A"
```

Limits: 200 consumers and 5,000 usages per project (409 beyond), 100 fields per request; `direction` needs `fields`. A name is 1-120
characters, compared exactly (NFC and NFD forms, or Cyrillic look-alikes, are different consumers), trimmed, with no comma, control, invisible (such as U+200B, U+202E) or separator characters; JSON bodies
reject unknown properties and non-string values for text fields (400). A registry write briefly locks its project
row (never blocking spec uploads or analyses) and answers 429 with `Retry-After` if it waits more than 5 s. Runs keep the consumers
they named when they were created; owners in a report are looked up when it is rendered. In the markdown report the "Affected consumers" cell is cut at
100 characters and then says "+N more".

Errors raised by Tomcat itself (a `%00` in the path, `TRACE`, a malformed request line) are Tomcat's own HTML or
empty 400 responses, not the JSON body. A blank `APIGUARDIAN_ADMIN_KEY` means no admin exists: only project keys
work, and projects can then not be created. The default database password `changeme` in `application.yml` is for
local development only; `docker-compose.yml` requires `DB_URL`, `DB_USER` and `DB_PASSWORD`. Project keys look like `ag_` plus 43 URL-safe
characters; any other `X-API-Key` is refused with 401 without a database query.

Limits: an analysis is refused (400 `INVALID_SPEC`) when it finds more than 10,000 changes
(`apiguardian.analysis.max-changes`; the 600-endpoint probe has 3,600), at most 4 analyses run at once and another
waits up to 10 s, then gets 429 `RATE_LIMITED`. Every 429 from the server's own checks (analyses, a busy consumer
registry) carries `Retry-After: 5`. An analysis whose changes name more than 200,000 consumers in total (or 5,000,000
characters of names; each change names every consumer it hits) is refused with 400 `INVALID_SPEC` and stores nothing
(`apiguardian.analysis.max-consumer-names`, `max-consumer-chars`; the 3,600-change probe with 10 consumers uses 36,000). Bodies over 12 MB get 413 (chunked bodies are counted as they are read, only for callers with a valid key), specs over 5 MB get 400, and each key gets 429 with `Retry-After` after
`per-minute` requests. Every error is JSON: `{"timestamp","status","error","message","path"}`.

Behind a TLS-terminating proxy, set `SERVER_FORWARD_HEADERS_STRATEGY=framework` (and make the proxy set
`X-Forwarded-Proto` and `X-Forwarded-Host`). Without it the server sees `http://internal-host` as its own origin, so
a browser POST from the Swagger UI on the public `https://` address looks cross-origin to CORS and is refused. It is
off by default because anyone who can reach the server directly can forge these headers; turn it on only when the
proxy is the sole way in.

## Dashboard

A React app in [dashboard/](dashboard/README.md) shows projects, runs, spec history and diffs, the consumer registry
and matrix, and settings (including API keys). Run it with `cd dashboard && npm ci && npm run dev` (node 22.22+ or 24.15+), set
`VITE_API_URL` to the server and the server's `DASHBOARD_URL` to the dashboard origin, then sign in by pasting an API key.
`npm run build` produces static files for any web host.

## Use it on pull requests

Copy `.github/workflows/api-guardian-check.yml` into the API repo, and publish a release jar
(push a `v*` tag: `release.yml` attaches `api-guardian-cli.jar`; the file downloads it from `Vaishnavi-polnati/api-guardian`). The check posts one PR comment and **updates the
same comment** on every push (hidden marker `<!-- api-guardian -->`). Make it required: see
[docs/github-setup.md](docs/github-setup.md).

**With the server:** send `"postToGitHub": true` (plus `prNumber`) on an analysis and the server posts or updates the
PR comment itself, using `APIGUARDIAN_GITHUB_TOKEN` or a GitHub App (`GITHUB_APP_ID`, `GITHUB_PRIVATE_KEY`). The
project needs `repoFullName`. A failed post does not fail the request: the 201 response gets one extra `warnings`
entry (not stored). Example workflow: `samples/workflows/api-guardian-server.yml`; details and the config table in
[docs/github-setup.md](docs/github-setup.md).

## Consumers

```yaml
consumers:
  - name: Billing Service
    owner: billing-team@example.com
    uses:
      - { method: GET, path: "/users/{id}", response: [id, email] }   # quote paths that contain { }
```

A use without `request`/`response` lists means "this consumer is hit by any change on the endpoint". A change on
a nested field matches a parent or child path (`user` matches `user.address.city`). Changes that hit every caller
(a new required parameter, a removed endpoint, a new security requirement) name every consumer of that endpoint.

## Rules

43 change types, direction-aware. Full table with reasons: [docs/rules.md](docs/rules.md). Examples:

| Change | Request | Response |
|---|---|---|
| Required property added | BREAKING | SAFE |
| Property removed | RISKY (BREAKING if `additionalProperties: false`) | BREAKING |
| Enum value added | SAFE | RISKY |
| Enum value removed | BREAKING | SAFE |
| Becomes nullable | SAFE | BREAKING |

Override any of them in `apiguardian.yml` (`samples/apiguardian.yml`).

## Layout

```
core/     plain Java 21 library, no framework: parser, model, diff, rules, impact, semver, reports
cli/      Picocli command line, packaged as a fat jar
server/   Spring Boot REST service over core, PostgreSQL storage
dashboard/ React single-page app for the server (static build, see dashboard/README.md)
samples/  demo specs, consumers file, config
docs/     architecture, rules, decisions, GitHub setup; docs/superpowers/plans: the phase 5 design plan
```

Architecture and the reasons behind the main decisions: [docs/architecture.md](docs/architecture.md),
[docs/decisions.md](docs/decisions.md).

## Quality numbers (measured)

- Tests: 132 core + 12 CLI, all passing. 80+ spec-pair cases; a test checks that every change type has one.
- Hostile input: a YAML alias bomb is rejected (exit 2) in about 3 s; PR comments are capped to stay under GitHub's limit.
- Coverage (JaCoCo, from the last full `mvn verify` of this build): core 94.8% lines / 85.1% branches, server
  95.9% lines / 87.0% branches. Reports: `core/target/site/jacoco/index.html`, `server/target/site/jacoco/index.html`.
- Speed: a generated 600-endpoint spec with 40 interlinked, self-referencing schemas diffs in about 3.8 s
  including JVM start.
- Server: 175 tests, Phase 7 (GitHub webhook, check runs, client) included (HTTP, filter and unit tests, run on embedded PostgreSQL, no Docker needed); the server jar was started
  against embedded PostgreSQL and answered `/health` and a full project, key, analysis, report round trip.
- Dashboard: 107 tests (Vitest, API mocked), `npm run lint` and `npm run build` clean; diffing two 20,000-line specs took under 1 s in the jsdom tests.
- Not yet run on real public specs (Stripe, GitHub). That needs network access and is the next validation step.

## Limitations

- OpenAPI 3.0 and 3.1, plus Swagger 2.0 through swagger-parser's converter. No GraphQL, gRPC or AsyncAPI.
- Only local `#/components/...` references are followed. Remote `$ref`s are never fetched (SSRF) and are
  reported as warnings, so a change inside a remote file is not seen.
- Recursive schemas are cut at the first repeat; the repeated part is not compared.
- A renamed parameter is reported as removed plus added (rename detection is a later phase).
- `exclusiveMinimum/Maximum`, `readOnly/writeOnly` and `style/explode` are not compared.
- The server does not read `.apiguardian-consumer.yml` files or notify owners. PR comments come from `postToGitHub` or from the GitHub App webhook (one project per
  repository; check runs need an App). Analysis through the API is synchronous.
- A format change compares only a small list of known widenings (`int32` to `int64`, `float` to `double`).

## License

MIT, see [LICENSE](LICENSE).
