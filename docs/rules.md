# Rules

Consumers **send requests and read responses**. Making the server stricter on input can break callers who send the
old input. Making the server different on output can break callers who read the old output. So the same change can
have a different severity per direction. The source of truth is `core/.../rules/DefaultRule.java` and
`FormatChangedRule.java`; every row below has a test in `DiffCasesTest`.

Config keys are the change type names. Set a severity (`BREAKING`, `RISKY`, `SAFE`) or `IGNORE` in `apiguardian.yml`.

## Endpoint level

| Change type | Severity | Why |
|---|---|---|
| `PATH_REMOVED`, `OPERATION_REMOVED` | BREAKING | Callers get 404 or 405 |
| `PATH_ADDED`, `OPERATION_ADDED` | SAFE | New capability |
| `OPERATION_DEPRECATED`, `OPERATION_UNDEPRECATED` | SAFE | Heads-up only |
| `OPERATION_ID_CHANGED` | RISKY | Breaks generated client code |
| `DOC_CHANGED` | SAFE | Summary or description only; hidden unless `--include-docs`; not counted |

## Parameters (request)

| Change type | Severity | Why |
|---|---|---|
| `PARAM_ADDED_REQUIRED` | BREAKING | Old callers do not send it |
| `PARAM_ADDED_OPTIONAL` | SAFE | Old callers still work |
| `PARAM_REMOVED` | RISKY | Callers may still send it |
| `PARAM_BECAME_REQUIRED` | BREAKING | Old callers may omit it |
| `PARAM_BECAME_OPTIONAL` | SAFE | More lenient |
| `PARAM_LOCATION_CHANGED` | BREAKING | Callers send it in the wrong place (same name, other location) |
| `DEFAULT_CHANGED` | RISKY | Behaviour shifts for callers that rely on the default |

A parameter schema is compared with the schema rules below, in the request direction.

## Request body and responses

| Change type | Severity | Why |
|---|---|---|
| `REQUEST_BODY_ADDED_REQUIRED`, `REQUEST_BODY_BECAME_REQUIRED` | BREAKING | Old callers send none |
| `REQUEST_BODY_ADDED`, `REQUEST_BODY_BECAME_OPTIONAL` | SAFE | |
| `REQUEST_BODY_REMOVED` | RISKY | Callers still send it |
| `MEDIA_TYPE_REMOVED` | BREAKING | Callers using it fail (request or response) |
| `MEDIA_TYPE_ADDED` | SAFE | |
| `RESPONSE_SUCCESS_STATUS_REMOVED` (2xx) | BREAKING | Consumers expect it |
| `RESPONSE_STATUS_REMOVED` (other) | SAFE | |
| `RESPONSE_STATUS_ADDED` | RISKY | Consumers may not handle it |

## Schemas (direction matters)

| Change type | Request | Response |
|---|---|---|
| `TYPE_CHANGED` | BREAKING | BREAKING |
| `PROPERTY_ADDED_REQUIRED` | BREAKING | SAFE |
| `PROPERTY_ADDED_OPTIONAL` | SAFE | SAFE |
| `PROPERTY_REMOVED` | RISKY | BREAKING |
| `PROPERTY_REMOVED_STRICT` (head has `additionalProperties: false`) | BREAKING | BREAKING |
| `PROPERTY_BECAME_REQUIRED` | BREAKING | SAFE |
| `PROPERTY_BECAME_OPTIONAL` | SAFE | BREAKING |
| `NULLABLE_ADDED` | SAFE | BREAKING |
| `NULLABLE_REMOVED` | BREAKING | SAFE |
| `ENUM_VALUE_ADDED` | SAFE | RISKY |
| `ENUM_VALUE_REMOVED` | BREAKING | SAFE |
| `CONSTRAINT_TIGHTENED` (min/max, length, items, pattern, enum added) | BREAKING | SAFE |
| `CONSTRAINT_LOOSENED` | SAFE | RISKY |
| `COMPOSITION_MEMBER_ADDED` (`oneOf`/`anyOf`) | SAFE | RISKY |
| `COMPOSITION_MEMBER_REMOVED` | BREAKING | SAFE |
| `FORMAT_CHANGED` | widening: SAFE; otherwise BREAKING | widening: RISKY; otherwise BREAKING |

`FORMAT_CHANGED` widening means `int32` to `int64`, `float` to `double`, or the format being removed.
A changed `pattern` cannot be compared, so it counts as tightened. A schema going from "any" to a type is
breaking in a request and ignored in a response; the reverse is ignored in a request and breaking in a response.

## Security

| Change type | Severity |
|---|---|
| `SECURITY_REQUIREMENT_ADDED` | BREAKING |
| `SECURITY_SCOPE_ADDED` | BREAKING |
| `SECURITY_REQUIREMENT_REMOVED` | SAFE |

Security is compared per operation after global security is applied. An operation with `security: []` is public.

## Never reported

A renamed `$ref` with the same shape, description or example text, and `x-` vendor extensions. `allOf` is merged
before comparing, so moving a property between members is not a change.
