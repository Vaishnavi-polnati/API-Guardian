package dev.apiguardian.core;

import static org.assertj.core.api.Assertions.assertThat;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.parser.SpecParser;
import java.util.List;

/** Test fixtures: tiny OpenAPI documents built from YAML flow-style fragments. */
public final class Fx {
    private Fx() {}

    public static final String OK = "{'200': {description: ok}}";

    public static String spec(String paths) {
        return spec(paths, "");
    }

    public static String spec(String paths, String extra) {
        return "openapi: 3.0.3\ninfo: {title: t, version: 1.0.0}\n" + extra + "\npaths: " + paths + "\n";
    }

    /** GET /x with the given responses map. */
    public static String resp(String responses) {
        return spec("{/x: {get: {responses: " + responses + "}}}");
    }

    /** GET /x returning the schema as 200 JSON. */
    public static String rs(String schema) {
        return resp("{'200': {description: ok, content: {application/json: {schema: " + schema + "}}}}");
    }

    /** POST /x taking the schema as JSON body. */
    public static String rq(String schema) {
        return bd("{content: {application/json: {schema: " + schema + "}}}");
    }

    public static String bd(String requestBody) {
        return spec("{/x: {post: {requestBody: " + requestBody + ", responses: " + OK + "}}}");
    }

    public static String noBody() {
        return spec("{/x: {post: {responses: " + OK + "}}}");
    }

    /** GET /x with the given parameters list. */
    public static String pm(String params) {
        return spec("{/x: {get: {parameters: " + params + ", responses: " + OK + "}}}");
    }

    public static String obj(String props) {
        return "{type: object, properties: {" + props + "}}";
    }

    public static String objr(String required, String props) {
        return "{type: object, required: [" + required + "], properties: {" + props + "}}";
    }

    public static ApiSpec parse(String yaml) {
        var result = new SpecParser().parse(yaml);
        assertThat(result.errors()).as("parse errors for:\n" + yaml).isEmpty();
        return result.spec();
    }

    public static List<Change> analyze(String base, String head) {
        return ApiGuardian.analyze(parse(base), parse(head), GuardianConfig.defaults(), List.of(), null, List.of())
                .changes();
    }

    /** "SEVERITY TYPE fieldPath" (fieldPath omitted when empty). */
    public static String brief(Change c) {
        String fp = c.fieldPath() == null ? "" : c.fieldPath();
        return c.severity() + " " + c.type() + (fp.isEmpty() ? "" : " " + fp);
    }
}
