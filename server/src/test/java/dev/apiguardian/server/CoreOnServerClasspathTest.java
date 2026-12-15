package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;

import dev.apiguardian.core.parser.SpecParser;
import org.junit.jupiter.api.Test;

/** Spring Boot's BOM changes versions under core, so core's parser is checked on this classpath too. */
class CoreOnServerClasspathTest {

    private static final String SWAGGER_2 = """
            swagger: "2.0"
            info: {title: t, version: "1.0.0"}
            consumes: [application/json]
            produces: [application/json]
            securityDefinitions:
              basic: {type: basic}
              oauth: {type: oauth2, flow: implicit, authorizationUrl: "https://example.com/a", scopes: {read: r}}
            paths:
              /users/{id}:
                post:
                  security: [{oauth: [read]}]
                  parameters:
                    - {name: id, in: path, required: true, type: integer, format: int64, minimum: 1}
                    - {name: tags, in: query, type: array, items: {type: string, maxLength: 5}}
                    - {name: body, in: body, required: true, schema: {$ref: "#/definitions/User"}}
                  responses:
                    "200":
                      description: ok
                      schema: {$ref: "#/definitions/User"}
                      examples: {application/json: {name: a}}
              /upload:
                post:
                  consumes: [multipart/form-data]
                  parameters:
                    - {name: file, in: formData, required: true, type: file}
                  responses:
                    "200": {description: ok}
            definitions:
              User:
                type: object
                required: [name]
                xml: {name: user}
                properties:
                  name: {type: string, pattern: "a+", example: a}
                  born: {type: string, format: date-time, default: "2000-01-01T00:00:00Z"}
                  score: {type: number, maximum: 10, enum: [1, 2]}
            """;

    @Test
    void parsesSwagger2() {
        SpecParser.ParseResult result = new SpecParser().parse(SWAGGER_2);

        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).isEmpty();
        assertThat(result.spec()).isNotNull();
    }
}
