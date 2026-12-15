package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.entity.ApiKey;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.repository.ApiKeyRepository;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.security.ApiKeys;
import dev.apiguardian.server.security.LimitFilter;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Every test creates its own keys straight in the database, so no test spends another's requests. */
@TestPropertySource(properties = "apiguardian.rate-limit.per-minute=5")
class RateLimitTest extends IntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ProjectRepository projects;
    @Autowired ApiKeyRepository keys;
    @Autowired FilterChainProxy chain;

    private record Key(long project, String key, ApiKey row) {
    }

    @Test
    void eachKeyHasItsOwnBucketAndGets429WithCorsAndRetryAfter() throws Exception {
        Key mine = newKey();
        Key other = newKey();
        for (int i = 0; i < 5; i++) {
            assertThat(status(mine)).isEqualTo(200);
        }
        MockHttpServletResponse limited = mvc.perform(get("/api/v1/projects/" + mine.project())
                .header("X-API-Key", mine.key()).header("Origin", ORIGIN)).andReturn().getResponse();
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotNull();
        assertThat(limited.getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
        assertThat(json.readTree(limited.getContentAsString()).get("error").asText()).isEqualTo("RATE_LIMITED");
        assertThat(status(other)).isEqualTo(200);
    }

    @Test
    void unknownKeysAndPublicEndpointsAreNeverLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            assertThat(status(new Key(1, "not-a-key", null))).isEqualTo(401);
            assertThat(mvc.perform(get("/health")).andReturn().getResponse().getStatus()).isEqualTo(200);
        }
    }

    @Test
    void revokedAndUnknownKeysLeaveNoBucketThroughTheRealChain() throws Exception {
        LimitFilter filter = chain.getFilterChains().stream().flatMap(c -> c.getFilters().stream())
                .filter(LimitFilter.class::isInstance).map(LimitFilter.class::cast).findFirst().orElseThrow();
        Key revoked = newKey();
        revoked.row().setRevoked(true);
        keys.save(revoked.row());
        int before = filter.buckets();
        for (int i = 0; i < 10; i++) {
            assertThat(status(revoked)).isEqualTo(401);
            assertThat(status(new Key(1, "random-" + i, null))).isEqualTo(401);
        }
        assertThat(filter.buckets()).isEqualTo(before);

        assertThat(status(newKey())).isEqualTo(200); // a valid key does get one
        assertThat(filter.buckets()).isEqualTo(before + 1);
    }

    private int status(Key key) throws Exception {
        return mvc.perform(get("/api/v1/projects/" + key.project()).header("X-API-Key", key.key()))
                .andReturn().getResponse().getStatus();
    }

    private Key newKey() {
        Project project = projects.save(new Project("rate-" + UUID.randomUUID()));
        String key = ApiKeys.generate();
        return new Key(project.getId(), key, keys.save(new ApiKey(project.getId(), ApiKeys.hash(key), "t")));
    }
}
