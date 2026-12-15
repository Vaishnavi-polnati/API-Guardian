# Phase 5: Server and Database Implementation Plan

**Goal:** A Spring Boot REST service (`server/` module) over the existing `core` library that stores projects,
spec versions and analysis runs in PostgreSQL, protected by API keys.

**Spec (binding authority):** `API_GUARDIAN_PROJECT_GUIDE.md` sections 12 (server), 13 (database), 14 (REST API),
21 (security), 22 (configuration), 25 (Phase 5 checklist).

**Out of scope (later phases):** consumer endpoints and impact (6), GitHub posting and webhooks (7),
dashboard (8), async execution (arrives with webhooks in 7), AI, drift.

## Global Constraints

- Java 21, Spring Boot 3.3.5, PostgreSQL 16, Flyway. Base package `dev.apiguardian.server`.
- `core` stays framework-free. Do not change `core` or `cli` behaviour; they have 112 passing tests.
- No Docker and no installed PostgreSQL on this machine. Tests use embedded PostgreSQL
  (`io.zonky.test:embedded-postgres:2.0.7`, binaries BOM `io.zonky.test.postgres:embedded-postgres-binaries-bom:16.4.0`).
  Never write tests that need Docker.
- No git commits, no pushes. Leave changes in the working tree.
- Build: from the repo root in Git Bash:
  `export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot"; export PATH="/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot/bin:/c/Users/VYSHU/tools/apache-maven-3.9.9/bin:$PATH"; mvn -B -q verify`
- Parent `pom.xml` already imports jackson-bom 2.17.2 and junit-bom 5.10.3. Import `spring-boot-dependencies`
  in `server/pom.xml` only, so `core` and `cli` dependency versions do not move.
  swagger-parser (from core) and springdoc 2.6.0 must resolve to the same swagger-core version (2.2.22);
  check with `mvn -pl server -am dependency:tree` and pin if they differ.
- Base path of the REST API: `/api/v1`. Auth header: `X-API-Key`.
- Every error response has this JSON body, including 401/403/413/429 produced by filters:
  `{"timestamp": "...", "status": 400, "error": "INVALID_SPEC", "message": "...", "path": "/api/v1/..."}`
  Codes: INVALID_SPEC, VALIDATION_ERROR, UNAUTHORIZED, FORBIDDEN, PROJECT_NOT_FOUND, NOT_FOUND, CONFLICT,
  PAYLOAD_TOO_LARGE, RATE_LIMITED, INTERNAL_ERROR. A 500 message never contains exception text, SQL or stack traces.
- API keys: 32 random bytes from `SecureRandom`, shown once, only the SHA-256 hex stored, never logged.
- Spec content is never logged. A spec is rejected over 5 MB (`SpecParser.MAX_BYTES`).
- A string containing the NUL character is a 400, never a 500 (PostgreSQL cannot store it).
- Database access only through Spring Data JPA / parameterised queries.
- Style: match `core` (records for DTOs, constructor injection, no Lombok, short why-comments only).
  Smallest code that works; no interfaces with one implementation, no mapper library.
- Tests use JUnit 5, AssertJ, Spring `MockMvc` (not REST Assured). Test output must be clean of stack traces
  for expected errors.

## File structure

```
server/pom.xml
server/src/main/java/dev/apiguardian/server/
  ServerApplication.java
  entity/      Project, ApiKey, SpecVersion, AnalysisRun, DetectedChange
  repository/  one Spring Data interface per entity
  exception/   ApiException, ApiError, GlobalExceptionHandler
  security/    ApiKeys, ApiKeyFilter, Caller, Access, SecurityConfig
  service/     ProjectService, SpecVersionService, AnalysisService, ReportService
  controller/  ProjectController, SpecController, AnalysisController
  dto/         request and response records
  config/      limits, rate limit, CORS wiring
server/src/main/resources/application.yml, db/migration/V1__init.sql
server/src/test/java/dev/apiguardian/server/  IntegrationTest base + one test class per area
```

---

### Task 1: Server module, schema, entities

**Files:** create `server/pom.xml`, `ServerApplication`, `application.yml`, `db/migration/V1__init.sql`,
`entity/*`, `repository/*`, test `IntegrationTest` (base) and `SchemaTest`. Modify parent `pom.xml`
(add `<module>server</module>`).

**Produces (later tasks rely on these):**
- Entities with getters and a constructor for required fields; setters only where a later update needs them
  (`Project` settings, `ApiKey.revoked`, `AnalysisRun` result fields).
- Repositories: `ProjectRepository` (`existsByName`, `existsByNameAndIdNot`),
  `ApiKeyRepository` (`findByKeyHashAndRevokedFalse`, `findByIdAndProjectId`),
  `SpecVersionRepository` (`findByProjectIdAndSpecHash`, `findByIdAndProjectId`, newest-first list by project, max 100),
  `AnalysisRunRepository` (newest-first list by project, max 100),
  `DetectedChangeRepository` (`findByRunIdOrderById`).
- `IntegrationTest`: abstract `@SpringBootTest @AutoConfigureMockMvc` base that starts ONE embedded PostgreSQL per
  JVM (static) and sets the datasource with `@DynamicPropertySource`; sets
  `apiguardian.security.admin-key=test-admin-key-0123456789`.

**Schema:** guide section 13.2 exactly (all tables including consumers and consumer_usages, all indexes), with these
changes:
- `analysis_runs` gets extra columns so a stored run renders exactly as first returned:
  `warnings TEXT` (newline-separated), `fail_on VARCHAR(20) NOT NULL`, `base_version TEXT`, `head_version TEXT`,
  `suggested_version TEXT`.
- `detected_changes.path`, `.location`, `.field_path` are `TEXT`, not VARCHAR(300): nested field paths from
  recursive schemas exceed 300 characters and the insert would fail.
- Deleting a project must delete everything under it (verify the two `spec_versions` foreign keys on
  `analysis_runs` do not block the cascade).

**application.yml:** guide 22.1 datasource/flyway/jpa settings with the same env variable names, plus
`spring.jpa.open-in-view: false`, `server.error.include-message: never`,
`apiguardian.security.admin-key: ${APIGUARDIAN_ADMIN_KEY:}`, `apiguardian.cors.allowed-origin: ${DASHBOARD_URL:http://localhost:5173}`,
`apiguardian.rate-limit.per-minute: 120`, health exposed at `/health` (`management.endpoints.web.base-path: /`,
expose only `health`). No GitHub or AI properties yet.

**Notes:** `ddl-auto: validate` must pass. `CHAR(64)` columns need `@JdbcTypeCode(SqlTypes.CHAR)`.
`TIMESTAMPTZ` maps to `Instant`. Add only the starters this task needs: web, data-jpa, validation, actuator,
flyway (`flyway-core` + `flyway-database-postgresql`), postgresql driver. Security comes in task 2.

**Tests (`SchemaTest`):** context starts; all seven tables exist; saving a Project + SpecVersion + AnalysisRun +
DetectedChange with a 2,000-character field path round-trips; duplicate (project, spec_hash) violates the unique
constraint; deleting the project removes its specs, runs and changes; `GET /health` returns 200 `{"status":"UP"}`.

---

### Task 2: API key auth, error handling, projects and keys

**Files:** `exception/*`, `security/*`, `service/ProjectService`, `controller/ProjectController`, `dto/*`,
add `spring-boot-starter-security`; test `ProjectApiTest`.

**Produces:**
- `ApiException extends RuntimeException` with `HttpStatus status` and `String code`; static factories
  `invalidSpec(msg)`, `validation(msg)`, `projectNotFound(id)`, `notFound(msg)`, `conflict(msg)`, `forbidden()`.
- `ApiError(Instant timestamp, int status, String error, String message, String path)`.
- `Caller(boolean admin, Long projectId)` is the Spring Security principal.
- `Access` bean: `requireAdmin()` (403 otherwise), `requireProject(long projectId)` (admin, or a key of that
  project, else 403), `canSee(long projectId)` boolean.
- `ProjectService.require(long id)` returns the entity or throws PROJECT_NOT_FOUND.

**Auth rules:**
- Missing, unknown or revoked key: 401 UNAUTHORIZED. Valid key without the right: 403 FORBIDDEN.
- Admin key comes from `apiguardian.security.admin-key`. Blank means no admin exists (admin endpoints all fail).
  Set but shorter than 16 characters: application fails to start. Compare in constant time
  (`MessageDigest.isEqual` on SHA-256 digests).
- Project keys look up by SHA-256 hex of the presented key, `revoked = false`. Key format `ag_` + base64url of
  32 random bytes.
- Authorisation is checked BEFORE looking the resource up, so a project key cannot probe other project ids.
- Public without a key: `/health`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`, CORS preflight.
  Everything else needs a key. Stateless, CSRF disabled (no cookies), no form login, no default user
  (no generated password in the log).
- CORS: only `apiguardian.cors.allowed-origin`; allow headers `X-API-Key`, `Content-Type`.

**Endpoints (guide 14.1):**

| Method and path | Who | Result |
|---|---|---|
| POST `/api/v1/projects` | admin | 201 + project |
| GET `/api/v1/projects` | admin | list |
| GET `/api/v1/projects/{id}` | admin or own key | project |
| PUT `/api/v1/projects/{id}` | admin | updated project (full replace, same validation as create) |
| DELETE `/api/v1/projects/{id}` | admin | 204 |
| POST `/api/v1/projects/{id}/api-keys` body `{"label": "ci"}` (optional body) | admin | 201 `{id, key, label, createdAt}` |
| DELETE `/api/v1/projects/{id}/api-keys/{keyId}` | admin | 204 (404 if the key is not of that project) |

Project fields: `name` (required, not blank, max 120, unique, duplicate is 409), `repoFullName` (optional,
`owner/repo` pattern, max 200), `specPath` (default `openapi.yaml`, max 300), `defaultBranch` (default `main`,
max 100), `failOn` (`BREAKING` default, `RISKY`, `NONE`), `createdAt`. Key label max 100.

**Error handler** maps: bean validation and unreadable JSON and wrong path variable type to 400 VALIDATION_ERROR,
unknown route to 404 NOT_FOUND, wrong method to 405 (code VALIDATION_ERROR), unsupported media type to 415
(VALIDATION_ERROR), `DataIntegrityViolationException` to 409 CONFLICT (covers the duplicate-name race),
anything else to 500 INTERNAL_ERROR with a fixed message and the cause logged.

**Tests:** 401 without key, with wrong key, with revoked key; 403 for a project key on admin endpoints and on
another project (also for a non-existing project id); happy path CRUD; key returned once, only hash in DB;
duplicate name 409; blank and over-long name, bad failOn, NUL in name, broken JSON all 400 with the error body;
admin 404 on missing project; delete cascades keys; CORS preflight allowed origin vs other origin.

---

### Task 3: Spec versions and validate

**Files:** `service/SpecVersionService`, `controller/SpecController`, `dto/*`; test `SpecApiTest`.

**Consumes:** `Access`, `ProjectService.require`, `ApiException`, `core`'s `SpecParser`.

**Produces:** `SpecVersionService.store(Project, String content, String branch, String sha)` returning
`Stored(SpecVersion version, boolean created, ApiSpec spec, List<String> warnings)`;
`SpecVersionService.require(long projectId, long specId)` (404 NOT_FOUND if absent or of another project).

**Behaviour (guide 14.2, 14.6):**
- POST `/api/v1/projects/{id}/specs` body `{content, branch?, sha?}`: parse first; unparseable is 400
  INVALID_SPEC with the parser's messages, nothing stored. New content: 201. Same content already stored for this
  project (SHA-256 of the UTF-8 bytes): 200 and the existing row. Two concurrent identical uploads must both
  succeed with one row (handle the unique violation by re-reading; remember that a constraint violation marks the
  surrounding transaction rollback-only).
- `version_label` = `info.version`, truncated to 60 characters. `branch` max 200, `sha` max 64 (longer is 400).
- Response: `{id, versionLabel, specHash, branch, gitSha, createdAt, warnings}`.
- GET `/api/v1/projects/{id}/specs`: newest first, max 100, no content.
- GET `/api/v1/projects/{id}/specs/{specId}`: same fields plus `content`.
- POST `/api/v1/validate` body `{content}`, any valid key: 200 `{valid: true|false, errors: [], warnings: []}`
  (an invalid spec is a successful validation request, not an error). NUL or blank content: 400.
- All `/projects/{id}/...` routes: admin or that project's key.

**Tests:** 201 then 200 dedupe; same content in two projects is two rows; invalid spec 400 and nothing stored;
missing content 400; NUL 400; over 5 MB rejected (400 or 413); long `info.version` stored truncated; history order;
other project's key 403; spec id of another project 404; validate valid and invalid; parallel duplicate upload
(2+ threads) yields one row and no 500.

---

### Task 4: Analyses and reports

**Files:** `service/AnalysisService`, `service/ReportService`, `controller/AnalysisController`, `dto/*`;
test `AnalysisApiTest`.

**Consumes:** `SpecVersionService`, `Access`, `core`'s `ApiGuardian.analyze(base, head, GuardianConfig.defaults(),
List.of(), failOn, warnings)`, renderers, `SemverSuggester.nextVersion`.

**Behaviour (guide 14.3):**
- POST `/api/v1/projects/{id}/analyses` body
  `{baseSpec | baseSpecId, headSpec | headSpecId, prNumber?, headSha?, branch?, postToGitHub?}`.
  Exactly one of content or id for each side, else 400. Inline content goes through
  `SpecVersionService.store` (deduped; `branch`/`headSha` are recorded on the head). Unparseable: 400
  INVALID_SPEC saying whether base or head, no run row. An id from another project: 404.
- `failOn` is the project's setting. Parser warnings are prefixed `base: ` / `head: ` like the CLI's
  `DiffCommand`. `postToGitHub: true` adds the warning "postToGitHub is not supported yet" and changes nothing.
- Persist the run (`status` COMPLETED, counts, `suggested_bump`, `passed`, `warnings`, `fail_on`, `base_version`, `head_version`,
  `suggested_version`, `completed_at`) and every
  change including DOC_CHANGED (`affected_consumers` comma-joined) in ONE transaction: no run without its changes.
- 201 response: `{runId, status, passed, suggestedBump, suggestedVersion, prNumber, createdAt,
  summary: {breaking, risky, safe}, warnings: [], changes: [{type, severity, direction, method, path, location,
  fieldPath, oldValue, newValue, message, affectedConsumers}]}`.
- GET `/api/v1/projects/{id}/analyses`: newest first, max 100, run fields without changes.
- GET `/api/v1/analyses/{runId}`: the full response rebuilt from the database; it must equal the POST response
  (same change order).
- GET `/api/v1/analyses/{runId}/report?format=markdown|json|console` (default markdown): rebuild an
  `AnalysisResult` and use core's renderers (`console`: no color, include safe). Content types `text/markdown`,
  `application/json`, `text/plain`, UTF-8. Unknown format: 400.
- `/analyses/{runId}` routes: a key of another project gets 404 (not 403), same as a missing run.

**Tests:** breaking pair (use `samples/user-service-v1.yaml` and `-v2-breaking.yaml`) gives passed=false, MAJOR,
3 breaking; fixed pair passes; by ids; both or neither of content/id 400; unparseable head 400 and no run row;
project failOn RISKY and NONE honoured; GET equals POST; history; report in three formats equals what core
renders for the same specs (at least: markdown starts with `<!-- api-guardian -->` and names a removed field);
other project's key 404; deep field path over 300 characters persists (self-referencing schema); delete project
with runs works.

---

### Task 5: Limits, packaging, API docs, documentation

**Files:** `config/*`, `server/pom.xml` (springdoc 2.6.0, bucket4j), `server/Dockerfile`, `docker-compose.yml`,
`.dockerignore`, test-source `DevServer`, tests `LimitsTest`; modify `README.md`, `docs/architecture.md`,
`docs/decisions.md`, `.gitignore` if needed.

**Behaviour:**
- 413 and 429 responses still carry the CORS headers for the allowed origin.
- Request body over 12 MB: 413 PAYLOAD_TOO_LARGE, both with a Content-Length header and chunked (count the bytes).
- Rate limit per caller (each API key and the admin separately), `apiguardian.rate-limit.per-minute` requests per
  minute using Bucket4j (`com.bucket4j:bucket4j_jdk17-core`): 429 RATE_LIMITED with a `Retry-After` header.
  Public endpoints are not limited. Revoked/unknown keys get no bucket (no memory growth from random keys).
- springdoc: `/swagger-ui.html` and `/v3/api-docs` work without a key and document the `X-API-Key` header.
- `server/Dockerfile`: guide 22.3, built with the repository root as context, non-root user.
  `docker-compose.yml`: guide 22.2 without the dashboard service, `build: {context: ., dockerfile: server/Dockerfile}`,
  passes `APIGUARDIAN_ADMIN_KEY` from the environment (no default), db healthcheck with `depends_on` condition.
  These cannot be run on this machine: say so in the report.
- `DevServer` (test sources): `main` that starts embedded PostgreSQL and the application, so
  `mvn -pl server -am spring-boot:test-run` runs the server without Docker. Admin key from
  `APIGUARDIAN_ADMIN_KEY`. Verify it really starts and `GET /health` answers, then stop only the process you started.
- README: a "Server" section (run locally without Docker, with Docker, create a project and key, run an analysis
  with curl), update the Status paragraph (phase 5 built), test counts. `docs/decisions.md`: embedded PostgreSQL
  instead of Testcontainers, MockMvc instead of REST Assured, synchronous analysis until phase 7, TEXT columns,
  admin key, consumers tables created but unused until phase 6.

**Tests:** 413 both ways; 429 after the limit with a tiny configured limit and a different key still served;
`/v3/api-docs` 200 without key and lists `/api/v1/projects`.
