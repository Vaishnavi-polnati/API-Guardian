package dev.apiguardian.core.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Internal, library-independent model of an OpenAPI document. Security is resolved per operation. */
public record ApiSpec(String title, String version, Map<String, PathItem> paths) {

    public enum HttpMethod { GET, PUT, POST, DELETE, OPTIONS, HEAD, PATCH, TRACE }

    public enum ParamLocation { PATH, QUERY, HEADER, COOKIE }

    public record PathItem(String path, Map<HttpMethod, Operation> operations) {}

    public record Operation(HttpMethod method, String path, String operationId, String summary,
                            String description, boolean deprecated, List<Parameter> parameters,
                            RequestBody requestBody, Map<String, ResponseDef> responses,
                            List<SecurityRequirement> security) {}

    public record Parameter(String name, ParamLocation in, boolean required, SchemaNode schema) {}

    public record RequestBody(boolean required, Map<String, SchemaNode> content) {}

    public record ResponseDef(String statusCode, Map<String, SchemaNode> content) {}

    /** One alternative of an operation's security: scheme name to scopes. */
    public record SecurityRequirement(Map<String, Set<String>> schemes) {}

    public record Constraints(BigDecimal minimum, BigDecimal maximum, Integer minLength, Integer maxLength,
                              String pattern, Integer minItems, Integer maxItems) {
        public static final Constraints NONE = new Constraints(null, null, null, null, null, null, null);

        public boolean isNone() {
            return this.equals(NONE);
        }
    }

    /** {@code type} is null for "any". {@code recursive} marks a cut-off point of a self-referencing schema. */
    public record SchemaNode(String type, String format, boolean nullable, List<String> enumValues,
                             Map<String, SchemaNode> properties, Set<String> required, SchemaNode items,
                             Constraints constraints, List<SchemaNode> oneOf, List<SchemaNode> anyOf,
                             Boolean additionalProperties, String defaultValue, boolean recursive) {

        public static final SchemaNode ANY = new SchemaNode(null, null, false, null, null, null, null,
                null, null, null, null, null, false);
        public static final SchemaNode RECURSIVE = new SchemaNode("object", null, false, null, null, null,
                null, null, null, null, null, null, true);

        public SchemaNode {
            enumValues = enumValues == null ? List.of() : enumValues;
            properties = properties == null ? Map.of() : properties;
            required = required == null ? Set.of() : required;
            constraints = constraints == null ? Constraints.NONE : constraints;
            oneOf = oneOf == null ? List.of() : oneOf;
            anyOf = anyOf == null ? List.of() : anyOf;
        }
    }
}
