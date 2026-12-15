# Architecture

```
openapi.yaml (YAML/JSON) ──SpecParser──▶ ApiSpec ──┐
                                                  ├─ DiffEngine ─▶ RawChange* ─ RuleEngine ─▶ Change*
openapi.yaml (other version) ─SpecParser─▶ ApiSpec ┘                                             │
                                                                       ImpactAnalyzer ◀── ConsumerUsage*
                                                                             │
                                                  SemverSuggester ◀──────────┘
                                                        │
                                              AnalysisResult ─▶ Console / Json / Markdown renderer
```

`ApiGuardian.analyze(...)` runs the whole pipeline. The CLI is a thin Picocli wrapper around it.

| Package (`dev.apiguardian.core`) | Job |
|---|---|
| `parser` | swagger-parser reads the document with `resolve=false`; `SpecConverter` resolves local `$ref`s itself and builds the model |
| `model` | `ApiSpec` and its nested records; own classes so the diff is not tied to a library |
| `diff` | `DiffEngine`: recursive comparison, emits neutral `RawChange` facts, sorted for stable output |
| `rules` | `Rule` interface, `RuleEngine` (first match wins, then config overrides), `DefaultRule`, `FormatChangedRule` |
| `impact` | `ConsumerUsage`, `ImpactAnalyzer`, `ConsumerFile` (consumers.yml loader) |
| `semver` | bump suggestion, next version, "bump too small" warning |
| `report` | `ConsoleRenderer`, `JsonRenderer`, `MarkdownRenderer` |
| root | `ApiGuardian` (facade), `AnalysisResult`, `GuardianConfig`, `FailOn` |

## Server

`server/` wraps `core` in Spring Boot: `controller` (REST, `/api/v1`), `service` (projects, spec versions, analysis,
reports), `repository` (Spring Data JPA), `entity`, `security`, `exception` (one JSON error body for everything).
Request path, outermost first: CORS, `ApiKeyFilter` (`X-API-Key` to a `Caller`, admin or one project),
`LimitFilter` (12 MB body limit, per-key rate limit; 413 and 429 pass back through CORS so browsers can read them),
Spring Security authorisation, controller. Each analysis stores both specs (deduplicated by SHA-256), the run and its
changes; `GET` renders a stored run exactly as the first response. Each analysis loads the project's consumer usages
in one query and hands them to core's `ImpactAnalyzer`; a stored change keeps its consumer names, and a report
rebuilt from the database looks owners up by those names. `ConsumerService` also builds the registry matrix. Schema:
`db/migration/V1__init.sql`, `V2` (change ids), `V3__consumers.sql`.

## Design principles

1. `core` has no framework dependency, so the CLI and a future server share it.
2. The differ states facts; the rule engine decides severity. They never mix.
3. Direction (request or response) is part of every schema change.
4. Output is deterministic: same input, same order.
5. Fail safe: a spec that cannot be read gives exit code 2, never a pass.

## Recursion and size

A `$ref` that points back to a schema already being expanded becomes a `recursive` marker node, and a depth cap of 30
nested refs stops runaway chains. Results of schemas that contained no cut are cached, so a schema reused by hundreds
of endpoints is converted once. Specs larger than 5 MB are rejected.

## Security notes

- Remote `$ref`s are never fetched; they become warnings.
- Spec-controlled text (field names, paths) is quoted in code spans and has backticks, pipes and newlines neutralised
  before it reaches a PR comment.
- The PR workflow passes `github.base_ref` through an environment variable, not inline in the shell script.
