package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Names x changes multiplies (200 consumers on an endpoint losing 10,000 fields is 2,000,000 stored names), so
 * an analysis has a budget of consumer names and characters, checked before anything is stored. Lowered here:
 * 30 names and 120 characters, which three 4-character consumers on 10 changes meet exactly.
 */
@TestPropertySource(properties = {"apiguardian.analysis.max-consumer-names=30",
        "apiguardian.analysis.max-consumer-chars=120"})
class AnalysisConsumerBudgetTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void exactlyAtTheBudgetPassesAndOneChangeMoreIs400WithNothingStored() throws Exception {
        long project = project("c1", "c2", "c3"); // 3 x 2 = 6 characters per change
        assertThat(analyze(project, 10).getStatus()).isEqualTo(201);

        long other = project("c001", "c002", "c003"); // 3 x 4 = 12 characters per change
        MockHttpServletResponse ok = analyze(other, 10); // 30 names, 120 characters: both exactly at the limit
        assertThat(ok.getStatus()).as(ok.getContentAsString()).isEqualTo(201);
        assertThat(count("analysis_runs", other)).isEqualTo(1);

        MockHttpServletResponse tooMany = analyze(other, 11); // 33 names
        assertThat(tooMany.getStatus()).isEqualTo(400);
        JsonNode body = json.readTree(tooMany.getContentAsString());
        assertThat(body.get("error").asText()).isEqualTo("INVALID_SPEC");
        assertThat(body.get("message").asText()).contains("33 times").contains("at most 30 names and 120 characters");
        assertThat(count("analysis_runs", other)).isEqualTo(1); // still only the first
        assertThat(count("spec_versions", other)).isEqualTo(2);
    }

    @Test
    void theCharacterBudgetAppliesOnItsOwn() throws Exception {
        long project = project("c0001", "c0002", "c0003"); // 3 names on 10 changes = 30 names, but 150 characters
        MockHttpServletResponse reply = analyze(project, 10);
        assertThat(reply.getStatus()).isEqualTo(400);
        assertThat(json.readTree(reply.getContentAsString()).get("message").asText()).contains("150 characters");
        assertThat(count("analysis_runs", project)).isZero();
        assertThat(count("spec_versions", project)).isZero();
    }

    @Test
    void withoutConsumersTheBudgetDoesNotApply() throws Exception {
        assertThat(analyze(project(), 500).getStatus()).isEqualTo(201);
    }

    private long project(String... consumers) throws Exception {
        long project = body(post("/api/v1/projects"), Map.of("name", "budget-" + UUID.randomUUID())).get("id").asLong();
        for (String name : consumers) {
            long id = body(post("/api/v1/projects/" + project + "/consumers"), Map.of("name", name)).get("id").asLong();
            body(post("/api/v1/consumers/" + id + "/usages"), Map.of("method", "GET", "path", "/x"));
        }
        return project;
    }

    private JsonNode body(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                          Object content) throws Exception {
        return json.readTree(mvc.perform(request.header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(content))).andReturn().getResponse().getContentAsString());
    }

    /** GET /x loses {@code removed} response properties. */
    private MockHttpServletResponse analyze(long project, int removed) throws Exception {
        return mvc.perform(post("/api/v1/projects/" + project + "/analyses").header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("baseSpec", spec(removed), "headSpec", spec(0)))))
                .andReturn().getResponse();
    }

    private static String spec(int properties) {
        StringBuilder props = new StringBuilder();
        for (int i = 0; i < properties; i++) {
            props.append(i == 0 ? "" : ", ").append('p').append(i).append(": {type: string}");
        }
        return "openapi: 3.0.3\ninfo: {title: t, version: 1.0.0}\npaths:\n  /x:\n    get:\n      responses:\n"
                + "        '200':\n          description: ok\n          content:\n            application/json:\n"
                + "              schema: {type: object, properties: {" + props + "}}\n";
    }

    private long count(String table, long project) {
        return jdbc.queryForObject("select count(*) from " + table + " where project_id = ?", Long.class, project);
    }
}
