# Phase 6: Consumer Registry and Impact on the Server

**Goal:** Projects can register consumers and the endpoints/fields they use. Every analysis then names the
consumers each change breaks, and reports show impact per consumer.

**Spec (binding authority):** `API_GUARDIAN_PROJECT_GUIDE.md` sections 13.2 (tables `consumers`, `consumer_usages`),
14.4 (consumer endpoints), 16 (registry and matching rules), 25 Phase 6.

**Supersedes nothing.** Builds on the Phase 5 plan `2026-12-15-phase5-server.md` (same Global Constraints still apply
unless changed below).

**Out of scope:** `.apiguardian-consumer.yml` upload endpoint, notifications (16.5), GitHub posting (Phase 7),
dashboard (Phase 8). `core`'s `ImpactAnalyzer` already exists; change it only if a task below says so.

## Global Constraints

Everything in the Phase 5 plan's Global Constraints, plus:
- No commits and no pushes unless the user asks. Leave changes in the working tree.
- Build and verify from the repo root in Git Bash:
  `export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot"; export PATH="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot/bin:/c/Users/VYSHU/tools/apache-maven-3.9.9/bin:$PATH"; mvn -B -q clean verify`
  It must exit 0 in a few minutes (currently about 100 s). Raw-socket or concurrency tests need hard timeouts.
- Flyway: never edit `V1` or `V2`. Schema changes go in `V3__consumers.sql`; `ddl-auto: validate` must pass and a
  migration test must prove V3 applies over existing data.
- Authorisation rules as in Phase 5: admin, or a key of that project. Check access BEFORE looking up the resource.
  For routes keyed by consumer id (`/consumers/{cid}...`) the consumer is looked up first to find its project; a
  caller without access to that project gets the same 404 NOT_FOUND as a missing consumer (never 403, never a
  different message or timing).
- Every string stored: reject NUL (400), enforce the column length (400, never a 500 or silent truncation).
- A consumer name is 1-120 characters after trimming, no comma, no control characters (commas would break the
  comma-joined `affected_consumers` text).
- Abuse bounds (cheap, tested): at most 200 consumers per project and 5,000 usages per project (409 CONFLICT with a
  clear message beyond that). Impact analysis cost must stay bounded for 5,000 usages x 10,000 changes: no
  quadratic scan per request (index usages by method+path in `ImpactAnalyzer` if it is not already).
- Error body format, codes, logging rules (no spec content, no secrets) as in Phase 5.
- Style: match the server (records for DTOs, constructor injection, no Lombok, short why-comments).

## Task 1: Consumer registry endpoints

**Files:** `V3__consumers.sql`, entities `Consumer`, `ConsumerUsage` (server entity; name it so it does not clash
with core's `ConsumerUsage`), repositories, `ConsumerService`, `ConsumerController`, DTOs, tests
(`ConsumerApiTest`, migration test extension).

**Schema (V3):** the guide's `consumer_usages.direction` is `NOT NULL` but a usage of a whole endpoint (no fields)
must be representable (core's `ConsumerUsage` has `direction == null` = any direction, `fieldPath == null` = whole
endpoint). Make `direction` nullable. The guide's UNIQUE constraint does not deduplicate NULLs in PostgreSQL:
replace it with a unique index over
`(consumer_id, http_method, path, COALESCE(direction,''), COALESCE(field_path,''))`.
Add indexes needed by the queries (`consumers(project_id)`, `consumer_usages(consumer_id)`). Keep the guide's
VARCHAR lengths and validate against them.

**Endpoints (guide 14.4), base `/api/v1`:**

| Method and path | Who | Result |
|---|---|---|
| POST `/projects/{id}/consumers` body `{name, ownerEmail?, description?}` | admin or project key | 201 consumer; duplicate name in the project 409 |
| GET `/projects/{id}/consumers` | same | list with usages, name order |
| PUT `/consumers/{cid}` full replace of name/ownerEmail/description | same (via consumer's project) | 200; rename conflict 409 |
| DELETE `/consumers/{cid}` | same | 204 (usages cascade) |
| POST `/consumers/{cid}/usages` body `{method, path, direction?, fields?}` | same | 201 list of created usages |
| DELETE `/consumers/{cid}/usages/{uid}` | same | 204; usage of another consumer 404 |
| GET `/projects/{id}/consumers/matrix` | same | see Task 2 |

Rules: `method` is an `HttpMethod` name (case-insensitive input, stored upper case); `path` starts with `/`, max 300,
no NUL; `direction` is REQUEST or RESPONSE; `fields` is a list of field paths (each max 300, non-blank). One POST
with `fields` creates one usage row per field; without `fields` it creates one whole-endpoint usage (`direction`
must then be omitted: core matches a whole-endpoint usage in either direction, so `direction` without `fields` is 400).
`fields` without `direction` is 400. At most 100
fields per request. Re-posting an identical usage is idempotent (200 with the existing rows, no duplicate, no 500;
handle concurrent identical posts). `ownerEmail` is optional, max 200, simple format check (one `@`, no spaces or
control characters); not verified or used for sending anything. Updating a consumer never changes stored past runs.

**Tests:** CRUD happy paths; auth matrix (no key 401, other project's key gets 404 on `/consumers/{cid}...` and 403
on `/projects/{id}/...` as in Phase 5 for unknown or foreign ids, admin ok); validation (blank, comma, NUL,
too-long, bad method, bad direction, fields without direction, 101 fields); duplicates; the caps (200 consumers,
5,000 usages; use a lowered test property if one exists or insert rows directly to reach the cap cheaply);
cascade on consumer and project delete; concurrent duplicate usage posts; V3 migration over V2 data.

## Task 2: Impact in analyses, reports and the matrix

**Files:** `AnalysisService`, `ReportService`, `ConsumerService` (matrix), controller/DTO additions, core
`ImpactAnalyzer` only if it needs an index for the bound above; tests (`ImpactApiTest`, core impact test if core
changes), README, `docs/decisions.md`, `docs/architecture.md`.

**Behaviour:**
- On every analysis, load the project's consumers and usages with ONE query (no N+1) and pass them to
  `ApiGuardian.analyze(..., List<ConsumerUsage> usages, ...)` as core usages
  (`consumer` name, `owner` = ownerEmail, method, path, direction, fieldPath). Persist each change's
  `affected_consumers` (comma-joined names) as today. The analysis response already has `affectedConsumers` per
  change; the matching rules of guide 16.3 are core's job and are unchanged.
- Reports (markdown, json, console) rebuilt from the database must show the same "Impact by consumer" section a
  direct core render would show, including owners. For a stored run, owners come from the current consumers (looked
  up by the names in the stored changes); a consumer deleted since the run still shows by name without owner. Pass
  `consumerOwners` to the rebuilt `AnalysisResult` accordingly. GET `/analyses/{id}` must still equal the POST
  response.
- Matrix: GET `/projects/{id}/consumers/matrix` returns
  `{"consumers": [{"id","name"}], "endpoints": [{"method","path","consumers": [{"name","direction","fields":[...]}]}]}`
  built from the registry only (no analysis), sorted by path then method then consumer name, bounded by the
  registry caps, one query per table.
- Consumer registry changes do not rewrite old runs. A run created while a consumer is registered keeps the
  consumers named in its stored changes forever.

**Tests (end to end over HTTP):** register consumers with whole-endpoint, response-field, request-field and
nested-field usages; analyse `samples/user-service-v1.yaml` vs `-v2-breaking.yaml` and assert exactly which
consumers are named on which changes (field removed affects a consumer of that field and of the whole endpoint, not
a consumer of another field; path removed affects every consumer of the endpoint; direction mismatch does not
match; method/path mismatch does not match; a consumer with a similar prefix field name such as `email` vs
`emailVerified` is not affected by a change to the other); report formats show impact and owners; GET equals POST;
deleting a consumer afterwards keeps old runs readable; cross-project isolation (a consumer of project A never
appears in project B's analysis); matrix output and ordering; performance bound test (5,000 usages x a few
thousand changes finishes in seconds, not minutes). Update README (consumer endpoints with curl, impact in
reports), `docs/decisions.md` (nullable direction and unique index, caps, no commas in names, owners resolved at
render time), `docs/architecture.md`; README test counts from the real run.
