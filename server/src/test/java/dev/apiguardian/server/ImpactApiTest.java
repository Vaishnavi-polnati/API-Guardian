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
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.report.ConsoleRenderer;
import dev.apiguardian.core.report.JsonRenderer;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.core.report.RenderOptions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ImpactApiTest extends IntegrationTest {

    private static final String V1 = sample("user-service-v1.yaml");
    private static final String BREAKING = sample("user-service-v2-breaking.yaml");
    private static final RenderOptions OPTIONS = new RenderOptions(false, true, false, "base", "head");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void sampleChangesNameTheConsumersTheyBreak() throws Exception {
        long project = project();
        consumer(project, "web-name", "a@example.com", use("GET", "/users/{id}", "RESPONSE", "name"));
        consumer(project, "web-id", null, use("GET", "/users/{id}", "RESPONSE", "id"));
        consumer(project, "whole", null, use("GET", "/users/{id}", null, null));
        consumer(project, "wrong-direction", null, use("GET", "/users/{id}", "REQUEST", "name"));
        consumer(project, "wrong-method", null, use("DELETE", "/users/{id}", "RESPONSE", "name"));
        consumer(project, "wrong-path", null, use("GET", "/users", "RESPONSE", "name"));
        consumer(project, "creator", "g@example.com", use("POST", "/users", "REQUEST", "email"));

        JsonNode run = analyze(project, V1, BREAKING);

        Map<String, List<String>> named = named(run);
        assertThat(named.get("PROPERTY_REMOVED GET /users/{id} name")).containsExactly("web-name", "whole");
        assertThat(named.get("PROPERTY_REMOVED GET /users/{id} email")).containsExactly("whole");
        assertThat(named.get("PROPERTY_ADDED_REQUIRED POST /users tenant")).containsExactly("creator");
        assertThat(named.values().stream().flatMap(List::stream))
                .doesNotContain("web-id", "wrong-direction", "wrong-method", "wrong-path");
    }

    @Test
    void fieldMatchingFollowsTheGuideRules() throws Exception {
        long project = project();
        consumer(project, "email-c", null, use("GET", "/a", "RESPONSE", "email"));
        consumer(project, "verified-c", null, use("GET", "/a", "RESPONSE", "emailVerified"));
        consumer(project, "city-c", null, use("GET", "/a", "RESPONSE", "user.address.city"));
        consumer(project, "user-c", null, use("GET", "/a", "RESPONSE", "user"));
        consumer(project, "query-c", null, use("POST", "/a", "REQUEST", "q"));
        consumer(project, "any-direction-c", null, use("GET", "/a", null, null));
        consumer(project, "gone-whole", null, use("GET", "/gone", null, null));
        consumer(project, "gone-field", null, use("GET", "/gone", "RESPONSE", "id"));
        consumer(project, "gone-post", null, use("POST", "/gone", "REQUEST", "x"));

        JsonNode run = analyze(project, FieldSpecs.BASE, FieldSpecs.HEAD);
        Map<String, List<String>> named = named(run);

        assertThat(named.get("PROPERTY_REMOVED GET /a emailVerified")).containsExactly("any-direction-c", "verified-c");
        assertThat(named.get("PROPERTY_REMOVED GET /a user.address.city"))
                .containsExactly("any-direction-c", "city-c", "user-c");
        assertThat(named.get("PROPERTY_REMOVED POST /a q")).containsExactly("query-c");
        // a path removed hits every consumer of any method and field on it
        assertThat(named.get("PATH_REMOVED null /gone null")).containsExactly("gone-field", "gone-post", "gone-whole");
        assertThat(named.values().stream().flatMap(List::stream)).doesNotContain("email-c");
    }

    @Test
    void reportsRebuiltFromTheDatabaseEqualTheDirectCoreRender() throws Exception {
        long project = project();
        consumer(project, "creator", "g@example.com", use("POST", "/users", "REQUEST", "email"));
        consumer(project, "web-name", "a@example.com", use("GET", "/users/{id}", "RESPONSE", "name"));
        consumer(project, "no-owner", null, use("GET", "/users/{id}", null, null));
        JsonNode run = analyze(project, V1, BREAKING);
        long id = run.get("runId").asLong();

        List<ConsumerUsage> usages = List.of(
                new ConsumerUsage("creator", "g@example.com", HttpMethod.POST, "/users", Direction.REQUEST, "email"),
                new ConsumerUsage("web-name", "a@example.com", HttpMethod.GET, "/users/{id}", Direction.RESPONSE,
                        "name"),
                new ConsumerUsage("no-owner", null, HttpMethod.GET, "/users/{id}", null, null));
        var parser = new SpecParser();
        List<String> warnings = new ArrayList<>();
        var base = parser.parse(V1);
        var head = parser.parse(BREAKING);
        base.warnings().forEach(w -> warnings.add("base: " + w));
        head.warnings().forEach(w -> warnings.add("head: " + w));
        AnalysisResult direct = ApiGuardian.analyze(base.spec(), head.spec(), GuardianConfig.defaults(), usages,
                FailOn.BREAKING, warnings);

        String markdown = report(id, "markdown");
        assertThat(markdown).isEqualTo(new MarkdownRenderer().render(direct, OPTIONS));
        assertThat(report(id, "json")).isEqualTo(new JsonRenderer().render(direct, OPTIONS));
        String console = report(id, "console");
        assertThat(console).isEqualTo(new ConsoleRenderer().render(direct, OPTIONS));
        assertThat(console).contains("Impact by consumer").contains("owner: g@example.com")
                .contains("owner: a@example.com");
        assertThat(markdown).contains("### 👥 Impact by consumer", "| `creator` | 1 | `g@example.com` |",
                "| `web-name` | 1 | `a@example.com` |", "| `no-owner` |").contains("Affected consumers");
        assertThat(fetch(id)).isEqualTo(run);
    }

    @Test
    void deletingAConsumerKeepsOldRunsReadableAndRegistryChangesDoNotRewriteThem() throws Exception {
        long project = project();
        long creator = consumer(project, "creator", "g@example.com", use("POST", "/users", "REQUEST", "email"));
        JsonNode first = analyze(project, V1, BREAKING);

        send(delete("/api/v1/consumers/" + creator), null).andReturn();
        consumer(project, "newcomer", null, use("POST", "/users", "REQUEST", "email"));
        JsonNode second = analyze(project, V1, BREAKING);

        assertThat(named(first).get("PROPERTY_ADDED_REQUIRED POST /users tenant")).containsExactly("creator");
        assertThat(named(second).get("PROPERTY_ADDED_REQUIRED POST /users tenant")).containsExactly("newcomer");
        assertThat(fetch(first.get("runId").asLong())).isEqualTo(first);
        String console = report(first.get("runId").asLong(), "console");
        assertThat(console).contains("creator -> ").doesNotContain("g@example.com"); // by name, owner is gone
    }

    @Test
    void aConsumerOfOneProjectNeverAppearsInAnother() throws Exception {
        long a = project();
        long b = project();
        consumer(a, "only-in-a", null, use("POST", "/users", "REQUEST", "email"));
        consumer(b, "only-in-b", null, use("POST", "/users", "REQUEST", "email"));

        assertThat(named(analyze(b, V1, BREAKING)).get("PROPERTY_ADDED_REQUIRED POST /users tenant"))
                .containsExactly("only-in-b");
        assertThat(named(analyze(a, V1, BREAKING)).get("PROPERTY_ADDED_REQUIRED POST /users tenant"))
                .containsExactly("only-in-a");
    }

    @Test
    void matrixListsEndpointsByPathMethodAndConsumer() throws Exception {
        long project = project();
        consumer(project, "Zeta", null, use("GET", "/b", "RESPONSE", "y"), use("GET", "/b", "RESPONSE", "x"),
                use("POST", "/a", null, null));
        consumer(project, "alpha", null, use("GET", "/b", null, null), use("GET", "/b", "REQUEST", "q"),
                use("DELETE", "/b", null, null));
        consumer(project, "idle", null);

        MockHttpServletResponse response = send(get("/api/v1/projects/" + project + "/consumers/matrix"), null)
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode matrix = json.readTree(response.getContentAsString());

        assertThat(matrix.get("consumers").findValuesAsText("name")).containsExactly("Zeta", "alpha", "idle"); // Java string order, not the database collation
        List<String> endpoints = new ArrayList<>();
        matrix.get("endpoints").forEach(e -> endpoints.add(e.get("path").asText() + " " + e.get("method").asText()));
        assertThat(endpoints).containsExactly("/a POST", "/b DELETE", "/b GET");
        JsonNode get = matrix.get("endpoints").get(2).get("consumers");
        assertThat(get).hasSize(3);
        assertThat(get.get(0).toString())
                .isEqualTo("{\"name\":\"Zeta\",\"direction\":\"RESPONSE\",\"fields\":[\"x\",\"y\"]}");
        assertThat(get.get(1).toString()).isEqualTo("{\"name\":\"alpha\",\"direction\":null,\"fields\":[]}");
        assertThat(get.get(2).toString()).isEqualTo("{\"name\":\"alpha\",\"direction\":\"REQUEST\",\"fields\":[\"q\"]}");

        long other = project();
        String key = jsonOf(send(post("/api/v1/projects/" + other + "/api-keys"), null)).get("key").asText();
        assertThat(mvc.perform(get("/api/v1/projects/" + project + "/consumers/matrix").header("X-API-Key", key))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/v1/projects/" + project + "/consumers/matrix")).andReturn().getResponse()
                .getStatus()).isEqualTo(401);
        assertThat(send(get("/api/v1/projects/987654321/consumers/matrix"), null).andReturn().getResponse()
                .getStatus()).isEqualTo(404);
        assertThat(jsonOf(send(get("/api/v1/projects/" + other + "/consumers/matrix"), null)).toString())
                .isEqualTo("{\"consumers\":[],\"endpoints\":[]}");
    }

    /** 5,000 usages (the project cap) against 2,000 changes: a scan of every usage per change took minutes. */
    @Test
    @Timeout(120)
    void impactStaysFastWithTheRegistryFullAndManyChanges() throws Exception {
        long project = project();
        jdbc.update("insert into consumers(project_id, name) select ?, 'c' || g from generate_series(1, 200) g",
                project);
        jdbc.update("insert into consumer_usages(consumer_id, http_method, path, direction, field_path) "
                + "select c.id, 'GET', '/p' || g, 'RESPONSE', 'id' from consumers c, generate_series(1, 25) g "
                + "where c.project_id = ?", project);
        StringBuilder paths = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            paths.append(i == 0 ? "" : ",").append("\"/p").append(i)
                    .append("\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}");
        }
        String base = "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{" + paths + "}}";
        String head = "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{}}";

        long start = System.nanoTime();
        JsonNode run = analyze(project, base, head);
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;

        assertThat(run.get("changes")).hasSize(2000);
        assertThat(named(run).get("PATH_REMOVED null /p3 null")).hasSize(200);
        assertThat(named(run).get("PATH_REMOVED null /p100 null")).isEmpty();
        assertThat(seconds).isLessThan(60);
    }

    private JsonNode analyze(long project, String base, String head) throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/projects/" + project + "/analyses"),
                Map.of("baseSpec", base, "headSpec", head)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return json.readTree(response.getContentAsString());
    }

    private JsonNode fetch(long runId) throws Exception {
        return jsonOf(send(get("/api/v1/analyses/" + runId), null));
    }

    private String report(long runId, String format) throws Exception {
        MockHttpServletResponse response = send(get("/api/v1/analyses/" + runId + "/report?format=" + format), null)
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    /** "TYPE METHOD path field" to the consumers named on that change. */
    private static Map<String, List<String>> named(JsonNode run) {
        Map<String, List<String>> out = new TreeMap<>();
        run.get("changes").forEach(c -> {
            List<String> names = new ArrayList<>();
            c.get("affectedConsumers").forEach(n -> names.add(n.asText()));
            out.put(c.get("type").asText() + " " + c.get("method").asText() + " " + c.get("path").asText() + " "
                    + c.get("fieldPath").asText(), names);
        });
        return out;
    }

    private static Map<String, Object> use(String method, String path, String direction, String field) {
        Map<String, Object> use = new LinkedHashMap<>();
        use.put("method", method);
        use.put("path", path);
        if (direction != null) {
            use.put("direction", direction);
        }
        if (field != null) {
            use.put("fields", List.of(field));
        }
        return use;
    }

    @SafeVarargs
    private long consumer(long project, String name, String owner, Map<String, Object>... uses) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("ownerEmail", owner);
        long id = jsonOf(send(post("/api/v1/projects/" + project + "/consumers"), body)).get("id").asLong();
        for (Map<String, Object> use : uses) {
            assertThat(send(post("/api/v1/consumers/" + id + "/usages"), use).andReturn().getResponse().getStatus())
                    .isEqualTo(201);
        }
        return id;
    }

    private long project() throws Exception {
        return jsonOf(send(post("/api/v1/projects"), Map.of("name", "impact-" + UUID.randomUUID()))).get("id")
                .asLong();
    }

    private JsonNode jsonOf(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions send(MockHttpServletRequestBuilder request, Object body)
            throws Exception {
        request.header("X-API-Key", ADMIN_KEY);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        return mvc.perform(request);
    }

    private static String sample(String name) {
        try {
            return Files.readString(Path.of("..", "samples", name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Inline specs: nested and similarly named fields, a removed path, a removed request field. */
    private static final class FieldSpecs {
        static final String BASE = spec("/a", "{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\",\"content\":{"
                + "\"application/json\":{\"schema\":{\"type\":\"object\",\"properties\":{"
                + "\"email\":{\"type\":\"string\"},\"emailVerified\":{\"type\":\"boolean\"},"
                + "\"user\":{\"type\":\"object\",\"properties\":{\"address\":{\"type\":\"object\",\"properties\":{"
                + "\"city\":{\"type\":\"string\"},\"zip\":{\"type\":\"string\"}}}}}}}}}}}},"
                + "\"post\":{\"requestBody\":{\"content\":{\"application/json\":{\"schema\":{\"type\":\"object\","
                + "\"properties\":{\"q\":{\"type\":\"string\"},\"r\":{\"type\":\"string\"}}}}}},"
                + "\"responses\":{\"200\":{\"description\":\"ok\"}}}}",
                "/gone", "{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}},"
                + "\"post\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}");
        static final String HEAD = spec("/a", "{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\","
                + "\"content\":{\"application/json\":{\"schema\":{\"type\":\"object\",\"properties\":{"
                + "\"email\":{\"type\":\"string\"},"
                + "\"user\":{\"type\":\"object\",\"properties\":{\"address\":{\"type\":\"object\",\"properties\":{"
                + "\"zip\":{\"type\":\"string\"}}}}}}}}}}}},"
                + "\"post\":{\"requestBody\":{\"content\":{\"application/json\":{\"schema\":{\"type\":\"object\","
                + "\"properties\":{\"r\":{\"type\":\"string\"}}}}}},\"responses\":{\"200\":{\"description\":\"ok\"}}}}");

        private static String spec(String... pathAndBody) {
            StringBuilder paths = new StringBuilder();
            for (int i = 0; i < pathAndBody.length; i += 2) {
                paths.append(i == 0 ? "" : ",").append('"').append(pathAndBody[i]).append("\":")
                        .append(pathAndBody[i + 1]);
            }
            return "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{" + paths + "}}";
        }
    }
}
