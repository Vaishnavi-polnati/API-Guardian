package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.ApiGuardian;
import dev.apiguardian.core.FailOn;
import dev.apiguardian.core.GuardianConfig;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.report.ConsoleRenderer;
import dev.apiguardian.core.report.JsonRenderer;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.core.report.RenderOptions;
import dev.apiguardian.server.dto.AnalysisRequest;
import dev.apiguardian.server.repository.AnalysisRunRepository;
import dev.apiguardian.server.repository.SpecVersionRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class AnalysisApiTest extends IntegrationTest {

    private static final String PROJECTS = "/api/v1/projects";
    private static final String RUNS = "/api/v1/analyses/";

    private static final String V1 = sample("user-service-v1.yaml");
    private static final String BREAKING = sample("user-service-v2-breaking.yaml");
    private static final String FIXED = sample("user-service-v2-fixed.yaml");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AnalysisRunRepository runs;
    @Autowired SpecVersionRepository specs;
    @Autowired JdbcTemplate jdbc;

    private record Reply(int status, JsonNode body) {
    }

    @Test
    void breakingPairFailsAndGetEqualsPost() throws Exception {
        long project = project(null);
        Reply posted = analyze(project, Map.of("baseSpec", V1, "headSpec", BREAKING,
                "prNumber", 7, "branch", "feature", "headSha", "abc123"));

        assertThat(posted.status()).isEqualTo(201);
        JsonNode body = posted.body();
        assertThat(body.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(body.get("passed").asBoolean()).isFalse();
        assertThat(body.get("suggestedBump").asText()).isEqualTo("MAJOR");
        assertThat(body.get("summary").get("breaking").asInt()).isEqualTo(3);
        assertThat(body.get("prNumber").asInt()).isEqualTo(7);
        assertThat(body.get("createdAt").asText()).endsWith("Z");
        assertThat(body.get("baseSpecId").asLong()).isPositive().isNotEqualTo(body.get("headSpecId").asLong());
        assertThat(body.get("headSpecId").asLong()).isPositive();
        assertThat(body.get("changes")).isNotEmpty();
        assertThat(body.get("changes").get(0).properties()).extracting(Map.Entry::getKey).containsExactly(
                "type", "severity", "direction", "method", "path", "location", "fieldPath", "oldValue",
                "newValue", "message", "affectedConsumers");

        Reply fetched = send(get(RUNS + body.get("runId").asLong()), ADMIN_KEY, null);
        assertThat(fetched.status()).isEqualTo(200);
        assertThat(fetched.body()).isEqualTo(body);

        assertThat(specs.findAll().stream().filter(s -> s.getProjectId() == project))
                .extracting(s -> s.getBranch() + "/" + s.getGitSha())
                .containsExactlyInAnyOrder("null/null", "feature/abc123");
    }

    @Test
    void fixedPairPasses() throws Exception {
        Reply reply = analyze(project(null), Map.of("baseSpec", V1, "headSpec", FIXED));

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body().get("passed").asBoolean()).isTrue();
        assertThat(reply.body().get("summary").get("breaking").asInt()).isZero();
        assertThat(reply.body().get("prNumber").isNull()).isTrue();
    }

    @Test
    void storedSpecsCanBeUsedByIdButOnlyFromTheSameProject() throws Exception {
        long project = project(null);
        long base = store(project, V1);
        long head = store(project, BREAKING);

        Reply reply = analyze(project, Map.of("baseSpecId", base, "headSpecId", head));
        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body().get("summary").get("breaking").asInt()).isEqualTo(3);
        assertThat(reply.body().get("baseSpecId").asLong()).isEqualTo(base);
        assertThat(reply.body().get("headSpecId").asLong()).isEqualTo(head);
        Reply history = send(get(analysesUrl(project)), ADMIN_KEY, null);
        assertThat(history.body().get(0).get("baseSpecId").asLong()).isEqualTo(base);
        assertThat(history.body().get(0).get("headSpecId").asLong()).isEqualTo(head);

        long foreign = store(project(null), V1);
        long other = project(null);
        for (Map<String, Object> body : List.<Map<String, Object>>of(
                Map.of("baseSpecId", foreign, "headSpec", V1),
                Map.of("baseSpec", V1, "headSpecId", foreign))) {
            assertError(analyze(other, body), 404, "NOT_FOUND");
        }
        assertThat(specs.findTop100ByProjectIdOrderByCreatedAtDescIdDesc(other)).isEmpty();
    }

    @Test
    void eachSideNeedsExactlyOneOfContentAndId() throws Exception {
        long project = project(null);
        long id = store(project, V1);
        for (Map<String, Object> body : List.<Map<String, Object>>of(
                Map.of("headSpec", V1),
                Map.of("baseSpec", V1),
                Map.of("baseSpec", V1, "baseSpecId", id, "headSpec", V1),
                Map.of("baseSpec", V1, "headSpec", V1, "headSpecId", id),
                Map.of("baseSpec", "a\u0000", "headSpec", V1),
                Map.of("baseSpec", V1, "headSpec", "a\u0000"),
                Map.of("baseSpec", V1, "headSpec", V1, "branch", "b".repeat(201)),
                Map.of("baseSpec", V1, "headSpec", V1, "headSha", "s".repeat(65)),
                Map.of("baseSpecId", id, "headSpecId", id, "branch", "a\u0000"),
                Map.of("baseSpec", V1, "headSpec", V1, "prNumber", 0))) {
            assertError(analyze(project, body), 400, "VALIDATION_ERROR");
        }
        assertThat(rows(project)).isZero();
    }

    @Test
    void unparseableSpecIs400NamingTheSideAndLeavesNoRun() throws Exception {
        long project = project(null);
        Reply head = analyze(project, Map.of("baseSpec", V1, "headSpec", "a: 1"));
        Reply base = analyze(project, Map.of("baseSpec", "", "headSpec", V1));

        assertError(head, 400, "INVALID_SPEC");
        assertThat(head.body().get("message").asText()).startsWith("head spec: ");
        assertError(base, 400, "INVALID_SPEC");
        assertThat(base.body().get("message").asText()).startsWith("base spec: ");
        assertThat(rows(project)).isZero();
    }

    @Test
    void projectFailOnIsHonoured() throws Exception {
        // one risky change: a value added to a response enum
        String base = enumSpec("\"A\"");
        String head = enumSpec("\"A\",\"B\"");

        Reply risky = analyze(project("RISKY"), Map.of("baseSpec", base, "headSpec", head));
        Reply breaking = analyze(project("BREAKING"), Map.of("baseSpec", base, "headSpec", head));
        Reply none = analyze(project("NONE"), Map.of("baseSpec", V1, "headSpec", BREAKING));

        assertThat(risky.body().get("summary").get("risky").asInt()).isPositive();
        assertThat(risky.body().get("passed").asBoolean()).isFalse();
        assertThat(breaking.body().get("passed").asBoolean()).isTrue();
        assertThat(none.body().get("passed").asBoolean()).isTrue();
    }

    @Test
    void warningsArePrefixedAndStayWhole() throws Exception {
        // a newline inside the path name ends up inside the parser's warning
        String head = spec("1", "\"/a\\nb\":{\"get\":{}}");
        Reply posted = analyze(project(null), Map.of("baseSpec", spec("1", ""), "headSpec", head));

        assertThat(posted.status()).isEqualTo(201);
        List<String> warnings = new ArrayList<>();
        posted.body().get("warnings").forEach(w -> warnings.add(w.asText()));
        assertThat(warnings).anyMatch(w -> w.startsWith("head: ") && w.contains("/a b"))
                .allMatch(w -> w.startsWith("head: "));
        assertThat(send(get(RUNS + posted.body().get("runId").asLong()), ADMIN_KEY, null).body())
                .isEqualTo(posted.body());
    }

    @Test
    void nulProducedByTheParserIs400AndLeavesNoRun() throws Exception {
        long project = project(null);
        String empty = spec("1", "");
        for (String head : List.of(
                // in a path, a parser warning, a property name, an enum value and a description
                spec("1", "\"/a\\u0000\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}"),
                spec("1", "\"/a\\u0000\":{\"get\":{}}"),
                enumSpec("\"A\",\"B\\u0000\""),
                enumSpec("\"A\"").replace("\"state\"", "\"state\\u0000\""),
                enumSpec("\"A\"").replace("\"get\":{", "\"get\":{\"description\":\"d\\u0000\","))) {
            Reply reply = analyze(project, Map.of("baseSpec", head.contains("state") ? enumSpec("\"A\"") : empty,
                    "headSpec", head));
            assertError(reply, 400, "INVALID_SPEC");
            assertThat(reply.body().get("message").asText()).contains("NUL");
        }
        assertThat(rows(project)).isZero();
    }

    @Test
    void halfASurrogatePairReadsBackTheSameAsItWasPosted() throws Exception {
        String head = spec("1", "\"/a\\ud800\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}");
        Reply posted = analyze(project(null), Map.of("baseSpec", spec("1", ""), "headSpec", head));

        assertThat(posted.status()).isEqualTo(201);
        assertThat(send(get(RUNS + posted.body().get("runId").asLong()), ADMIN_KEY, null).body())
                .isEqualTo(posted.body());
    }

    @Test
    void versionNumberTooLargeForSemverIsTreatedAsNotSemver() throws Exception {
        Reply reply = analyze(project(null),
                Map.of("baseSpec", spec("99999999999.0.0", ""), "headSpec", spec("1", "")));

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body().get("suggestedVersion").isNull()).isTrue();
    }

    @Test
    void comparisonThatIsTooLargeIs400AndLeavesNoRun() throws Exception {
        long project = project(null);
        Reply reply = analyze(project, Map.of("baseSpec", sharedSchemas("string"), "headSpec",
                sharedSchemas("integer")));

        assertError(reply, 400, "INVALID_SPEC");
        assertThat(reply.body().get("message").asText()).contains("too large");
        assertThat(rows(project)).isZero();
    }

    /** 17 levels, each referencing the next one twice: 131072 changed paths from a few KB. */
    private static String sharedSchemas(String leafType) {
        StringBuilder schemas = new StringBuilder();
        for (int i = 0; i < 17; i++) {
            String next = "{\"$ref\":\"#/components/schemas/S" + (i + 1) + "\"}";
            schemas.append("\"S").append(i).append("\":{\"type\":\"object\",\"properties\":{\"a\":").append(next)
                    .append(",\"b\":").append(next).append("}},");
        }
        return "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{\"/s\":{\"get\":{"
                + "\"responses\":{\"200\":{\"description\":\"ok\",\"content\":{\"application/json\":{\"schema\":{"
                + "\"$ref\":\"#/components/schemas/S0\"}}}}}}}},\"components\":{\"schemas\":{" + schemas
                + "\"S17\":{\"type\":\"" + leafType + "\"}}}}";
    }

    @Test
    void runIsNotKeptWhenItsChangesCannotBeSaved() throws Exception {
        long project = project(null);
        jdbc.execute("CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION USING ERRCODE = 'check_violation'; END $$");
        jdbc.execute("CREATE TRIGGER refuse_change BEFORE INSERT ON detected_changes FOR EACH ROW "
                + "WHEN (NEW.path = '/refused') EXECUTE FUNCTION refuse_change()");
        try {
            String head = spec("1", "\"/refused\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}");
            assertError(analyze(project, Map.of("baseSpec", spec("1", ""), "headSpec", head)), 409, "CONFLICT");
            assertThat(rows(project)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER refuse_change ON detected_changes");
            jdbc.execute("DROP FUNCTION refuse_change()");
        }
    }

    @Test
    void historyIsNewestFirstWithoutChanges() throws Exception {
        long project = project(null);
        long first = analyze(project, Map.of("baseSpec", V1, "headSpec", BREAKING)).body().get("runId").asLong();
        long second = analyze(project, Map.of("baseSpec", V1, "headSpec", FIXED)).body().get("runId").asLong();

        Reply list = send(get(analysesUrl(project)), ADMIN_KEY, null);

        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body()).extracting(r -> r.get("runId").asLong()).containsExactly(second, first);
        assertThat(list.body().get(1).has("changes")).isFalse();
        assertThat(list.body().get(1).get("summary").get("breaking").asInt()).isEqualTo(3);
        assertError(send(get(analysesUrl(999999)), ADMIN_KEY, null), 404, "PROJECT_NOT_FOUND");
    }

    @Test
    void reportsEqualWhatCoreRenders() throws Exception {
        long id = analyze(project(null), Map.of("baseSpec", V1, "headSpec", BREAKING)).body().get("runId").asLong();
        AnalysisResult expected = expected(V1, BREAKING);
        RenderOptions options = new RenderOptions(false, true, false, "base", "head");

        String markdown = report(id, "", "text/markdown;charset=UTF-8");
        assertThat(markdown).isEqualTo(new MarkdownRenderer().render(expected, options))
                .startsWith("<!-- api-guardian -->").contains("removed");
        assertThat(report(id, "?format=markdown", "text/markdown;charset=UTF-8")).isEqualTo(markdown);
        assertThat(report(id, "?format=json", "application/json;charset=UTF-8"))
                .isEqualTo(new JsonRenderer().render(expected, options));
        assertThat(report(id, "?format=console", "text/plain;charset=UTF-8"))
                .isEqualTo(new ConsoleRenderer().render(expected, options));
        assertError(send(get(RUNS + id + "/report?format=xml"), ADMIN_KEY, null), 400, "VALIDATION_ERROR");
    }

    @Test
    void anotherProjectsKeyGets404LikeAMissingRun() throws Exception {
        long own = project(null);
        long other = project(null);
        String key = send(post(PROJECTS + "/" + other + "/api-keys"), ADMIN_KEY, null).body().get("key").asText();
        long run = analyze(own, Map.of("baseSpec", V1, "headSpec", FIXED)).body().get("runId").asLong();

        for (String url : List.of(RUNS + run, RUNS + run + "/report", RUNS + 999999, RUNS + "999999/report")) {
            assertError(send(get(url), key, null), 404, "NOT_FOUND");
        }
        assertError(send(get(analysesUrl(own)), key, null), 403, "FORBIDDEN");
        assertError(send(post(analysesUrl(own)), key, Map.of("baseSpec", V1, "headSpec", V1)), 403, "FORBIDDEN");
        assertThat(send(post(analysesUrl(other)), key, Map.of("baseSpec", V1, "headSpec", V1)).status())
                .isEqualTo(201);
    }

    @Test
    void longFieldPathsPersist() throws Exception {
        String a = "a".repeat(160);
        String b = "b".repeat(160);
        String template = "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{\"/n\":{"
                + "\"get\":{\"responses\":{\"200\":{\"description\":\"ok\",\"content\":{\"application/json\":{"
                + "\"schema\":{\"$ref\":\"#/components/schemas/Node\"}}}}}}}},\"components\":{\"schemas\":{"
                + "\"Node\":{\"type\":\"object\",\"properties\":{\"" + a + "\":{\"type\":\"object\",\"properties\":{"
                + "\"" + b + "\":{\"type\":\"object\",\"properties\":{\"leaf\":{\"type\":\"LEAF\"},"
                + "\"next\":{\"$ref\":\"#/components/schemas/Node\"}}}}}}}}}}";

        Reply reply = analyze(project(null), Map.of("baseSpec", template.replace("LEAF", "string"),
                "headSpec", template.replace("LEAF", "integer")));

        assertThat(reply.status()).isEqualTo(201);
        assertThat(reply.body().get("changes")).anyMatch(c -> c.get("fieldPath").asText().length() > 300);
    }

    @Test
    void identicalInlineSpecsStillRecordBranchAndSha() throws Exception {
        long project = project(null);
        Reply reply = analyze(project, Map.of("baseSpec", V1, "headSpec", V1, "branch", "feature/x",
                "headSha", "abc123"));
        assertThat(reply.status()).isEqualTo(201);
        assertThat(jdbc.queryForList("select branch, git_sha from spec_versions where project_id = ?", project))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("branch", "feature/x")
                        .containsEntry("git_sha", "abc123"));
    }

    @Test
    void projectWithRunsCanBeDeleted() throws Exception {
        long project = project(null);
        analyze(project, Map.of("baseSpec", V1, "headSpec", BREAKING));

        var deleted = mvc.perform(delete(PROJECTS + "/" + project).header("X-API-Key", ADMIN_KEY))
                .andReturn().getResponse();

        assertThat(deleted.getStatus()).isEqualTo(204);
        assertThat(rows(project)).isZero();
    }

    @Test
    void requestDoesNotPrintTheSpecs() {
        assertThat(new AnalysisRequest("secret-base", null, "secret-head", null, 1, "sha", "main", false).toString())
                .doesNotContain("secret");
    }

    private static AnalysisResult expected(String base, String head) {
        var parser = new SpecParser();
        var b = parser.parse(base);
        var h = parser.parse(head);
        List<String> warnings = new ArrayList<>();
        b.warnings().forEach(w -> warnings.add("base: " + w));
        h.warnings().forEach(w -> warnings.add("head: " + w));
        return ApiGuardian.analyze(b.spec(), h.spec(), GuardianConfig.defaults(), List.of(), FailOn.BREAKING, warnings);
    }

    private String report(long runId, String query, String contentType) throws Exception {
        MockHttpServletResponse response = mvc.perform(get(RUNS + runId + "/report" + query)
                .header("X-API-Key", ADMIN_KEY)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo(contentType);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    private static String sample(String name) {
        try {
            return Files.readString(Path.of("..", "samples", name));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static String spec(String version, String paths) {
        return "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"" + version + "\"},\"paths\":{"
                + paths + "}}";
    }

    private static String enumSpec(String values) {
        return spec("1", "\"/e\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\",\"content\":{"
                + "\"application/json\":{\"schema\":{\"type\":\"object\",\"properties\":{\"state\":{"
                + "\"type\":\"string\",\"enum\":[" + values + "]}}}}}}}}}");
    }

    private static String analysesUrl(long project) {
        return PROJECTS + "/" + project + "/analyses";
    }

    private long rows(long project) {
        return runs.findTop100ByProjectIdOrderByCreatedAtDescIdDesc(project).size();
    }

    private long project(String failOn) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "analysis-" + UUID.randomUUID()));
        if (failOn != null) {
            body.put("failOn", failOn);
        }
        return send(post(PROJECTS), ADMIN_KEY, body).body().get("id").asLong();
    }

    private long store(long project, String content) throws Exception {
        return send(post(PROJECTS + "/" + project + "/specs"), ADMIN_KEY, Map.of("content", content))
                .body().get("id").asLong();
    }

    private Reply analyze(long project, Map<String, Object> body) throws Exception {
        return send(post(analysesUrl(project)), ADMIN_KEY, body);
    }

    private Reply send(MockHttpServletRequestBuilder request, String key, Object body) throws Exception {
        request.header("X-API-Key", key);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static void assertError(Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.body().get("error").asText()).isEqualTo(code);
        assertThat(reply.body().get("message").asText()).isNotBlank();
    }
}
