package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.server.FakeGitHub.Reply;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Timeout(value = 60, unit = TimeUnit.SECONDS)
class PostToGitHubTest extends GitHubIntegrationTest {

    private static final String V1 = "openapi: 3.0.0\ninfo: {title: t, version: '1'}\npaths: {}\n";
    private static final String V2 = "openapi: 3.0.0\ninfo: {title: t, version: '2'}\npaths: {}\n";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void commentIsCreatedThenTheSameCommentIsUpdated() throws Exception {
        long project = project("octo/api");
        FAKE.script("GET /repos/octo/api/issues/7/comments", Reply.json("[]"));
        FAKE.script("POST /repos/octo/api/issues/7/comments", Reply.of(201, "{\"id\":55}"));

        JsonNode first = analyze(project, body(7, true), 201);

        assertThat(first.get("warnings")).isEmpty();
        List<FakeGitHub.Request> created = FAKE.requests("POST", "/repos/octo/api/issues/7/comments");
        assertThat(created).hasSize(1);
        assertThat(created.get(0).headers().get("authorization")).isEqualTo("Bearer ghs_test");
        assertThat(json.readTree(created.get(0).body()).get("body").asText()).startsWith(MarkdownRenderer.MARKER);

        FAKE.script("GET /repos/octo/api/issues/7/comments", Reply.json("[{\"id\":55,\"body\":\""
                + MarkdownRenderer.MARKER + "\\nold\"}]"));
        FAKE.script("PATCH /repos/octo/api/issues/comments/55", Reply.json("{}"));
        analyze(project, body(7, true), 201);

        assertThat(FAKE.requests("PATCH", "/repos/octo/api/issues/comments/55")).hasSize(1);
        assertThat(FAKE.requests("POST", "/repos/octo/api/issues/7/comments")).hasSize(1);
    }

    @Test
    void postToGitHubFalseNeverCallsGitHub() throws Exception {
        analyze(project("octo/api"), body(7, false), 201);
        assertThat(FAKE.requests()).isEmpty();
    }

    @Test
    void gitHubFailureStillStoresTheRunAndWarnsOnlyInTheResponse() throws Exception {
        FAKE.script("GET /repos/octo/api/issues/8/comments", Reply.of(500, "{\"message\":\"LEAK\"}"));

        JsonNode posted = analyze(project("octo/api"), body(8, true), 201);

        assertThat(posted.get("warnings")).hasSize(1);
        assertThat(posted.get("warnings").get(0).asText())
                .isEqualTo("GitHub comment not posted: GitHub answered 500 for listing comments");
        var fetched = mvc.perform(get("/api/v1/analyses/" + posted.get("runId").asLong())
                .header("X-API-Key", ADMIN_KEY)).andReturn().getResponse();
        assertThat(json.readTree(fetched.getContentAsByteArray()).get("warnings")).isEmpty();
    }

    @Test
    void earlyProblemsAre400AndStoreNothing() throws Exception {
        long withRepo = project("octo/api");
        long noRepo = project(null);

        assertEarly(withRepo, body(null, true), "postToGitHub requires prNumber");
        assertEarly(noRepo, body(7, true), "postToGitHub requires the project to have a repoFullName");
        assertThat(FAKE.requests()).isEmpty();
    }

    long project(String repo) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "gh-" + UUID.randomUUID()));
        if (repo != null) {
            body.put("repoFullName", repo);
        }
        return send("/api/v1/projects", body).get("id").asLong();
    }

    void assertEarly(long project, Map<String, Object> body, String message) throws Exception {
        JsonNode error = analyze(project, body, 400);
        assertThat(error.get("error").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(error.get("message").asText()).isEqualTo(message);
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs where project_id = ?", Long.class, project))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from spec_versions where project_id = ?", Long.class, project))
                .isZero();
    }

    static Map<String, Object> body(Integer pr, boolean post) {
        Map<String, Object> body = new HashMap<>(Map.of("baseSpec", V1, "headSpec", V2, "postToGitHub", post));
        if (pr != null) {
            body.put("prNumber", pr);
        }
        return body;
    }

    JsonNode analyze(long project, Map<String, Object> body, int status) throws Exception {
        JsonNode reply = send("/api/v1/projects/" + project + "/analyses", body);
        assertThat(lastStatus).as("%s", reply).isEqualTo(status);
        return reply;
    }

    int lastStatus;

    JsonNode send(String url, Object body) throws Exception {
        MockHttpServletRequestBuilder request = post(url).header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        var response = mvc.perform(request).andReturn().getResponse();
        lastStatus = response.getStatus();
        return json.readTree(response.getContentAsByteArray());
    }
}
