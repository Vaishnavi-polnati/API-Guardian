package dev.apiguardian.core;

import static dev.apiguardian.core.Fx.OK;
import static dev.apiguardian.core.Fx.bd;
import static dev.apiguardian.core.Fx.noBody;
import static dev.apiguardian.core.Fx.obj;
import static dev.apiguardian.core.Fx.objr;
import static dev.apiguardian.core.Fx.pm;
import static dev.apiguardian.core.Fx.resp;
import static dev.apiguardian.core.Fx.rq;
import static dev.apiguardian.core.Fx.rs;
import static dev.apiguardian.core.Fx.spec;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** One row per rule: base spec, head spec, and the exact set of classified changes expected. */
class DiffCasesTest {

    private static Arguments c(String name, String base, String head, String... expected) {
        return Arguments.of(Named.of(name, base), head, List.of(expected));
    }

    private static final String GET_OP = "{get: {responses: " + OK + "}}";
    private static final String GET_OK = "{/x: " + GET_OP + "}";
    private static final String SEC = "components: {securitySchemes: {key: {type: apiKey, in: header, name: X-Key}, "
            + "oauth: {type: oauth2, flows: {implicit: {authorizationUrl: 'https://a.example/auth', "
            + "scopes: {read: r, write: w}}}}}}";
    private static final String LIMIT_OPT = "[{name: limit, in: query, schema: {type: integer}}]";
    private static final String LIMIT_REQ = "[{name: limit, in: query, required: true, schema: {type: integer}}]";
    private static final String JSON_STR = "content: {application/json: {schema: {type: string}}}";

    private static String limit(String schema) {
        return pm("[{name: limit, in: query, schema: " + schema + "}]");
    }

    private static String xml(String json, String xml) {
        return resp("{'200': {description: ok, content: {" + json + xml + "}}}");
    }

    static Stream<Arguments> cases() {
        String idInt = "id: {type: integer}";
        String name = "name: {type: string}";
        String nameNullable = "name: {type: string, nullable: true}";
        String recursive = "components: {schemas: {Category: {type: object, properties: {name: {type: string}, "
                + "children: {type: array, items: {$ref: '#/components/schemas/Category'}}}}}}";
        String recursiveNoName = "components: {schemas: {Category: {type: object, properties: "
                + "{children: {type: array, items: {$ref: '#/components/schemas/Category'}}}}}}";
        String useCategory = "{/x: {get: {responses: {'200': {description: ok, content: {application/json: "
                + "{schema: {$ref: '#/components/schemas/Category'}}}}}}}}";
        String useFoo = "{/x: {get: {responses: {'200': {description: ok, content: {application/json: "
                + "{schema: {$ref: '#/components/schemas/Foo'}}}}}}}}";
        String useBar = useFoo.replace("Foo", "Bar");
        String allOfUse = "{/x: {get: {responses: {'200': {description: ok, content: {application/json: {schema: "
                + "{allOf: [{$ref: '#/components/schemas/Base'}, {type: object, properties: {extra: {type: string}}}]}"
                + "}}}}}}}";
        String limitRef = "{/x: {get: {parameters: [{$ref: '#/components/parameters/Limit'}], responses: " + OK + "}}}";

        return Stream.of(
                // ---- response side
                c("response property removed", rs(obj(idInt + ", email: {type: string}")), rs(obj(idInt)),
                        "BREAKING PROPERTY_REMOVED email"),
                c("response property added", rs(obj(idInt)), rs(obj(idInt + ", email: {type: string}")),
                        "SAFE PROPERTY_ADDED_OPTIONAL email"),
                c("response property type changed", rs(obj(idInt)), rs(obj("id: {type: string}")),
                        "BREAKING TYPE_CHANGED id"),
                c("response property became nullable", rs(obj(name)), rs(obj(nameNullable)),
                        "BREAKING NULLABLE_ADDED name"),
                c("response property no longer nullable", rs(obj(nameNullable)), rs(obj(name)),
                        "SAFE NULLABLE_REMOVED name"),
                c("response required became optional", rs(objr("id", idInt)), rs(obj(idInt)),
                        "BREAKING PROPERTY_BECAME_OPTIONAL id"),
                c("response optional became required", rs(obj(idInt)), rs(objr("id", idInt)),
                        "SAFE PROPERTY_BECAME_REQUIRED id"),
                c("response enum value added", rs(obj("status: {type: string, enum: [a, b]}")),
                        rs(obj("status: {type: string, enum: [a, b, c]}")), "RISKY ENUM_VALUE_ADDED status"),
                c("response enum value removed", rs(obj("status: {type: string, enum: [a, b]}")),
                        rs(obj("status: {type: string, enum: [a]}")), "SAFE ENUM_VALUE_REMOVED status"),
                c("response array item type changed", rs(obj("tags: {type: array, items: {type: integer}}")),
                        rs(obj("tags: {type: array, items: {type: string}}")), "BREAKING TYPE_CHANGED tags[]"),
                c("response nested property removed",
                        rs(obj("address: {type: object, properties: {city: {type: string}, zip: {type: string}}}")),
                        rs(obj("address: {type: object, properties: {city: {type: string}}}")),
                        "BREAKING PROPERTY_REMOVED address.zip"),
                c("response format widened", rs(obj("id: {type: integer, format: int32}")),
                        rs(obj("id: {type: integer, format: int64}")), "RISKY FORMAT_CHANGED id"),
                c("response format narrowed", rs(obj("id: {type: integer, format: int64}")),
                        rs(obj("id: {type: integer, format: int32}")), "BREAKING FORMAT_CHANGED id"),
                c("response date became date-time", rs(obj("d: {type: string, format: date}")),
                        rs(obj("d: {type: string, format: date-time}")), "BREAKING FORMAT_CHANGED d"),
                c("response root type changed", rs("{type: object}"), rs("{type: array, items: {type: object}}"),
                        "BREAKING TYPE_CHANGED"),
                c("response constraint tightened", rs(obj("score: {type: integer, maximum: 100}")),
                        rs(obj("score: {type: integer, maximum: 50}")), "SAFE CONSTRAINT_TIGHTENED score"),
                c("response constraint loosened", rs(obj("score: {type: integer, maximum: 50}")),
                        rs(obj("score: {type: integer, maximum: 100}")), "RISKY CONSTRAINT_LOOSENED score"),
                c("response oneOf member added", rs("{oneOf: [{type: string}]}"),
                        rs("{oneOf: [{type: string}, {type: integer}]}"), "RISKY COMPOSITION_MEMBER_ADDED"),
                c("response oneOf member removed", rs("{oneOf: [{type: string}, {type: integer}]}"),
                        rs("{oneOf: [{type: string}]}"), "SAFE COMPOSITION_MEMBER_REMOVED"),
                c("success status removed", resp("{'200': {description: ok}, '201': {description: ok}}"),
                        resp("{'200': {description: ok}}"), "BREAKING RESPONSE_SUCCESS_STATUS_REMOVED"),
                c("error status removed", resp("{'200': {description: ok}, '404': {description: nf}}"),
                        resp("{'200': {description: ok}}"), "SAFE RESPONSE_STATUS_REMOVED"),
                c("error status added", resp("{'200': {description: ok}}"),
                        resp("{'200': {description: ok}, '404': {description: nf}}"), "RISKY RESPONSE_STATUS_ADDED"),
                c("response media type removed",
                        xml("application/json: {schema: {type: string}}, ", "application/xml: {schema: {type: string}}"),
                        xml("application/json: {schema: {type: string}}", ""), "BREAKING MEDIA_TYPE_REMOVED"),
                c("response media type added",
                        xml("application/json: {schema: {type: string}}", ""),
                        xml("application/json: {schema: {type: string}}, ", "application/xml: {schema: {type: string}}"),
                        "SAFE MEDIA_TYPE_ADDED"),
                c("response untyped became typed is not a break", rs("{}"), rs("{type: string}")),

                // ---- request side
                c("request required property added", rq(obj(idInt)), rq(objr("name", idInt + ", " + name)),
                        "BREAKING PROPERTY_ADDED_REQUIRED name"),
                c("request optional property added", rq(obj(idInt)), rq(obj(idInt + ", " + name)),
                        "SAFE PROPERTY_ADDED_OPTIONAL name"),
                c("request property removed", rq(obj(idInt + ", " + name)), rq(obj(idInt)),
                        "RISKY PROPERTY_REMOVED name"),
                c("request property removed with additionalProperties false", rq(obj(idInt + ", " + name)),
                        rq("{type: object, additionalProperties: false, properties: {" + idInt + "}}"),
                        "BREAKING PROPERTY_REMOVED_STRICT name"),
                c("request property type changed", rq(obj(idInt)), rq(obj("id: {type: string}")),
                        "BREAKING TYPE_CHANGED id"),
                c("request optional became required", rq(obj(idInt)), rq(objr("id", idInt)),
                        "BREAKING PROPERTY_BECAME_REQUIRED id"),
                c("request required became optional", rq(objr("id", idInt)), rq(obj(idInt)),
                        "SAFE PROPERTY_BECAME_OPTIONAL id"),
                c("request enum value removed", rq(obj("status: {type: string, enum: [a, b]}")),
                        rq(obj("status: {type: string, enum: [a]}")), "BREAKING ENUM_VALUE_REMOVED status"),
                c("request enum value added", rq(obj("status: {type: string, enum: [a]}")),
                        rq(obj("status: {type: string, enum: [a, b]}")), "SAFE ENUM_VALUE_ADDED status"),
                c("request constraint tightened", rq(obj("name: {type: string, minLength: 1}")),
                        rq(obj("name: {type: string, minLength: 5}")), "BREAKING CONSTRAINT_TIGHTENED name"),
                c("request constraint loosened", rq(obj("name: {type: string, minLength: 5}")),
                        rq(obj("name: {type: string, minLength: 1}")), "SAFE CONSTRAINT_LOOSENED name"),
                c("request pattern added", rq(obj(name)), rq(obj("name: {type: string, pattern: '^a'}")),
                        "BREAKING CONSTRAINT_TIGHTENED name"),
                c("request property became nullable", rq(obj(name)), rq(obj(nameNullable)),
                        "SAFE NULLABLE_ADDED name"),
                c("request format narrowed", rq(obj("id: {type: integer, format: int64}")),
                        rq(obj("id: {type: integer, format: int32}")), "BREAKING FORMAT_CHANGED id"),
                c("request format widened", rq(obj("id: {type: integer, format: int32}")),
                        rq(obj("id: {type: integer, format: int64}")), "SAFE FORMAT_CHANGED id"),
                c("request oneOf member removed", rq("{oneOf: [{type: string}, {type: integer}]}"),
                        rq("{oneOf: [{type: string}]}"), "BREAKING COMPOSITION_MEMBER_REMOVED"),
                c("request oneOf member added", rq("{oneOf: [{type: string}]}"),
                        rq("{oneOf: [{type: string}, {type: integer}]}"), "SAFE COMPOSITION_MEMBER_ADDED"),
                c("request untyped became typed", rq("{}"), rq("{type: string}"), "BREAKING TYPE_CHANGED"),
                c("request typed became untyped is safe", rq("{type: string}"), rq("{}")),
                c("request body became required", bd("{" + JSON_STR + "}"), bd("{required: true, " + JSON_STR + "}"),
                        "BREAKING REQUEST_BODY_BECAME_REQUIRED"),
                c("request body became optional", bd("{required: true, " + JSON_STR + "}"), bd("{" + JSON_STR + "}"),
                        "SAFE REQUEST_BODY_BECAME_OPTIONAL"),
                c("request media type removed",
                        bd("{content: {application/json: {schema: {type: string}}, application/xml: {schema: {type: string}}}}"),
                        bd("{" + JSON_STR + "}"), "BREAKING MEDIA_TYPE_REMOVED"),
                c("request body removed", bd("{" + JSON_STR + "}"), noBody(), "RISKY REQUEST_BODY_REMOVED"),
                c("optional request body added", noBody(), bd("{" + JSON_STR + "}"), "SAFE REQUEST_BODY_ADDED"),
                c("required request body added", noBody(), bd("{required: true, " + JSON_STR + "}"),
                        "BREAKING REQUEST_BODY_ADDED_REQUIRED"),

                // ---- parameters
                c("required parameter added", pm("[]"), pm(LIMIT_REQ), "BREAKING PARAM_ADDED_REQUIRED limit"),
                c("optional parameter added", pm("[]"), pm(LIMIT_OPT), "SAFE PARAM_ADDED_OPTIONAL limit"),
                c("parameter removed", pm(LIMIT_OPT), pm("[]"), "RISKY PARAM_REMOVED limit"),
                c("parameter became required", pm(LIMIT_OPT), pm(LIMIT_REQ), "BREAKING PARAM_BECAME_REQUIRED limit"),
                c("parameter became optional", pm(LIMIT_REQ), pm(LIMIT_OPT), "SAFE PARAM_BECAME_OPTIONAL limit"),
                c("parameter type changed", limit("{type: integer}"), limit("{type: string}"),
                        "BREAKING TYPE_CHANGED limit"),
                c("parameter location changed", pm(LIMIT_OPT),
                        pm("[{name: limit, in: header, schema: {type: integer}}]"),
                        "BREAKING PARAM_LOCATION_CHANGED limit"),
                c("parameter enum value removed", limit("{type: string, enum: [a, b]}"),
                        limit("{type: string, enum: [a]}"), "BREAKING ENUM_VALUE_REMOVED limit"),
                c("parameter enum value added", limit("{type: string, enum: [a]}"),
                        limit("{type: string, enum: [a, b]}"), "SAFE ENUM_VALUE_ADDED limit"),
                c("parameter constraint tightened", limit("{type: integer, maximum: 100}"),
                        limit("{type: integer, maximum: 50}"), "BREAKING CONSTRAINT_TIGHTENED limit"),
                c("parameter default changed", limit("{type: integer, default: 10}"),
                        limit("{type: integer, default: 20}"), "RISKY DEFAULT_CHANGED limit"),
                c("parameter via $ref became required",
                        spec(limitRef, "components: {parameters: {Limit: {name: limit, in: query, schema: {type: integer}}}}"),
                        spec(limitRef, "components: {parameters: {Limit: {name: limit, in: query, required: true, "
                                + "schema: {type: integer}}}}"),
                        "BREAKING PARAM_BECAME_REQUIRED limit"),

                // ---- endpoints
                c("path removed", spec("{/a: " + GET_OP + ", /b: " + GET_OP + "}"), spec("{/a: " + GET_OP + "}"),
                        "BREAKING PATH_REMOVED"),
                c("path added", spec("{/a: " + GET_OP + "}"), spec("{/a: " + GET_OP + ", /b: " + GET_OP + "}"),
                        "SAFE PATH_ADDED"),
                c("operation removed", spec("{/x: {get: {responses: " + OK + "}, post: {responses: " + OK + "}}}"),
                        spec(GET_OK), "BREAKING OPERATION_REMOVED"),
                c("operation added", spec(GET_OK),
                        spec("{/x: {get: {responses: " + OK + "}, post: {responses: " + OK + "}}}"),
                        "SAFE OPERATION_ADDED"),
                c("operation deprecated", spec(GET_OK),
                        spec("{/x: {get: {deprecated: true, responses: " + OK + "}}}"), "SAFE OPERATION_DEPRECATED"),
                c("operation undeprecated", spec("{/x: {get: {deprecated: true, responses: " + OK + "}}}"),
                        spec(GET_OK), "SAFE OPERATION_UNDEPRECATED"),
                c("operationId changed", spec("{/x: {get: {operationId: a, responses: " + OK + "}}}"),
                        spec("{/x: {get: {operationId: b, responses: " + OK + "}}}"), "RISKY OPERATION_ID_CHANGED"),

                // ---- security
                c("security requirement added", spec(GET_OK, SEC), spec(GET_OK, SEC + "\nsecurity: [{key: []}]"),
                        "BREAKING SECURITY_REQUIREMENT_ADDED key"),
                c("security requirement removed", spec(GET_OK, SEC + "\nsecurity: [{key: []}]"), spec(GET_OK, SEC),
                        "SAFE SECURITY_REQUIREMENT_REMOVED key"),
                c("security scope added", spec(GET_OK, SEC + "\nsecurity: [{oauth: [read]}]"),
                        spec(GET_OK, SEC + "\nsecurity: [{oauth: [read, write]}]"),
                        "BREAKING SECURITY_SCOPE_ADDED oauth"),
                c("operation security overrides global", spec(GET_OK, SEC + "\nsecurity: [{key: []}]"),
                        spec("{/x: {get: {security: [], responses: " + OK + "}}}", SEC + "\nsecurity: [{key: []}]"),
                        "SAFE SECURITY_REQUIREMENT_REMOVED key"),

                // ---- things that must not be reported
                c("identical specs", rs(obj(idInt)), rs(obj(idInt))),
                c("summary change is a doc change", spec("{/x: {get: {summary: a, responses: " + OK + "}}}"),
                        spec("{/x: {get: {summary: b, responses: " + OK + "}}}"), "SAFE DOC_CHANGED"),
                c("schema description change is ignored",
                        rs(obj("id: {type: integer, description: one}")), rs(obj("id: {type: integer, description: two}"))),
                c("vendor extension ignored", spec(GET_OK),
                        spec("{/x: {get: {x-internal: true, responses: " + OK + "}}}")),
                c("renamed $ref with the same shape is no change",
                        spec(useFoo, "components: {schemas: {Foo: {type: object, properties: {id: {type: integer}}}}}"),
                        spec(useBar, "components: {schemas: {Bar: {type: object, properties: {id: {type: integer}}}}}")),
                c("recursive schema unchanged", spec(useCategory, recursive), spec(useCategory, recursive)),
                c("recursive schema property removed", spec(useCategory, recursive), spec(useCategory, recursiveNoName),
                        "BREAKING PROPERTY_REMOVED name"),
                c("allOf members are merged",
                        spec(allOfUse, "components: {schemas: {Base: {type: object, properties: {id: {type: integer}}}}}"),
                        spec(allOfUse, "components: {schemas: {Base: {type: object, properties: {code: {type: string}}}}}"),
                        "BREAKING PROPERTY_REMOVED id", "SAFE PROPERTY_ADDED_OPTIONAL code"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void classifiesChanges(String base, String head, List<String> expected) {
        List<String> actual = Fx.analyze(base, head).stream().map(Fx::brief).sorted().toList();
        List<String> want = expected.stream().sorted().toList();
        assertThat(actual).containsExactlyElementsOf(want);
    }

    @org.junit.jupiter.api.Test
    @SuppressWarnings("unchecked")
    void everyChangeTypeHasAFixture() {
        java.util.Set<String> covered = new java.util.HashSet<>();
        cases().forEach(a -> ((List<String>) a.get()[2]).forEach(e -> covered.add(e.split(" ")[1])));
        List<String> missing = Arrays.stream(dev.apiguardian.core.change.ChangeType.values()).map(Enum::name)
                .filter(n -> !covered.contains(n)).toList();
        assertThat(missing).as("change types without a fixture").isEmpty();
    }

    @org.junit.jupiter.api.Test
    void atLeastFortyCases() {
        assertThat(cases().count()).isGreaterThanOrEqualTo(40);
        assertThat(Arrays.stream(dev.apiguardian.core.change.ChangeType.values()).count()).isGreaterThanOrEqualTo(40);
    }
}
