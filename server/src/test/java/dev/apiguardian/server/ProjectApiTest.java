package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.dto.ApiKeyResponse;
import dev.apiguardian.server.repository.ApiKeyRepository;
import dev.apiguardian.server.security.ApiKeys;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ProjectApiTest extends IntegrationTest {

    private static final String BASE = "/api/v1/projects";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ApiKeyRepository apiKeys;

    @Test
    void missingOrWrongKeyIs401() throws Exception {
        expectError(mvc.perform(get(BASE)), 401, "UNAUTHORIZED", BASE);
        expectError(call(get(BASE), "ag_wrong"), 401, "UNAUTHORIZED", BASE);
        expectError(call(get(BASE), ""), 401, "UNAUTHORIZED", BASE);
        expectError(mvc.perform(get("/nope")), 401, "UNAUTHORIZED", "/nope");
    }

    @Test
    void createReadUpdateDelete() throws Exception {
        String name = unique();
        JsonNode created = body(admin(post(BASE), Map.of("name", name)).andExpect(status().isCreated()));
        String url = BASE + "/" + created.get("id").asLong();
        assertThat(created.get("specPath").asText()).isEqualTo("openapi.yaml");
        assertThat(created.get("defaultBranch").asText()).isEqualTo("main");
        assertThat(created.get("failOn").asText()).isEqualTo("BREAKING");
        assertThat(created.get("repoFullName").isNull()).isTrue();
        assertThat(created.get("createdAt").asText()).endsWith("Z");

        call(get(url), ADMIN_KEY).andExpect(status().isOk()).andExpect(jsonPath("$.name").value(name));
        call(get(BASE), ADMIN_KEY).andExpect(status().isOk()).andExpect(jsonPath("$[*].name", hasItem(name)));

        admin(put(url), Map.of("name", name, "repoFullName", "octo/my.repo", "specPath", "api/spec.yml",
                "defaultBranch", "dev", "failOn", "RISKY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.repoFullName").value("octo/my.repo"))
                .andExpect(jsonPath("$.failOn").value("RISKY"))
                .andExpect(jsonPath("$.createdAt").value(created.get("createdAt").asText()));
        // full replace: omitted fields go back to their defaults
        admin(put(url), Map.of("name", name))
                .andExpect(jsonPath("$.specPath").value("openapi.yaml"))
                .andExpect(jsonPath("$.failOn").value("BREAKING"))
                .andExpect(jsonPath("$.repoFullName").isEmpty());

        call(delete(url), ADMIN_KEY).andExpect(status().isNoContent());
        expectError(call(get(url), ADMIN_KEY), 404, "PROJECT_NOT_FOUND", url);
    }

    @Test
    void missingProjectIs404ForAdmin() throws Exception {
        String url = BASE + "/999999";
        expectError(call(get(url), ADMIN_KEY), 404, "PROJECT_NOT_FOUND", url);
        expectError(admin(put(url), Map.of("name", unique())), 404, "PROJECT_NOT_FOUND", url);
        expectError(call(delete(url), ADMIN_KEY), 404, "PROJECT_NOT_FOUND", url);
        expectError(call(post(url + "/api-keys"), ADMIN_KEY), 404, "PROJECT_NOT_FOUND", url + "/api-keys");
        expectError(call(delete(url + "/api-keys/1"), ADMIN_KEY), 404, "PROJECT_NOT_FOUND", url + "/api-keys/1");
    }

    @Test
    void duplicateNameIs409() throws Exception {
        String name = unique();
        String other = unique();
        admin(post(BASE), Map.of("name", name)).andExpect(status().isCreated());
        expectError(admin(post(BASE), Map.of("name", name)), 409, "CONFLICT", BASE);

        long id = project(other);
        expectError(admin(put(BASE + "/" + id), Map.of("name", name)), 409, "CONFLICT", BASE + "/" + id);
    }

    @Test
    void invalidInputIs400() throws Exception {
        for (Map<String, Object> bad : java.util.List.<Map<String, Object>>of(
                Map.of(),
                Map.of("name", "  "),
                Map.of("name", "a".repeat(121)),
                Map.of("name", "a\u0000b"),
                Map.of("name", unique(), "repoFullName", "no-slash"),
                Map.of("name", unique(), "repoFullName", "./repo"),
                Map.of("name", unique(), "repoFullName", "../repo"),
                Map.of("name", unique(), "repoFullName", "owner/."),
                Map.of("name", unique(), "repoFullName", "owner/.."),
                Map.of("name", unique(), "repoFullName", "o/" + "r".repeat(199)),
                Map.of("name", unique(), "specPath", "p".repeat(301)),
                Map.of("name", unique(), "specPath", "a\u0000"),
                Map.of("name", unique(), "defaultBranch", " "),
                Map.of("name", unique(), "defaultBranch", "b".repeat(101)),
                Map.of("name", unique(), "failOn", "SOMETIMES"),
                Map.of("name", unique(), "failOn", 1))) {
            expectError(admin(post(BASE), bad), 400, "VALIDATION_ERROR", BASE);
        }
        expectError(call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{\"name\":"), ADMIN_KEY),
                400, "VALIDATION_ERROR", BASE);
        expectError(call(get(BASE + "/abc"), ADMIN_KEY), 400, "VALIDATION_ERROR", BASE + "/abc");
    }

    @Test
    void wrongRouteMethodOrMediaType() throws Exception {
        expectError(call(get("/api/v1/nope"), ADMIN_KEY), 404, "NOT_FOUND", "/api/v1/nope");
        expectError(call(patch(BASE), ADMIN_KEY), 405, "VALIDATION_ERROR", BASE);
        expectError(call(post(BASE).contentType(MediaType.TEXT_PLAIN).content("x"), ADMIN_KEY),
                415, "VALIDATION_ERROR", BASE);
    }

    @Test
    void keyIsShownOnceAndOnlyItsHashIsStored() throws Exception {
        long id = project(unique());
        JsonNode created = body(admin(post(BASE + "/" + id + "/api-keys"), Map.of("label", "ci"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", startsWith("no-cache, no-store")))
                .andExpect(jsonPath("$.label").value("ci"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty()));
        String key = created.get("key").asText();

        assertThat(key).matches("ag_[A-Za-z0-9_-]{43}");
        var stored = apiKeys.findById(created.get("id").asLong()).orElseThrow();
        assertThat(stored.getKeyHash()).isEqualTo(ApiKeys.hash(key)).matches("[0-9a-f]{64}");
        assertThat(stored.getProjectId()).isEqualTo(id);

        // body is optional
        call(post(BASE + "/" + id + "/api-keys"), ADMIN_KEY)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").isEmpty());
        for (String bad : new String[] {"l".repeat(101), "a\u0000"}) {
            expectError(admin(post(BASE + "/" + id + "/api-keys"), Map.of("label", bad)),
                    400, "VALIDATION_ERROR", BASE + "/" + id + "/api-keys");
        }
    }

    @Test
    void dotsAreFineInsideARepoSegment() throws Exception {
        admin(post(BASE), Map.of("name", unique(), "repoFullName", ".github/..."))
                .andExpect(status().isCreated());
    }

    @Test
    void keyResponseDoesNotPrintTheKey() {
        assertThat(new ApiKeyResponse(1L, "ag_raw-secret", "ci", Instant.now()).toString())
                .doesNotContain("ag_raw-secret")
                .contains("label=ci");
    }

    @Test
    void projectKeySeesOnlyItsOwnProject() throws Exception {
        long own = project(unique());
        long other = project(unique());
        String key = newKey(own).get("key").asText();

        call(get(BASE + "/" + own), key).andExpect(status().isOk());
        for (String url : new String[] {BASE + "/" + other, BASE + "/999999"}) {
            expectError(call(get(url), key), 403, "FORBIDDEN", url);
        }
        expectError(call(get(BASE), key), 403, "FORBIDDEN", BASE);
        expectError(call(post(BASE).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"), key),
                403, "FORBIDDEN", BASE);
        for (String url : new String[] {BASE + "/" + own, BASE + "/999999"}) {
            expectError(call(put(url).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"), key),
                    403, "FORBIDDEN", url);
            expectError(call(delete(url), key), 403, "FORBIDDEN", url);
            expectError(call(post(url + "/api-keys"), key), 403, "FORBIDDEN", url + "/api-keys");
            expectError(call(delete(url + "/api-keys/1"), key), 403, "FORBIDDEN", url + "/api-keys/1");
        }
    }

    @Test
    void revokedKeyIs401() throws Exception {
        long id = project(unique());
        long otherId = project(unique());
        JsonNode created = newKey(id);
        String keyId = created.get("id").asText();
        String key = created.get("key").asText();

        String wrong = BASE + "/" + otherId + "/api-keys/" + keyId;
        expectError(call(delete(wrong), ADMIN_KEY), 404, "NOT_FOUND", wrong);
        call(get(BASE + "/" + id), key).andExpect(status().isOk());

        call(delete(BASE + "/" + id + "/api-keys/" + keyId), ADMIN_KEY).andExpect(status().isNoContent());
        expectError(call(get(BASE + "/" + id), key), 401, "UNAUTHORIZED", BASE + "/" + id);
    }

    @Test
    void deletingAProjectDeletesItsKeys() throws Exception {
        long id = project(unique());
        JsonNode created = newKey(id);

        call(delete(BASE + "/" + id), ADMIN_KEY).andExpect(status().isNoContent());

        assertThat(apiKeys.findById(created.get("id").asLong())).isEmpty();
        expectError(call(get(BASE + "/" + id), created.get("key").asText()), 401, "UNAUTHORIZED", BASE + "/" + id);
    }

    @Test
    void corsAllowsOnlyTheDashboard() throws Exception {
        preflight("http://localhost:5173")
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Headers", "X-API-Key, Content-Type"));
        expectError(preflight("http://evil.example")
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin")), 403, "FORBIDDEN", BASE);
        expectError(call(get(BASE).header("Origin", "http://evil.example"), ADMIN_KEY), 403, "FORBIDDEN", BASE);
        call(get(BASE).header("Origin", "http://localhost:5173"), ADMIN_KEY)
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    @Test
    void healthStaysPublicWithABadKey() throws Exception {
        call(get("/health"), "ag_wrong").andExpect(status().isOk());
    }

    @Test
    void adminKeyMustBeLongEnoughAndBlankMeansNoAdmin() {
        assertThatThrownBy(() -> new ApiKeys("fifteen-chars-x"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("fifteen-chars-x");
        assertThat(new ApiKeys("sixteen-chars-xx").isAdmin("sixteen-chars-xx")).isTrue();
        assertThat(new ApiKeys("").isAdmin("")).isFalse();
        assertThat(new ApiKeys("   ").isAdmin("   ")).isFalse();
    }

    private ResultActions preflight(String origin) throws Exception {
        return mvc.perform(options(BASE)
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "PUT")
                .header("Access-Control-Request-Headers", "X-API-Key, Content-Type"));
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String key) throws Exception {
        return mvc.perform(request.header("X-API-Key", key));
    }

    private ResultActions admin(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return call(request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)),
                ADMIN_KEY);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private long project(String name) throws Exception {
        return body(admin(post(BASE), Map.of("name", name)).andExpect(status().isCreated())).get("id").asLong();
    }

    private JsonNode newKey(long projectId) throws Exception {
        return body(call(post(BASE + "/" + projectId + "/api-keys"), ADMIN_KEY).andExpect(status().isCreated()));
    }

    private static void expectError(ResultActions result, int code, String error, String path) throws Exception {
        result.andExpect(status().is(code))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(code))
                .andExpect(jsonPath("$.error").value(error))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.path").value(path));
    }

    private static String unique() {
        return "api-" + UUID.randomUUID();
    }
}
