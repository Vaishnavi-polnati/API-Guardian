# Decisions

Short notes on where this implementation differs from the project guide, and why.

| Decision | Why |
|---|---|
| Own model instead of swagger-parser objects | The diff does not depend on a library; model records are plain and easy to test |
| `resolve=false`, local refs resolved by us | Guarantees no network access (SSRF) and gives full control over recursion |
| Severity table in `DefaultRule` instead of one class per rule | 43 near-identical classes would be boilerplate. `Rule` is still an interface; `FormatChangedRule` shows a rule with its own logic, and config overrides cover per-team changes |
| Direction-specific change types (`PROPERTY_ADDED_REQUIRED`, `NULLABLE_ADDED` ...) | The differ stays neutral; the rule only needs the type and the direction |
| Fixtures are inline in `DiffCasesTest` instead of folders of `base.yaml`/`head.yaml`/`expected.json` | One row per case is shorter to write and review; a new case is one line |
| Effective security is compared per operation | Global security changes would otherwise be reported once globally and miss operations that override it |
| Doc-only changes are always collected but hidden by default | Lets semver say PATCH for a doc-only change without spamming reports |
| Parameter rename is reported as removed (RISKY) plus added | Needs rename detection (phase 9) to be reported as one BREAKING rename |
| consumers.yml paths with `{}` must be quoted in flow style | `{id}` inside `{ ... }` is invalid YAML; the guide's own example had this problem |
| Recursive nodes are not compared | Keeps diffing finite; a change inside the recursive part is reported where the schema is first expanded |
| Embedded PostgreSQL (zonky) instead of Testcontainers | Tests and `DevServer` run on a machine without Docker; the same PostgreSQL 16 binaries, so Flyway and SQL behave as in production |
| MockMvc instead of REST Assured | Runs in the same JVM, no extra dependency; the filters (CORS, key, limits) are part of the MockMvc chain |
| Analysis is synchronous until phase 7 | One request runs parse, diff and store; async execution only pays off with webhooks and GitHub posting (phase 7) |
| Specs and report text in TEXT columns | PostgreSQL TEXT has no practical limit and no cost over VARCHAR; sizes are limited by the API (5 MB per spec, 12 MB per request) |
| Admin key from `APIGUARDIAN_ADMIN_KEY` | One bootstrap secret creates projects and keys; project keys are 32 random bytes, shown once, stored as SHA-256 only. Without it no admin exists |
| `consumers` and `consumer_usages` tables exist but are unused | Created by the guide's schema now so phase 6 needs no migration of existing data; no endpoint writes them yet |
| Consumer names must not contain commas (phase 6) | `affectedConsumers` is stored as one comma-joined column, so a comma would split a name when read back |
| Size budgets in `SpecConverter` and `DiffEngine`, exceeding one is a 400 `INVALID_SPEC` | A small spec can expand into a huge model through `$ref`s. `SpecConverter`: at most 200,000 schema expansion steps and 30 nested refs. `DiffEngine`: 1,000,000 comparison steps, 100,000 changes and 50,000,000 characters of change text. Over the budget the CLI exits 2 and the server answers 400, never a hang or an out-of-memory error |
| Rate limit is in memory, per key, per server instance | One instance in this phase; buckets exist only for valid keys and the least recently used of 10,000 is dropped. Several instances would need a shared store |
| `server.forward-headers-strategy` stays off | See the README: forged `X-Forwarded-*` headers when the server is directly reachable; the operator turns it on behind a proxy |
| Server excludes the plain `swagger-core`, `swagger-models` and `swagger-annotations` that swagger-parser brings | springdoc brings the `-jakarta` twins with the same packages. With both on the classpath `/v3/api-docs` fails (`javax.xml.bind` missing). The server therefore runs the parser on the 2.2.22 jakarta artifacts, while `core` and its tests use 2.2.21: a version skew that only the server tests (which parse the samples) cover. A swagger-parser upgrade must be checked in both |
| Request bodies are counted while read, not buffered, and only for callers with a valid key | A 12 MB chunked body from an anonymous caller would otherwise cost tens of MB of heap before the 401. Tomcat ignores a Content-Length sent next to `Transfer-Encoding: chunked` (tested with a raw socket), so any request with that header is counted |
| Analyses are capped at 10,000 changes, 4 run at once, and detected changes are inserted in batches | A request with a shared schema referenced from 1,000 paths produced about 99,000 changes, 20 s of one-row inserts and 12 concurrent copies emptied the 10-connection pool (even GET returned 500). The cap sits above the legitimate 3,600-change probe; the core cap (100,000) is unchanged because the cost was in storing, not diffing. `detected_changes` ids come from a sequence (V2, allocation 50) so Hibernate can batch, with `reWriteBatchedInserts` |
| Nothing is stored before both specs parse and the comparison is within limits | A refused comparison left orphan `spec_versions` rows. Specs are stored (outside a transaction, deduplicated) only after success |
| Hibernate's `SqlExceptionHelper` logger is off | It logged every expected race (duplicate upload, pool timeout) at ERROR with SQL text. The exception still reaches `GlobalExceptionHandler`, which logs unexpected ones with a stack trace and conflicts as a warning |
| Unknown-looking `X-API-Key` values are refused before the database | Only `ag_` + 43 URL-safe characters can be a project key, so random strings cost no query. The admin key is checked first and can be any string |
