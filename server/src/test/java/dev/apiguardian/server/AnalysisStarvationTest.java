package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Small pool, few turns: many concurrent big analyses must not make a cheap request fail. */
@TestPropertySource(properties = {"spring.datasource.hikari.maximum-pool-size=3",
        "apiguardian.analysis.max-concurrent=2", "apiguardian.analysis.wait-seconds=1"})
class AnalysisStarvationTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void cheapRequestsSurviveConcurrentBigAnalyses() throws Exception {
        long project = project();
        String body = json.writeValueAsString(Map.of("baseSpec", AnalysisLimitsTest.paths(2500),
                "headSpec", AnalysisLimitsTest.paths(0)));
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<Integer>> analyses = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                analyses.add(pool.submit(() -> mvc.perform(post("/api/v1/projects/" + project + "/analyses")
                        .header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andReturn().getResponse().getStatus()));
            }
            for (int i = 0; i < 15; i++) { // while they run
                assertThat(mvc.perform(get("/api/v1/projects/" + project).header("X-API-Key", ADMIN_KEY))
                        .andReturn().getResponse().getStatus()).isEqualTo(200);
            }
            int done = 0;
            for (Future<Integer> analysis : analyses) {
                int status = analysis.get(120, TimeUnit.SECONDS);
                assertThat(status).isIn(201, 429); // done, or told to retry; never a 500
                done += status == 201 ? 1 : 0;
            }
            assertThat(done).isPositive();
            assertThat(mvc.perform(get("/api/v1/projects/" + project).header("X-API-Key", ADMIN_KEY))
                    .andReturn().getResponse().getStatus()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
    }

    /** The legitimate big case (the 600-endpoint probe has 3,600 changes) fits the default cap of 10,000. */
    @Test
    void aThousandsOfChangesAnalysisIsAccepted() throws Exception {
        long project = project();
        var response = mvc.perform(post("/api/v1/projects/" + project + "/analyses").header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("baseSpec", AnalysisLimitsTest.paths(3600),
                        "headSpec", AnalysisLimitsTest.paths(0))))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(json.readTree(response.getContentAsString()).get("changes").size()).isGreaterThanOrEqualTo(3600);
    }

    private long project() throws Exception {
        var response = mvc.perform(post("/api/v1/projects").header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"starve-" + UUID.randomUUID() + "\"}")).andReturn().getResponse();
        return json.readTree(response.getContentAsString()).get("id").asLong();
    }
}
