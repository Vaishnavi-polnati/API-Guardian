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

@TestPropertySource(properties = {"apiguardian.github.app-id=", "apiguardian.github.private-key=",
        "apiguardian.github.token="})
@org.junit.jupiter.api.Timeout(value = 60, unit = java.util.concurrent.TimeUnit.SECONDS)
class PostToGitHubUnconfiguredTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void postToGitHubIs400WhenGitHubIsNotConfiguredAndNothingIsStored() throws Exception {
        long project = send("/api/v1/projects", Map.of("name", "gh-" + UUID.randomUUID(), "repoFullName", "octo/api"))
                .get("id").asLong();
        JsonNode error = send("/api/v1/projects/" + project + "/analyses", Map.of("baseSpec",
                "openapi: 3.0.0\ninfo: {title: t, version: '1'}\npaths: {}\n", "headSpec",
                "openapi: 3.0.0\ninfo: {title: t, version: '2'}\npaths: {}\n", "prNumber", 3, "postToGitHub", true));

        assertThat(lastStatus).isEqualTo(400);
        assertThat(error.get("message").asText()).isEqualTo("GitHub is not configured on this server");
        assertThat(jdbc.queryForObject("select count(*) from analysis_runs where project_id = ?", Long.class, project))
                .isZero();
    }

    private int lastStatus;

    private JsonNode send(String url, Object body) throws Exception {
        var response = mvc.perform(post(url).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body))).andReturn().getResponse();
        lastStatus = response.getStatus();
        return json.readTree(response.getContentAsByteArray());
    }
}
