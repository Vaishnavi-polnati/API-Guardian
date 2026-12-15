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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** The server-side caps on one analysis, and that nothing is stored for a comparison that is refused. */
@TestPropertySource(properties = "apiguardian.analysis.max-changes=5")
class AnalysisLimitsTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void tooManyChangesIs400AndLeavesNoRunAndNoSpecRows() throws Exception {
        long project = project();
        var reply = analyze(project, Map.of("baseSpec", paths(20), "headSpec", paths(0)));
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body().get("error").asText()).isEqualTo("INVALID_SPEC");
        assertThat(reply.body().get("message").asText()).contains("at most 5 changes");
        assertThat(count("analysis_runs", project)).isZero();
        assertThat(count("spec_versions", project)).isZero();
    }

    @Test
    void anInvalidHeadLeavesTheValidBaseUnstored() throws Exception {
        long project = project();
        var reply = analyze(project, Map.of("baseSpec", paths(2), "headSpec", "openapi: [not a spec"));
        assertThat(reply.status()).isEqualTo(400);
        assertThat(count("spec_versions", project)).isZero();
    }

    @Test
    void aSmallComparisonStillWorksAndStoresBoth() throws Exception {
        long project = project();
        var reply = analyze(project, Map.of("baseSpec", paths(3), "headSpec", paths(1)));
        assertThat(reply.status()).isEqualTo(201);
        assertThat(count("spec_versions", project)).isEqualTo(2);
        assertThat(count("detected_changes d join analysis_runs r on d.run_id = r.id", project)).isPositive();
    }

    static String paths(int n) {
        StringBuilder sb = new StringBuilder("openapi: 3.0.3\ninfo: {title: t, version: 1.0.0}\npaths:\n");
        if (n == 0) {
            sb.append("  {}\n");
        }
        for (int i = 0; i < n; i++) {
            sb.append("  /p").append(i).append(":\n    get:\n      responses:\n        '200': {description: ok}\n");
        }
        return sb.toString();
    }

    private long count(String from, long project) {
        String column = from.contains(" ") ? "r.project_id" : "project_id";
        return jdbc.queryForObject("select count(*) from " + from + " where " + column + " = ?", Long.class, project);
    }

    long project() throws Exception {
        var created = send("/api/v1/projects", Map.of("name", "limits-" + UUID.randomUUID()));
        return created.body().get("id").asLong();
    }

    record Reply(int status, JsonNode body) {
    }

    Reply analyze(long project, Map<String, Object> body) throws Exception {
        return send("/api/v1/projects/" + project + "/analyses", body);
    }

    private Reply send(String url, Map<String, ?> body) throws Exception {
        var response = mvc.perform(post(url).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body))).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsString()));
    }
}
