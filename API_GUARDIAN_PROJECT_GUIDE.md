# API Guardian — Complete Project Guide (A to Z)

> Intelligent API contract and breaking-change detector.
> Catches API changes that would break other applications **before** they are deployed.

---

## Table of Contents

1. [Project Overview](#1-project-overview)
2. [Background: APIs and Contracts](#2-background-apis-and-contracts)
3. [Goals and Non-Goals](#3-goals-and-non-goals)
4. [Core Concepts and Glossary](#4-core-concepts-and-glossary)
5. [End-to-End Workflow](#5-end-to-end-workflow)
6. [System Architecture](#6-system-architecture)
7. [Tech Stack](#7-tech-stack)
8. [Project Structure](#8-project-structure)
9. [Module 1: Core Library](#9-module-1-core-library)
10. [Breaking Change Rules](#10-breaking-change-rules)
11. [Module 2: CLI](#11-module-2-cli)
12. [Module 3: Server](#12-module-3-server)
13. [Database Design](#13-database-design)
14. [REST API Specification](#14-rest-api-specification)
15. [GitHub Integration](#15-github-integration)
16. [Consumer Registry and Impact Analysis](#16-consumer-registry-and-impact-analysis)
17. [Semantic Version Suggestion](#17-semantic-version-suggestion)
18. [Report Formats](#18-report-formats)
19. [Advanced Features](#19-advanced-features)
20. [Module 4: Dashboard](#20-module-4-dashboard)
21. [Security](#21-security)
22. [Configuration](#22-configuration)
23. [Testing Strategy](#23-testing-strategy)
24. [Deployment](#24-deployment)
25. [Build Roadmap](#25-build-roadmap)
26. [Documentation and Demo](#26-documentation-and-demo)
27. [Resume and Interview Material](#27-resume-and-interview-material)
28. [Risks and Mitigations](#28-risks-and-mitigations)
29. [Final Checklist](#29-final-checklist)

---

## 1. Project Overview

**Problem.** A developer changes an API (renames a response field, removes a parameter, makes an optional input required). The API server's own tests pass, but other applications that depend on that API suddenly break, usually in production, and nobody on the API team knew those applications existed.

**Solution.** API Guardian monitors API specifications (OpenAPI), compares the old and new versions on every pull request, classifies each difference as **BREAKING**, **RISKY**, or **SAFE**, identifies which registered consumer applications would be affected, and blocks unsafe merges.

**One-line pitch.** "A CI check that tells you which apps your API change will break, before you merge it."

**What gets built:**

| Deliverable | Description |
|---|---|
| Core library | Spec parser, diff engine, rule classifier, report generator (plain Java, no framework) |
| CLI | `apiguardian diff old.yaml new.yaml` |
| Server | Spring Boot REST service with PostgreSQL storage |
| GitHub integration | GitHub Action + PR comments + failing check status |
| Consumer registry | Tracks which apps use which endpoints and fields |
| Dashboard | React UI for projects, version history, diff viewer |
| Extras | Rename detection, semver suggestion, live drift checking, AI migration notes |

---

## 2. Background: APIs and Contracts

- **API**: a defined way for one program to talk to another. A web API exposes URLs over HTTP.
- **Endpoint**: a URL plus HTTP method, e.g. `GET /users/{id}`.
- **Request**: path/query/header parameters plus an optional body.
- **Response**: status code plus a body (usually JSON).
- **Contract / specification**: a machine-readable description of every endpoint, input, and output. The standard format is **OpenAPI** (YAML or JSON).
- **Consumer**: any application that calls the API (mobile app, website, billing service, partner integration).
- **Breaking change**: a change that makes existing consumers fail without any change on their side.

One API serves many consumers written in different languages by different teams. They all depend on the same contract, so one change on the server can hurt several of them at once.

Example contract snippet:

```yaml
openapi: 3.0.3
info: { title: User Service, version: 1.4.0 }
paths:
  /users/{id}:
    get:
      parameters:
        - name: id
          in: path
          required: true
          schema: { type: integer }
      responses:
        "200":
          description: OK
          content:
            application/json:
              schema:
                type: object
                required: [id, name]
                properties:
                  id:    { type: integer }
                  name:  { type: string }
                  email: { type: string }
```

---

## 3. Goals and Non-Goals

### Goals

1. Parse two versions of an OpenAPI spec into an internal model.
2. Detect every difference between them.
3. Classify each difference as BREAKING, RISKY, or SAFE, with direction awareness (request vs response).
4. Report results as console text, JSON, and Markdown.
5. Run automatically on every pull request and fail the check when breaking changes exist.
6. Show which consumer applications are impacted.
7. Suggest the correct semantic version bump.
8. Store spec history and analysis results.

### Non-Goals (for the first version)

- GraphQL, gRPC, or AsyncAPI support (list as future work).
- Automatic code fixes.
- Multi-tenant SaaS billing or user management.
- Validating business logic of the API.

---

## 4. Core Concepts and Glossary

| Term | Meaning |
|---|---|
| OpenAPI | Standard format to describe REST APIs |
| Spec | One OpenAPI document (a version of the contract) |
| Base spec | The old version (usually from `main`) |
| Head spec | The new version (from the PR branch) |
| Diff | The list of differences between base and head |
| Change | One detected difference |
| Severity | BREAKING, RISKY, or SAFE |
| Rule | A class that decides if a specific kind of difference is breaking |
| Consumer | An app that uses the API |
| Usage | A record: consumer X uses endpoint Y (and optionally fields Z) |
| Impact | The set of consumers affected by a set of changes |
| PR | Pull request, the review checkpoint before merging |
| CI | Continuous Integration, automatic checks on each change |
| `$ref` | OpenAPI pointer to a reusable schema defined elsewhere in the spec |
| Semver | `MAJOR.MINOR.PATCH` versioning |

---

## 5. End-to-End Workflow

Story: User Service has `GET /users/{id}` returning `id`, `name`, `email`. Three consumers depend on it: Mobile App (uses `name`), Billing Service (uses `email`), Admin Dashboard (uses all).

1. Developer Priya renames `name` to `fullName` and deletes `email`, then opens a PR.
2. GitHub triggers the **API Guardian workflow** because `openapi.yaml` changed.
3. The workflow fetches the base spec from `main` and the head spec from the PR branch.
4. API Guardian parses both into internal models.
5. The **diff engine** walks both models and emits changes:
   - response field `name` removed
   - response field `fullName` added
   - response field `email` removed
6. The **classifier** assigns severity:
   - `name` removed: BREAKING
   - `email` removed: BREAKING
   - `fullName` added: SAFE
7. The **impact analyzer** looks up registered consumers:
   - `email` removed affects Billing Service, Admin Dashboard
   - `name` removed affects Mobile App, Admin Dashboard
8. The **semver suggester** recommends MAJOR.
9. A **report** is generated and posted as a PR comment. The check status is set to **failed**.
10. Priya keeps `name` and `email`, adds `fullName`, and marks the old fields deprecated. The check re-runs and passes. The PR can merge.

---

## 6. System Architecture

### 6.1 High-level diagram

```
                       ┌──────────────────────────────┐
                       │        GitHub Repository      │
                       │  (openapi.yaml, Pull Request) │
                       └──────────────┬───────────────┘
                                      │ PR opened/updated
                                      ▼
                       ┌──────────────────────────────┐
                       │       GitHub Actions          │
                       │  checkout, fetch base spec    │
                       └──────────────┬───────────────┘
                                      │ (A) run CLI jar          (B) call server API
                          ┌───────────┴───────────┐
                          ▼                       ▼
                 ┌────────────────┐     ┌───────────────────────────┐
                 │      CLI       │     │      Spring Boot Server    │
                 │  (uses core)   │     │  REST controllers          │
                 └───────┬────────┘     │  Services                  │
                         │              │  GitHub client             │
                         │              └─────┬──────────────┬──────┘
                         ▼                    ▼              ▼
                 ┌─────────────────────────────────┐   ┌────────────┐
                 │            CORE LIBRARY          │   │ PostgreSQL │
                 │ Parser → Model → Diff → Rules →  │   │ projects,  │
                 │ Impact → Semver → Report         │   │ specs,     │
                 └─────────────────────────────────┘   │ consumers, │
                                                       │ runs       │
                                                       └─────┬──────┘
                                                             ▲
                                                  ┌──────────┴───────┐
                                                  │  React Dashboard │
                                                  └──────────────────┘
```

### 6.2 Two operating modes

| Mode | How it works | When to use |
|---|---|---|
| **Standalone (CLI)** | Action runs the jar locally on the runner. No server needed. Exit code decides pass/fail. | First version, simple teams |
| **Server-connected** | Action sends specs to the server. Server stores history, runs impact analysis, posts the PR comment. | Full version with consumers and dashboard |

Build standalone first. The server mode reuses the exact same `core` library.

### 6.3 Core pipeline

```
Raw spec (YAML/JSON)
   │  SpecParser (swagger-parser, resolve $refs)
   ▼
ApiSpec (internal model)            ← base and head
   │  DiffEngine
   ▼
List<RawChange>
   │  RuleEngine (applies rules, assigns severity)
   ▼
List<Change> (classified)
   │  ImpactAnalyzer (optional, needs consumer data)
   ▼
List<Change> with affected consumers
   │  SemverSuggester
   ▼
AnalysisResult
   │  ReportRenderer (console / JSON / Markdown)
   ▼
Output
```

### 6.4 Design principles

1. **Core has zero framework dependencies.** Pure Java so the CLI and server both reuse it.
2. **Own internal model.** Convert swagger-parser objects into your own classes so diff logic is not tied to a library.
3. **One rule per class.** Adding a rule never edits existing rules (open/closed principle).
4. **Direction awareness.** Request and response changes are judged differently.
5. **Deterministic output.** Same input always gives the same ordered report.
6. **Fail safe.** If a spec cannot be parsed, fail the check with a clear message instead of passing silently.

---

## 7. Tech Stack

| Layer | Choice | Why |
|---|---|---|
| Language | Java 21 | Records, sealed interfaces, pattern matching, switch expressions |
| Build | Maven (multi-module) | Standard, clear module separation |
| Spec parsing | `io.swagger.parser.v3:swagger-parser` | Reads OpenAPI 3.x, resolves `$ref` |
| JSON/YAML | Jackson (`jackson-databind`, `jackson-dataformat-yaml`) | Standard |
| CLI framework | Picocli | Subcommands, options, exit codes |
| Server | Spring Boot 3.x (Web, Validation, Data JPA, Security) | Most in-demand in job listings |
| Database | PostgreSQL 16 | Relational data fits well |
| Migrations | Flyway | Versioned schema changes |
| GitHub API | `org.kohsuke:github-api` or Spring `RestClient` | PR comments, check runs |
| Testing | JUnit 5, AssertJ, Mockito, Testcontainers, REST Assured | Unit, integration, API tests |
| Coverage | JaCoCo | Report test coverage for the resume |
| Frontend | React 18, Vite, Axios, TanStack Query, a diff viewer component | You already know React |
| Containers | Docker, Docker Compose | Reproducible local and prod setup |
| CI/CD | GitHub Actions | Also the product's trigger point |
| Cloud | AWS: EC2 or ECS, RDS (Postgres), S3 (static dashboard), CloudFront optional | Uses your AWS certification |
| Logging | SLF4J + Logback | Standard |
| API docs | springdoc-openapi | Server documents itself (and can be diffed by itself) |
| Optional AI | Gemini API | Migration notes from changes |
| Code quality | Checkstyle or Spotless, SonarCloud optional | Professional polish |

**Version targets:** Java 21, Spring Boot 3.3+, Postgres 16, Node 20 for the dashboard.

---

## 8. Project Structure

```
api-guardian/
├── pom.xml                         ← parent POM (dependency management)
├── README.md
├── docker-compose.yml
├── .github/
│   └── workflows/
│       ├── ci.yml                  ← builds and tests API Guardian itself
│       └── api-guardian-check.yml  ← example of using the tool
│
├── core/                           ← NO Spring here
│   ├── pom.xml
│   └── src/main/java/dev/apiguardian/core/
│       ├── model/                  ← ApiSpec, Endpoint, Parameter, SchemaNode ...
│       ├── parser/                 ← SpecParser, SchemaConverter, RefResolver
│       ├── diff/                   ← DiffEngine, EndpointDiffer, SchemaDiffer ...
│       ├── rules/                  ← Rule interface + one class per rule
│       ├── change/                 ← Change, ChangeType, Severity, Direction
│       ├── impact/                 ← ImpactAnalyzer, ConsumerUsage
│       ├── semver/                 ← SemverSuggester
│       ├── rename/                 ← RenameDetector (optional)
│       ├── report/                 ← ConsoleRenderer, JsonRenderer, MarkdownRenderer
│       └── AnalysisResult.java
│
├── cli/
│   ├── pom.xml
│   └── src/main/java/dev/apiguardian/cli/
│       ├── Main.java
│       ├── DiffCommand.java
│       └── ValidateCommand.java
│
├── server/
│   ├── pom.xml
│   └── src/main/java/dev/apiguardian/server/
│       ├── ServerApplication.java
│       ├── config/                 ← Security, CORS, Jackson, GitHub config
│       ├── controller/             ← Project, Spec, Analysis, Consumer, Webhook
│       ├── service/                ← business logic
│       ├── repository/             ← Spring Data JPA repositories
│       ├── entity/                 ← JPA entities
│       ├── dto/                    ← request/response objects
│       ├── github/                 ← GitHubClient, CheckRunService, CommentService
│       └── exception/              ← handlers, custom exceptions
│   └── src/main/resources/
│       ├── application.yml
│       └── db/migration/           ← V1__init.sql, V2__...
│
├── dashboard/                      ← React app
│   ├── package.json
│   └── src/ (pages, components, api, hooks)
│
├── samples/
│   ├── petstore-v1.yaml
│   ├── petstore-v2.yaml
│   └── test-pairs/                 ← small hand-written spec pairs
│
└── docs/
    ├── architecture.md
    ├── rules.md
    └── images/
```

---

## 9. Module 1: Core Library

This is the heart of the project. Build and test it first.

### 9.1 Internal model

Use Java records and sealed types.

```java
public record ApiSpec(
    String title,
    String version,
    Map<String, PathItem> paths,          // key: "/users/{id}"
    List<SecurityRequirement> security
) {}

public record PathItem(
    String path,
    Map<HttpMethod, Operation> operations
) {}

public record Operation(
    HttpMethod method,
    String path,
    String operationId,
    boolean deprecated,
    List<Parameter> parameters,
    RequestBody requestBody,                       // nullable
    Map<String, ResponseDef> responses,            // key: "200", "404", "default"
    List<SecurityRequirement> security
) {}

public record Parameter(
    String name,
    ParamLocation in,                              // PATH, QUERY, HEADER, COOKIE
    boolean required,
    SchemaNode schema
) {}

public record RequestBody(
    boolean required,
    Map<String, SchemaNode> contentBySchema        // key: media type
) {}

public record ResponseDef(
    String statusCode,
    Map<String, SchemaNode> contentByMediaType
) {}

public record SchemaNode(
    SchemaType type,                               // STRING, INTEGER, NUMBER, BOOLEAN, ARRAY, OBJECT, ...
    String format,                                 // int32, date-time, uuid ...
    boolean nullable,
    List<String> enumValues,
    Map<String, SchemaNode> properties,            // for objects
    Set<String> requiredProperties,
    SchemaNode items,                              // for arrays
    Constraints constraints,                       // min, max, minLength, maxLength, pattern ...
    List<SchemaNode> allOf, List<SchemaNode> oneOf, List<SchemaNode> anyOf,
    Boolean additionalProperties,
    boolean deprecated
) {}
```

### 9.2 Parser

Responsibilities:

- Read YAML or JSON from a file, string, or URL.
- Resolve all `$ref` pointers (use `ParseOptions.setResolve(true)` and `setResolveFully(true)`; merge `allOf` with `setResolveCombinators`).
- Convert swagger-parser's `OpenAPI` object into your `ApiSpec`.
- Collect and expose parse warnings and errors.
- Handle **recursive schemas** (e.g. a `Category` that contains `Category` children): track visited schema names and stop at a configurable depth, marking the node as `recursiveRef`.

```java
public final class SpecParser {
    public ParseResult parse(Path file) { ... }
    public ParseResult parse(String content) { ... }
}
public record ParseResult(ApiSpec spec, List<String> warnings, List<String> errors) {}
```

### 9.3 Change model

```java
public record Change(
    ChangeType type,
    Severity severity,
    Direction direction,        // REQUEST or RESPONSE or BOTH or NONE
    HttpMethod method,          // nullable for global changes
    String path,                // endpoint path
    String location,            // "response.200.application/json", "parameter.query.limit"
    String fieldPath,           // "user.address.city" (dot path into the schema)
    String oldValue,
    String newValue,
    String message,             // human readable
    List<String> affectedConsumers
) {}

public enum Severity { BREAKING, RISKY, SAFE }
public enum Direction { REQUEST, RESPONSE, NONE }
```

`ChangeType` enum (full list in section 10).

### 9.4 Diff engine algorithm

The diff engine is a recursive tree comparison.

```
diff(base, head):
  changes = []
  changes += diffPaths(base.paths, head.paths)
  changes += diffGlobalSecurity(base.security, head.security)
  return changes

diffPaths:
  for path in base.paths not in head.paths  → PATH_REMOVED
  for path in head.paths not in base.paths  → PATH_ADDED
  for path in both:
     diffOperations(base.path, head.path)

diffOperations:
  for method in base only → OPERATION_REMOVED
  for method in head only → OPERATION_ADDED
  for method in both:
     diffParameters
     diffRequestBody
     diffResponses
     diffDeprecation
     diffOperationSecurity

diffParameters:   match by (name, location)
  in base only → PARAM_REMOVED
  in head only → PARAM_ADDED (required or optional)
  in both      → diff required flag, diffSchema(direction=REQUEST)

diffResponses:   match by status code, then by media type
  status in base only → RESPONSE_STATUS_REMOVED
  status in head only → RESPONSE_STATUS_ADDED
  both → diffSchema(direction=RESPONSE)

diffSchema(baseSchema, headSchema, fieldPath, direction):
  if type differs                 → TYPE_CHANGED
  if format differs               → FORMAT_CHANGED
  if nullable differs             → NULLABLE_CHANGED
  compare enum values             → ENUM_VALUE_ADDED / REMOVED
  compare constraints             → CONSTRAINT_TIGHTENED / LOOSENED
  if OBJECT:
     for property in base only    → PROPERTY_REMOVED
     for property in head only    → PROPERTY_ADDED (required or optional)
     for property in both:
         required flag changed    → PROPERTY_REQUIRED_CHANGED
         diffSchema(recursive, fieldPath + "." + name)
  if ARRAY:
     diffSchema(items)
  compose (allOf/oneOf/anyOf):
     compare members by index or by discriminator, flag removed/added members
```

Important implementation details:

- **Keep a `visited` set** of (baseSchemaRef, headSchemaRef) pairs to avoid infinite loops on recursive schemas.
- **Sort output** by path, method, location, so reports are stable.
- **Do not classify during diffing.** The differ emits neutral facts (what changed); the rule engine decides severity. This keeps the two concerns separate.

### 9.5 Rule engine

```java
public interface Rule {
    boolean appliesTo(RawChange change);
    Severity classify(RawChange change);
    String explain(RawChange change);      // human-readable message
}

public final class RuleEngine {
    private final List<Rule> rules;
    public List<Change> classify(List<RawChange> raw) { ... }
}
```

Each rule is a small class: `ResponseFieldRemovedRule`, `RequiredRequestParamAddedRule`, `TypeChangedRule`, and so on. Rules are registered in a list (later: configurable via a YAML config so teams can override severities).

### 9.6 Impact analyzer

Input: classified changes plus a list of `ConsumerUsage` records. Output: each change annotated with affected consumers.

Matching logic:

1. A usage on an endpoint with no field list means the consumer is affected by **any** change on that endpoint.
2. A usage with field paths means the consumer is affected only if the change's `fieldPath` matches (exact match or prefix match for nested objects).
3. Direction matters: a consumer registers `REQUEST` or `RESPONSE` usage of a field.

### 9.7 Semver suggester

See section 17.

### 9.8 Report renderers

See section 18.

---

## 10. Breaking Change Rules

Direction is the key idea: **consumers send requests and read responses.**

- Making the server **stricter on input** can break consumers who send the old input.
- Making the server **different on output** can break consumers who read the old output.

### 10.1 Endpoint-level

| Change | Severity | Reason |
|---|---|---|
| Path removed | BREAKING | Consumers get 404 |
| Operation (method on a path) removed | BREAKING | Consumers get 405 or 404 |
| Path or operation added | SAFE | New capability |
| Operation marked deprecated | SAFE (info) | Heads-up for consumers |
| `operationId` changed | RISKY | Breaks generated client code |
| Tag or summary or description changed | SAFE | Documentation only |

### 10.2 Parameters (request side)

| Change | Severity | Reason |
|---|---|---|
| Required parameter added | BREAKING | Old callers do not send it |
| Optional parameter added | SAFE | Old callers still work |
| Parameter removed | RISKY | Callers may still send it; may be ignored or rejected |
| Optional becomes required | BREAKING | Old callers may omit it |
| Required becomes optional | SAFE | More lenient |
| Parameter type changed | BREAKING | Old values may be invalid |
| Parameter location changed (query to header etc.) | BREAKING | Callers send it in the wrong place |
| Parameter renamed (removed plus added) | BREAKING | Old name no longer recognized |
| Enum value removed from request parameter | BREAKING | Old callers may send removed value |
| Enum value added to request parameter | SAFE | More accepted values |
| Constraint tightened (lower max, higher min, new pattern) | BREAKING | Previously valid values rejected |
| Constraint loosened | SAFE | More accepted values |
| Default value changed | RISKY | Behavior shifts for callers who rely on default |

### 10.3 Request body

| Change | Severity | Reason |
|---|---|---|
| Request body became required | BREAKING | Old callers send none |
| Required property added | BREAKING | Old callers do not send it |
| Optional property added | SAFE | Old callers still work |
| Property removed | RISKY | Callers still send it; may be rejected if `additionalProperties: false` (then BREAKING) |
| Property type changed | BREAKING | |
| Optional property becomes required | BREAKING | |
| Media type removed (e.g. `application/xml`) | BREAKING | Callers using it fail |
| Media type added | SAFE | |

### 10.4 Response (response side)

| Change | Severity | Reason |
|---|---|---|
| Success status code (2xx) removed | BREAKING | Consumers expect it |
| New status code added | RISKY | Consumers may not handle it |
| Property removed from response | BREAKING | Consumers read it |
| Property added to response | SAFE | Extra data is usually ignored |
| Property type changed | BREAKING | Parsing fails |
| Property becomes nullable | BREAKING | Consumers may not handle null |
| Required property becomes optional | BREAKING | Consumers assume it is present |
| Optional property becomes required | SAFE | Stronger guarantee |
| Enum value added in response | RISKY | Strict clients may not handle unknown values |
| Enum value removed from response | SAFE | Consumers handle fewer values |
| Media type removed | BREAKING | |
| Array item type changed | BREAKING | |
| Format changed (`int32` to `int64`, `date` to `date-time`) | RISKY or BREAKING | Depends on narrowing or widening |

### 10.5 Security

| Change | Severity | Reason |
|---|---|---|
| New security requirement added | BREAKING | Old callers lack credentials |
| Security requirement removed | SAFE | Less strict |
| Scope added to existing requirement | BREAKING | Old tokens lack scope |

### 10.6 Composition (`allOf`, `oneOf`, `anyOf`)

| Change | Severity |
|---|---|
| `oneOf` member removed in response | SAFE |
| `oneOf` member added in response | RISKY |
| `oneOf` member removed in request | BREAKING |
| `oneOf` member added in request | SAFE |
| `allOf` member added in request | BREAKING (more constraints) |

### 10.7 Edge cases to handle explicitly

- A field appears removed in one place and added elsewhere (see rename detection, section 19).
- A `$ref` target is renamed but the shape is identical: this must produce **no change**. Compare resolved structure, not reference names.
- Same schema used by many endpoints: report once per endpoint, but group in the summary.
- Description or example text changes: SAFE, do not spam the report. Offer `--include-docs` to show them.
- Vendor extensions (`x-...`): ignore by default.

### 10.8 Rule configuration (optional)

```yaml
# apiguardian.yml
rules:
  ENUM_VALUE_ADDED_RESPONSE: SAFE        # override RISKY to SAFE
  OPERATION_ID_CHANGED: IGNORE
ignorePaths:
  - /internal/**
failOn: BREAKING                          # or RISKY
```

---

## 11. Module 2: CLI

Built with Picocli. Packaged as an executable fat jar (`maven-shade-plugin`).

### 11.1 Commands

```
apiguardian diff <base> <head> [options]
apiguardian validate <spec>
apiguardian version
```

### 11.2 `diff` options

| Option | Description |
|---|---|
| `--format` | `console` (default), `json`, `markdown` |
| `--output <file>` | Write report to a file |
| `--fail-on` | `breaking` (default), `risky`, `none` |
| `--config <file>` | Path to `apiguardian.yml` |
| `--consumers <file>` | Local consumers file for impact analysis (standalone mode) |
| `--include-safe` | Show safe changes too |
| `--include-docs` | Include documentation-only changes |
| `--no-color` | Disable ANSI colors |

### 11.3 Exit codes

| Code | Meaning |
|---|---|
| 0 | No changes at or above the fail threshold |
| 1 | Breaking changes found (or risky, if `--fail-on risky`) |
| 2 | Spec could not be parsed or other usage error |

### 11.4 Example output

```
API Guardian — comparing old.yaml → new.yaml
Suggested version bump: MAJOR

BREAKING (2)
  ✗ GET /users/{id}  response.200  field "email" removed
      affects: Billing Service, Admin Dashboard
  ✗ GET /users/{id}  response.200  field "name" removed (possible rename → "fullName")
      affects: Mobile App, Admin Dashboard

SAFE (1)
  ✓ GET /users/{id}  response.200  field "fullName" added

Result: FAILED (2 breaking changes)
```

### 11.5 Local consumers file (standalone mode)

```yaml
# consumers.yml
consumers:
  - name: Billing Service
    uses:
      - { method: GET, path: /users/{id}, response: [id, email] }
  - name: Mobile App
    uses:
      - { method: GET, path: /users/{id}, response: [id, name] }
```

---

## 12. Module 3: Server

Spring Boot application that wraps `core`.

### 12.1 Responsibilities

- Store projects and their spec versions.
- Run analyses on demand or from GitHub events.
- Manage consumers and their usage records.
- Post PR comments and set check status on GitHub.
- Serve data to the dashboard.

### 12.2 Layering

```
Controller  →  Service  →  Repository  →  PostgreSQL
                  │
                  └→ core library (DiffEngine, RuleEngine, ImpactAnalyzer)
                  └→ GitHubClient
```

- Controllers handle HTTP and validation only.
- Services hold business logic and call `core`.
- Repositories are Spring Data JPA interfaces.
- DTOs separate API shapes from JPA entities.

### 12.3 Key services

| Service | Job |
|---|---|
| `ProjectService` | Create and manage projects |
| `SpecVersionService` | Store specs, dedupe by hash, list history |
| `AnalysisService` | Run base vs head analysis, persist results |
| `ConsumerService` | Manage consumers and usages |
| `ImpactService` | Load usages and feed `ImpactAnalyzer` |
| `GitHubService` | Post comments, create check runs, fetch files |
| `WebhookService` | Verify signature, route GitHub events |
| `ReportService` | Render stored results to Markdown/JSON |

### 12.4 Async processing

Large specs can take seconds. For webhook events, respond `202 Accepted` quickly and process in a background executor (`@Async` with a bounded thread pool). Store run status: `QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`.

### 12.5 Error handling

- `@RestControllerAdvice` returns a consistent error body:

```json
{ "timestamp": "...", "status": 400, "error": "INVALID_SPEC",
  "message": "Spec could not be parsed: line 42 ...", "path": "/api/v1/analyses" }
```

- Custom exceptions: `ProjectNotFoundException`, `InvalidSpecException`, `GitHubApiException`.

---

## 13. Database Design

PostgreSQL, managed with Flyway migrations.

### 13.1 Entity relationships

```
projects 1───* spec_versions
projects 1───* consumers 1───* consumer_usages
projects 1───* analysis_runs 1───* detected_changes
analysis_runs *───1 spec_versions (base)
analysis_runs *───1 spec_versions (head)
projects 1───* api_keys
```

### 13.2 Schema (V1__init.sql)

```sql
CREATE TABLE projects (
    id            BIGSERIAL PRIMARY KEY,
    name          VARCHAR(120) NOT NULL UNIQUE,
    repo_full_name VARCHAR(200),               -- "owner/repo"
    spec_path     VARCHAR(300) DEFAULT 'openapi.yaml',
    default_branch VARCHAR(100) DEFAULT 'main',
    fail_on       VARCHAR(20) NOT NULL DEFAULT 'BREAKING',
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE spec_versions (
    id            BIGSERIAL PRIMARY KEY,
    project_id    BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    version_label VARCHAR(60),                 -- info.version from the spec
    git_sha       VARCHAR(64),
    branch        VARCHAR(200),
    spec_hash     CHAR(64) NOT NULL,           -- SHA-256 of content
    content       TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (project_id, spec_hash)
);
CREATE INDEX idx_spec_versions_project ON spec_versions(project_id, created_at DESC);

CREATE TABLE consumers (
    id            BIGSERIAL PRIMARY KEY,
    project_id    BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    name          VARCHAR(120) NOT NULL,
    owner_email   VARCHAR(200),
    description   TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (project_id, name)
);

CREATE TABLE consumer_usages (
    id            BIGSERIAL PRIMARY KEY,
    consumer_id   BIGINT NOT NULL REFERENCES consumers(id) ON DELETE CASCADE,
    http_method   VARCHAR(10) NOT NULL,
    path          VARCHAR(300) NOT NULL,
    direction     VARCHAR(10) NOT NULL,        -- REQUEST | RESPONSE
    field_path    VARCHAR(300),                -- NULL = whole endpoint
    UNIQUE (consumer_id, http_method, path, direction, field_path)
);

CREATE TABLE analysis_runs (
    id              BIGSERIAL PRIMARY KEY,
    project_id      BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    base_version_id BIGINT NOT NULL REFERENCES spec_versions(id),
    head_version_id BIGINT NOT NULL REFERENCES spec_versions(id),
    pr_number       INT,
    status          VARCHAR(20) NOT NULL,      -- QUEUED|RUNNING|COMPLETED|FAILED
    suggested_bump  VARCHAR(10),               -- MAJOR|MINOR|PATCH|NONE
    breaking_count  INT NOT NULL DEFAULT 0,
    risky_count     INT NOT NULL DEFAULT 0,
    safe_count      INT NOT NULL DEFAULT 0,
    passed          BOOLEAN,
    error_message   TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ
);
CREATE INDEX idx_runs_project ON analysis_runs(project_id, created_at DESC);

CREATE TABLE detected_changes (
    id            BIGSERIAL PRIMARY KEY,
    run_id        BIGINT NOT NULL REFERENCES analysis_runs(id) ON DELETE CASCADE,
    change_type   VARCHAR(60) NOT NULL,
    severity      VARCHAR(10) NOT NULL,
    direction     VARCHAR(10),
    http_method   VARCHAR(10),
    path          VARCHAR(300),
    location      VARCHAR(300),
    field_path    VARCHAR(300),
    old_value     TEXT,
    new_value     TEXT,
    message       TEXT NOT NULL,
    affected_consumers TEXT                    -- comma separated names, or use a join table
);
CREATE INDEX idx_changes_run ON detected_changes(run_id);

CREATE TABLE api_keys (
    id          BIGSERIAL PRIMARY KEY,
    project_id  BIGINT NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    key_hash    CHAR(64) NOT NULL UNIQUE,      -- store only the hash
    label       VARCHAR(100),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked     BOOLEAN NOT NULL DEFAULT FALSE
);
```

### 13.3 Notes

- Deduplicate specs with the content hash so identical specs are stored once.
- Never store plain API keys. Show the key once at creation and store only its hash.
- Keep `detected_changes` so old reports can be re-displayed without re-running.

---

## 14. REST API Specification

Base path: `/api/v1`. Authentication: `X-API-Key` header for CI calls; dashboard users can use a simple login (or API key) in v1.

### 14.1 Projects

| Method | Path | Description |
|---|---|---|
| POST | `/projects` | Create a project |
| GET | `/projects` | List projects |
| GET | `/projects/{id}` | Project details |
| PUT | `/projects/{id}` | Update settings (fail-on threshold, spec path) |
| DELETE | `/projects/{id}` | Delete project |
| POST | `/projects/{id}/api-keys` | Create an API key (returned once) |
| DELETE | `/projects/{id}/api-keys/{keyId}` | Revoke a key |

### 14.2 Spec versions

| Method | Path | Description |
|---|---|---|
| POST | `/projects/{id}/specs` | Upload a spec version (body: content, branch, sha) |
| GET | `/projects/{id}/specs` | Version history |
| GET | `/projects/{id}/specs/{specId}` | One version |

### 14.3 Analyses

| Method | Path | Description |
|---|---|---|
| POST | `/projects/{id}/analyses` | Run an analysis (base and head spec content or IDs) |
| GET | `/projects/{id}/analyses` | History |
| GET | `/analyses/{runId}` | Full result with changes |
| GET | `/analyses/{runId}/report?format=markdown` | Rendered report |

Example request:

```json
POST /api/v1/projects/7/analyses
{
  "baseSpec": "openapi: 3.0.3\n...",
  "headSpec": "openapi: 3.0.3\n...",
  "prNumber": 42,
  "headSha": "a1b2c3d",
  "postToGitHub": true
}
```

Example response:

```json
{
  "runId": 118,
  "status": "COMPLETED",
  "passed": false,
  "suggestedBump": "MAJOR",
  "summary": { "breaking": 2, "risky": 0, "safe": 1 },
  "changes": [
    {
      "type": "RESPONSE_PROPERTY_REMOVED",
      "severity": "BREAKING",
      "method": "GET",
      "path": "/users/{id}",
      "location": "response.200.application/json",
      "fieldPath": "email",
      "message": "Response field 'email' was removed",
      "affectedConsumers": ["Billing Service", "Admin Dashboard"]
    }
  ]
}
```

### 14.4 Consumers

| Method | Path | Description |
|---|---|---|
| POST | `/projects/{id}/consumers` | Register a consumer |
| GET | `/projects/{id}/consumers` | List consumers |
| PUT | `/consumers/{cid}` | Update |
| DELETE | `/consumers/{cid}` | Remove |
| POST | `/consumers/{cid}/usages` | Add usage (endpoint, direction, fields) |
| DELETE | `/consumers/{cid}/usages/{uid}` | Remove usage |
| GET | `/projects/{id}/consumers/matrix` | Consumer vs endpoint matrix |

### 14.5 Webhooks

| Method | Path | Description |
|---|---|---|
| POST | `/webhooks/github` | Receives GitHub events (signature verified) |

### 14.6 Utility

| Method | Path | Description |
|---|---|---|
| GET | `/health` | Liveness (Spring Actuator) |
| GET | `/swagger-ui.html` | Server's own API docs |
| POST | `/validate` | Parse a spec and return errors only |

---

## 15. GitHub Integration

### 15.1 Option A: Simple (CLI in a workflow)

No server needed. Put this in the user's repo as `.github/workflows/api-guardian.yml`:

```yaml
name: API Guardian

on:
  pull_request:
    paths:
      - 'openapi.yaml'

permissions:
  contents: read
  pull-requests: write

jobs:
  check:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '21'

      - name: Get base spec
        run: git show origin/${{ github.base_ref }}:openapi.yaml > base.yaml

      - name: Download API Guardian
        run: curl -L -o ag.jar https://github.com/<you>/api-guardian/releases/latest/download/api-guardian-cli.jar

      - name: Run check
        id: guard
        run: |
          java -jar ag.jar diff base.yaml openapi.yaml \
            --format markdown --output report.md --fail-on breaking
        continue-on-error: true

      - name: Comment on PR
        uses: peter-evans/create-or-update-comment@v4
        with:
          issue-number: ${{ github.event.pull_request.number }}
          body-path: report.md

      - name: Fail if breaking
        if: steps.guard.outcome == 'failure'
        run: exit 1
```

### 15.2 Option B: Server-connected

The workflow sends both specs to the server:

```yaml
      - name: Run API Guardian
        run: |
          curl -sS -X POST "$AG_URL/api/v1/projects/$PROJECT_ID/analyses" \
            -H "X-API-Key: ${{ secrets.AG_API_KEY }}" \
            -H "Content-Type: application/json" \
            -d "$(jq -n --rawfile b base.yaml --rawfile h openapi.yaml \
                  --arg pr ${{ github.event.pull_request.number }} \
                  '{baseSpec:$b, headSpec:$h, prNumber:($pr|tonumber), postToGitHub:true}')" \
            -o result.json
          test "$(jq -r .passed result.json)" = "true"
```

The server then handles impact analysis and posts the comment itself.

### 15.3 Option C: GitHub App or webhook (advanced)

1. Create a GitHub App with permissions: Pull requests (read/write), Contents (read), Checks (read/write).
2. Subscribe to `pull_request` events.
3. Server receives the webhook at `/webhooks/github`:
   - Verify the `X-Hub-Signature-256` HMAC.
   - Ignore events that do not touch the spec path.
   - Fetch base and head spec contents through the GitHub Contents API.
   - Run the analysis.
   - Create a **Check Run** (conclusion `success` or `failure`) with annotations, and a PR comment.
4. Authenticate as the app installation (JWT then installation token).

### 15.4 PR comment behavior

- Update the **same comment** on re-runs (look for a hidden marker like `<!-- api-guardian -->`) instead of adding a new one each push.
- Keep comments short: summary table, top breaking changes, link to full report.
- Collapse the safe changes in a `<details>` block.

### 15.5 Branch protection

Document how teams make the check required: Settings, Branches, add rule for `main`, enable "Require status checks to pass", select `API Guardian`.

### 15.6 Reusable GitHub Action (polish)

Package as a composite or Docker action so users write:

```yaml
- uses: <you>/api-guardian-action@v1
  with:
    spec-path: openapi.yaml
    fail-on: breaking
```

---

## 16. Consumer Registry and Impact Analysis

### 16.1 Why

Without it the report says "field removed." With it the report says "field removed, **this breaks Billing Service**." That turns a generic diff into something actionable.

### 16.2 How consumers get registered

1. **Manual** via dashboard or REST API (v1).
2. **Config file** in the consumer's own repo (`.apiguardian-consumer.yml`) that a CI step uploads.
3. **Automatic (future):** analyze consumer code or generated clients; or learn from live traffic logs.

Consumer-side file example:

```yaml
consumer: Billing Service
owner: billing-team@company.com
project: user-service
uses:
  - method: GET
    path: /users/{id}
    response: [id, email]
  - method: POST
    path: /users
    request: [email, password]
```

### 16.3 Matching rules

For each change:

1. Find usages with the same method and path.
2. If usage has no `field_path`, consumer is affected by any change on that endpoint (in matching direction).
3. If usage has fields, affected when `change.fieldPath` equals or is a prefix/child of a registered field path.
4. Endpoint-level changes (path removed) affect every consumer of that endpoint.
5. Return distinct consumer names per change.

### 16.4 Impact summary

Group by consumer in the report:

```
Impact by consumer
  Billing Service   → 1 breaking change   (owner: billing-team@company.com)
  Mobile App        → 1 breaking change
  Admin Dashboard   → 2 breaking changes
```

### 16.5 Notifications (optional)

Email or Slack webhook to each affected consumer's owner when a breaking change is proposed on a PR.

---

## 17. Semantic Version Suggestion

| Detected changes | Suggested bump |
|---|---|
| Any BREAKING | MAJOR |
| No breaking, at least one RISKY or any SAFE addition | MINOR |
| Only documentation or no functional change | PATCH |
| No change at all | NONE |

Also compare the spec's declared `info.version` against the suggestion: if the author bumped only the patch but made breaking changes, add a warning ("version bump too small").

---

## 18. Report Formats

### 18.1 Console

Colored text grouped by severity (see section 11.4).

### 18.2 JSON

Machine-readable, same structure as the REST analysis response. Stable field names and ordering.

### 18.3 Markdown (for PR comments)

```markdown
<!-- api-guardian -->
## 🛡️ API Guardian Report

**Result:** ❌ Failed — 2 breaking changes  
**Suggested version bump:** MAJOR (1.4.0 → 2.0.0)

| Severity | Count |
|---|---|
| 🔴 Breaking | 2 |
| 🟡 Risky | 0 |
| 🟢 Safe | 1 |

### 🔴 Breaking changes
| Endpoint | Change | Affected consumers |
|---|---|---|
| `GET /users/{id}` | Response field `email` removed | Billing Service, Admin Dashboard |
| `GET /users/{id}` | Response field `name` removed (maybe renamed to `fullName`) | Mobile App, Admin Dashboard |

<details><summary>🟢 Safe changes (1)</summary>

- `GET /users/{id}`: response field `fullName` added
</details>

**How to fix:** keep the old fields and mark them `deprecated: true`, or publish a new API version.
```

### 18.4 HTML (optional)

Standalone HTML file artifact for download from CI.

### 18.5 SARIF (optional, advanced)

Output in SARIF format so findings appear in GitHub's code scanning UI.

---

## 19. Advanced Features

Build these only after the core works.

### 19.1 Rename detection

Goal: when a field disappears and another appears nearby, suggest "possibly renamed."

Heuristic:

1. Collect removed and added properties within the same schema.
2. For each pair, compute a score:
   - same type and format (required)
   - name similarity (Levenshtein or Jaro-Winkler, plus camelCase token overlap)
   - same required flag, similar description or enum values
3. If score is above a threshold, attach a hint to the removed change: `possibleRename: "fullName"`.
4. The severity stays BREAKING; the hint only helps the developer.

### 19.2 Live drift checking (contract verification)

Check that **real responses match the spec**.

- Implement as a Spring `OncePerRequestFilter` or a servlet filter library users add to their API, or a small reverse proxy.
- Sample a percentage of responses, validate the JSON body against the response schema (use a JSON Schema validator like `networknt/json-schema-validator`).
- Send violations asynchronously to the server (`POST /api/v1/drift-events`).
- Dashboard shows "spec says X, API actually returns Y."

### 19.3 AI-written migration notes

- Input: the classified change list (not the raw spec).
- Gemini prompt: "Write a short changelog and migration guide for API consumers."
- Output stored with the run and appended to the PR comment.
- Keep it optional and clearly labeled as AI-generated. The tool must work with it turned off.

### 19.4 Deprecation tracking

- Detect `deprecated: true` added.
- Track a sunset date (`x-sunset` extension) and warn when a removal happens before the sunset date.

### 19.5 Multi-spec and monorepo support

- A project can list several spec files.
- Each is analyzed independently.

### 19.6 Policy file

Teams define allowed or disallowed changes (e.g. "never allow removal even if deprecated for less than 90 days").

### 19.7 Other spec formats (future work)

Swagger 2.0 (convert up), AsyncAPI, GraphQL schema diffing, protobuf.

---

## 20. Module 4: Dashboard

React 18 + Vite.

### 20.1 Pages

| Page | Content |
|---|---|
| Login or API key entry | Simple auth |
| Projects list | Cards with last run result and trend |
| Project overview | Recent runs, pass/fail trend, breaking changes over time chart |
| Spec history | Timeline of versions with `info.version` and git SHA |
| Run details | Summary, changes grouped by severity, affected consumers, semver suggestion |
| Diff viewer | Side-by-side old vs new spec with highlighted changes |
| Consumers | Table of consumers, owners, endpoints used |
| Consumer matrix | Grid: consumers (rows) vs endpoints (columns) |
| Settings | Fail threshold, spec path, API keys, GitHub connection |

### 20.2 Components

`SeverityBadge`, `ChangeList`, `ChangeCard`, `ImpactTable`, `SpecDiffViewer`, `RunTrendChart` (Recharts), `ConsumerMatrix`, `ProjectForm`, `ApiKeyModal`.

### 20.3 Tech details

- Axios instance with API key header and interceptors.
- TanStack Query for fetching and caching.
- React Router for navigation.
- Tailwind CSS or plain CSS modules.
- Environment variable `VITE_API_URL`.
- Build to static files and host on S3 plus CloudFront, or serve from the Spring Boot app.

---

## 21. Security

| Area | Measure |
|---|---|
| API keys | Generate random 32+ bytes, store only SHA-256 hash, show once |
| Webhooks | Verify `X-Hub-Signature-256` with constant-time compare |
| Secrets | Environment variables or AWS Secrets Manager, never in git |
| Input size | Limit spec upload size (e.g. 5 MB) |
| YAML parsing | Use safe loading, limit nesting depth and alias expansion (protects against "billion laughs") |
| `$ref` resolution | **Disable remote `$ref` fetching** by default (SSRF risk); allow only local refs |
| Rate limiting | Basic per-key limits (Bucket4j) |
| CORS | Allow only the dashboard origin |
| SQL injection | Use JPA and parameterized queries only |
| Authorization | Every request checks that the API key's project matches the target project |
| Transport | HTTPS in production |
| Dependencies | Dependabot enabled, run OWASP dependency-check |
| Logging | Never log API keys or full spec contents at INFO level |

---

## 22. Configuration

### 22.1 `application.yml` (server)

```yaml
spring:
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/apiguardian}
    username: ${DB_USER:apiguardian}
    password: ${DB_PASSWORD:changeme}
  jpa:
    hibernate.ddl-auto: validate
  flyway:
    enabled: true
  servlet:
    multipart.max-file-size: 5MB

apiguardian:
  github:
    app-id: ${GITHUB_APP_ID:}
    private-key: ${GITHUB_PRIVATE_KEY:}
    webhook-secret: ${GITHUB_WEBHOOK_SECRET:}
  parser:
    resolve-remote-refs: false
    max-depth: 30
  analysis:
    executor-threads: 4
  ai:
    enabled: false
    gemini-api-key: ${GEMINI_API_KEY:}
  cors:
    allowed-origin: ${DASHBOARD_URL:http://localhost:5173}
```

### 22.2 Docker Compose (local)

```yaml
services:
  db:
    image: postgres:16
    environment:
      POSTGRES_DB: apiguardian
      POSTGRES_USER: apiguardian
      POSTGRES_PASSWORD: changeme
    ports: ["5432:5432"]
    volumes: [pgdata:/var/lib/postgresql/data]

  server:
    build: ./server
    environment:
      DB_URL: jdbc:postgresql://db:5432/apiguardian
      DB_USER: apiguardian
      DB_PASSWORD: changeme
    depends_on: [db]
    ports: ["8080:8080"]

  dashboard:
    build: ./dashboard
    ports: ["5173:80"]
    depends_on: [server]

volumes:
  pgdata:
```

### 22.3 Server Dockerfile (multi-stage)

```dockerfile
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY . .
RUN mvn -pl server -am package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/server/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
```

---

## 23. Testing Strategy

Testing is where this project shines on a resume. Aim for **high coverage on `core`** (90%+ is realistic).

### 23.1 Unit tests (core)

- One test class per rule. Example: `ResponseFieldRemovedRuleTest`.
- Parameterized tests with many small spec pairs.
- Parser tests: valid specs, invalid specs, recursive `$ref`, `allOf` merging, missing fields.
- Diff engine tests: each change type has at least one positive and one "no change" test.

### 23.2 Fixture-based tests

Store spec pairs as files:

```
core/src/test/resources/pairs/
  response-field-removed/
      base.yaml
      head.yaml
      expected.json
  required-param-added/
  type-changed/
  enum-narrowed/
  ref-renamed-same-shape/
  recursive-schema/
```

A single parameterized test loads every folder, runs the diff, and compares to `expected.json`. Adding a new test case means adding a folder only.

### 23.3 Integration tests (server)

- Testcontainers PostgreSQL.
- `@SpringBootTest` with REST Assured:
  - create project, upload specs, run analysis, assert response
  - consumer registration and impact results
  - webhook signature verification (valid and invalid)
- Mock GitHub with WireMock.

### 23.4 CLI tests

- Run `Main` with arguments, assert exit codes and output.

### 23.5 Real-world validation

Run the tool on **real public specs** and record results:

- Petstore (v2 vs v3 samples)
- GitHub REST API description repository (compare releases)
- Stripe OpenAPI (compare tagged versions)
- Kubernetes or other large specs for performance

Record: number of specs tested, total changes found, runtime, any crashes fixed. These numbers go on the resume and README.

### 23.6 Performance tests

- Large spec (several MB, 500+ endpoints): analysis should finish in a few seconds.
- Profile memory use on recursive schemas.

### 23.7 Property-based testing (optional)

Use jqwik: generate random specs, assert that `diff(spec, spec)` is always empty, and `diff(a, b)` mirrors `diff(b, a)` (removed becomes added).

### 23.8 Dogfooding

Have API Guardian check **its own server's OpenAPI** (generated by springdoc) in its own CI. Great demo story.

### 23.9 CI for the project itself

`.github/workflows/ci.yml`: build, run tests with JaCoCo, upload coverage, build Docker images.

---

## 24. Deployment

### 24.1 Local

`docker compose up` starts Postgres, server, and dashboard.

### 24.2 AWS (suggested)

| Component | AWS service |
|---|---|
| Server container | ECS Fargate (or a single EC2 with Docker) |
| Database | RDS PostgreSQL |
| Dashboard | S3 + CloudFront |
| Secrets | Secrets Manager or SSM Parameter Store |
| Container registry | ECR |
| DNS and HTTPS | Route 53 + ACM certificate + Application Load Balancer |
| Logs | CloudWatch |

Cheapest path for a student project: one EC2 (t3.micro/small) running Docker Compose with Postgres on RDS free tier, dashboard on S3. Remember to set billing alerts.

### 24.3 Deployment pipeline

1. Push to `main`.
2. GitHub Actions builds and tests.
3. Build Docker image, push to ECR.
4. Deploy (ECS service update or SSH and `docker compose pull && up -d`).
5. Flyway runs migrations on startup.

### 24.4 Releases

- Tag `v1.0.0` on GitHub.
- Release workflow attaches `api-guardian-cli.jar` to the GitHub Release (so the Action can download it).
- Publish the Docker image to GitHub Container Registry.

### 24.5 Monitoring

- Spring Actuator health and metrics endpoints.
- Log analysis runtime and spec sizes.
- Alert on failed analysis runs.

---

## 25. Build Roadmap

Each phase ends with something that works and can be shown.

### Phase 0: Setup (2 to 3 days)

- [ ] Create GitHub repo, license, README skeleton
- [ ] Maven parent POM with modules: `core`, `cli`, `server`
- [ ] Set up CI workflow that builds and runs tests
- [ ] Collect sample specs (Petstore and a few hand-written pairs)
- [ ] Read the OpenAPI 3.0 spec overview

### Phase 1: Core parser and model (week 1)

- [ ] Define model records
- [ ] Wrap swagger-parser, convert to `ApiSpec`
- [ ] Handle `$ref`, `allOf`, nullable, enums, arrays, nested objects
- [ ] Handle recursive schemas safely
- [ ] Parser tests

### Phase 2: Diff engine and rules (week 1 to 2)

- [ ] Path and operation diffing
- [ ] Parameter diffing
- [ ] Request body diffing
- [ ] Response diffing
- [ ] Recursive schema diffing
- [ ] Rule interface and all rules in section 10
- [ ] Fixture-based test suite with 40+ cases

### Phase 3: CLI and reports (week 2 to 3)

- [ ] Picocli `diff` command
- [ ] Console, JSON, and Markdown renderers
- [ ] Exit codes, `--fail-on`
- [ ] Semver suggester
- [ ] Package as fat jar
- [ ] **Milestone: working tool, already resume-worthy**

### Phase 4: GitHub Action (week 3)

- [ ] Test repo with `openapi.yaml`
- [ ] Workflow with base spec fetch and CLI run
- [ ] PR comment from Markdown report
- [ ] Failing check on breaking changes
- [ ] Record a demo GIF

### Phase 5: Server and database (week 4)

- [ ] Spring Boot setup, Flyway migrations
- [ ] Entities, repositories, DTOs
- [ ] Project, spec, and analysis endpoints
- [ ] Error handling and validation
- [ ] API key authentication
- [ ] Integration tests with Testcontainers

### Phase 6: Consumer registry and impact (week 5)

- [ ] Consumer and usage endpoints
- [ ] `ImpactAnalyzer` in core
- [ ] Impact in reports and PR comments
- [ ] Tests for matching rules

### Phase 7: GitHub deep integration (week 5 to 6)

- [ ] Server-connected workflow
- [ ] Update-existing-comment behavior
- [ ] (Optional) GitHub App, webhooks, check runs

### Phase 8: Dashboard (week 6)

- [ ] Projects, runs, run details
- [ ] Spec history and diff viewer
- [ ] Consumers and matrix
- [ ] Trend chart

### Phase 9: Extras (as time allows)

- [ ] Rename detection
- [ ] AI migration notes
- [ ] Drift-checking filter
- [ ] Policy/config file
- [ ] Notifications

### Phase 10: Polish and ship (final week)

- [ ] Deploy to AWS
- [ ] README with architecture diagram, GIF demo, and benchmark numbers
- [ ] Publish release jar and Docker image
- [ ] Write a blog post or LinkedIn post
- [ ] Record a 2 to 3 minute demo video
- [ ] Add project to resume and portfolio site

**Realistic timeline:** core + CLI in 2 to 3 weeks; full version in 5 to 6 weeks. Stop at any phase boundary and still have a complete, demonstrable project.

---

## 26. Documentation and Demo

### 26.1 README must include

1. One-paragraph problem statement
2. Demo GIF (a PR turning red with the comment)
3. Features list
4. Architecture diagram
5. Quick start (CLI in 3 commands, docker compose for the server)
6. How to add the GitHub Action to a repo
7. Rule table (link to `docs/rules.md`)
8. Tech stack
9. Test coverage badge and benchmark results
10. Roadmap and limitations
11. License and contributing

### 26.2 Docs folder

- `architecture.md`: diagrams and design decisions
- `rules.md`: every change type with examples
- `consumers.md`: how to register usage
- `github-setup.md`: step by step
- `decisions.md`: short notes on why (e.g. "why own model instead of swagger-parser objects")

### 26.3 Demo repository

A separate small repo (`api-guardian-demo`) with a sample API, a workflow, and an open PR that shows a failing check. Link it in the README.

### 26.4 Demo script (2 minutes)

1. Show the sample API and its spec.
2. Open a PR that removes a field.
3. Show the red check and the PR comment with affected consumers.
4. Fix it by deprecating instead of removing.
5. Show the green check.
6. Show the dashboard history.

---

## 27. Resume and Interview Material

### 27.1 Resume entry

**API Guardian — Breaking-Change Detector for OpenAPI Specs** | Java 21, Spring Boot, PostgreSQL, Docker, GitHub Actions, AWS, React

- Built a modular diff engine (Java library, CLI, and Spring Boot service) that detects and classifies 40+ types of breaking, risky, and safe API changes between OpenAPI specs, with request/response direction awareness.
- Integrated with GitHub pull requests through Actions to post impact reports and fail checks on breaking changes, mapping each change to affected consumer services.
- Achieved XX% test coverage with fixture-based tests and validated against N real-world specs (Stripe, GitHub, Petstore), detecting X breaking changes across Y versions.

(Replace placeholders with real numbers once built. Only claim features you finished.)

### 27.2 30-second pitch

> "When a team changes an API, like removing a field or making a parameter required, other apps depending on it can break, and nobody finds out until production. I built a tool that compares the old and new API spec on every pull request, classifies the changes as breaking or safe, and blocks the merge if something would break. It also tells you which consuming services are affected."

### 27.3 Likely interview questions

| Question | Key points for the answer |
|---|---|
| Why not use oasdiff or openapi-diff? | They exist and I studied them. Mine adds consumer impact analysis, PR integration, and a server with history. Building it taught me how diffing works. |
| How does the diff engine work? | Recursive comparison of two trees: paths, operations, parameters, bodies, responses, then schemas recursively. Emits neutral changes; separate rule engine classifies them. |
| What counts as breaking? | Depends on direction. Removing a response field breaks consumers; adding a required request field also breaks them. |
| Hardest problem? | `$ref` resolution, `allOf` merging, and recursive schemas without infinite loops (visited set, depth limit). |
| Why separate core from Spring? | Reuse in CLI and server, easy testing, no framework lock-in. |
| How did you design for extensibility? | Rule interface, one class per rule, config overrides. |
| How did you test? | Fixture folders, parameterized tests, real public specs, dogfooding. |
| Scalability? | Async analysis, hash-based dedupe of specs, indexed queries, bounded thread pool. |
| Security? | Hashed API keys, webhook signature check, remote `$ref` disabled for SSRF, upload limits. |
| What would you improve? | Rename detection quality, more spec formats, automatic consumer discovery from traffic or code. |
| Which design patterns? | Strategy (rules), Visitor-like traversal (differ), Builder (reports), Repository, DTO. |

### 27.4 Skills this project demonstrates

Recursive algorithms, API design, schema and contract thinking, clean architecture, CI/CD, database modeling, security awareness, automated testing, cloud deployment.

---

## 28. Risks and Mitigations

| Risk | Mitigation |
|---|---|
| Scope creep | Build in phases; ship after Phase 3 even if nothing else gets done |
| `$ref` and composition complexity | Start with simple specs; add complexity gradually with fixtures |
| False positives (flagging safe changes) | Conservative rules plus config overrides; document each rule's reasoning |
| False negatives (missing a real break) | Direction-aware rules, large fixture suite, test on real specs |
| Huge specs slow or memory heavy | Profile early; cache resolved schemas; lazy traversal |
| GitHub API complexity | Start with plain Actions plus CLI; add the GitHub App later |
| Time overrun | Treat dashboard and extras as optional |
| Spring learning curve | Keep the server thin; logic lives in plain-Java `core` |

---

## 29. Final Checklist

**Core**
- [ ] Parser handles OpenAPI 3.0 and 3.1 (and ideally converts Swagger 2.0)
- [ ] All rules in section 10 implemented and tested
- [ ] Recursive schemas safe
- [ ] Deterministic ordered output
- [ ] Semver suggestion

**CLI**
- [ ] `diff` and `validate` commands
- [ ] Console, JSON, Markdown output
- [ ] Correct exit codes
- [ ] Released jar

**Server**
- [ ] Projects, specs, analyses, consumers endpoints
- [ ] Flyway migrations
- [ ] API key auth
- [ ] Async analysis with status
- [ ] Global error handling
- [ ] Swagger UI for the server itself

**GitHub**
- [ ] Workflow file that fails on breaking changes
- [ ] PR comment (updated, not duplicated)
- [ ] Branch protection documented
- [ ] (Optional) GitHub App with check runs

**Consumers**
- [ ] Registry CRUD
- [ ] Impact analysis in reports
- [ ] Consumer matrix view

**Dashboard**
- [ ] Project list, run details, diff viewer, consumers

**Quality**
- [ ] 80%+ coverage on core (aim higher)
- [ ] Tested on real public specs with recorded results
- [ ] CI green for the project itself
- [ ] Dogfooding in CI

**Delivery**
- [ ] Docker Compose works with one command
- [ ] Deployed on AWS
- [ ] README with GIF, diagram, benchmarks
- [ ] Demo repo and demo video
- [ ] Resume bullets written with real numbers
- [ ] Interview answers practiced

---

*Start with Phase 0 and Phase 1. A working `apiguardian diff old.yaml new.yaml` is the foundation everything else builds on.*
