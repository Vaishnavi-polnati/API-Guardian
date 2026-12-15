package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.repository.ProjectRepository;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** A registry write holds the project row; child inserts of the same project must not wait for it. */
class RegistryLockTest extends IntegrationTest {

    private static final String SPEC = "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{}}";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ProjectRepository projects;
    @Autowired TransactionTemplate transaction;

    @Test
    @Timeout(120)
    void uploadsAndAnalysesAreNotBlockedByTheRegistryLock() throws Exception {
        long project = project();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(s -> {
                projects.lockById(project);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            Future<Integer> upload = pool.submit(() -> send("/specs", project, Map.of("content", SPEC)));
            Future<Integer> analysis = pool.submit(() -> send("/analyses", project,
                    Map.of("baseSpec", SPEC, "headSpec", SPEC)));
            assertThat(upload.get(15, TimeUnit.SECONDS)).isIn(200, 201); // 200 when the analysis stored the same content first
            assertThat(analysis.get(15, TimeUnit.SECONDS)).isEqualTo(201);

            release.countDown();
            holder.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(120)
    void aRegistryWriteGivesUpInsteadOfWaitingForever() throws Exception {
        long project = project();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(s -> {
                projects.lockById(project);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            Future<org.springframework.mock.web.MockHttpServletResponse> write = pool.submit(() -> mvc.perform(
                    post("/api/v1/projects/" + project + "/consumers").header("X-API-Key", ADMIN_KEY)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"late\"}"))
                    .andReturn().getResponse());
            var busy = write.get(30, TimeUnit.SECONDS);
            assertThat(busy.getStatus()).isEqualTo(429);
            assertThat(busy.getHeader("Retry-After")).isEqualTo("5");
            assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)).isLessThan(20);

            release.countDown();
            holder.get(20, TimeUnit.SECONDS);
            assertThat(send("/consumers", project, Map.of("name", "late"))).isEqualTo(201); // usable afterwards
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(120)
    void invalidRequestsAreRejectedWithoutTakingTheLock() throws Exception {
        long project = project();
        long cid = Long.parseLong(json.readTree(mvc.perform(post("/api/v1/projects/" + project + "/consumers")
                .header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"c\"}")).andReturn().getResponse().getContentAsString()).get("id").asText());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(s -> {
                projects.lockById(project);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

            // 400 comes back at once: the lock is held for the whole test, and waiting for it would be a 429
            Future<Integer> bad = pool.submit(() -> send("/consumers", project, Map.of("name", "a,b")));
            Future<Integer> badUsage = pool.submit(() -> mvc.perform(post("/api/v1/consumers/" + cid + "/usages")
                    .header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"method\":\"NOPE\",\"path\":\"/a\"}")).andReturn().getResponse().getStatus());
            assertThat(bad.get(3, TimeUnit.SECONDS)).isEqualTo(400);
            assertThat(badUsage.get(3, TimeUnit.SECONDS)).isEqualTo(400);

            release.countDown();
            holder.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private int send(String suffix, long project, Object body) throws Exception {
        return mvc.perform(post("/api/v1/projects/" + project + suffix).header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andReturn().getResponse().getStatus();
    }

    private long project() throws Exception {
        JsonNode created = json.readTree(mvc.perform(post("/api/v1/projects").header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", "lock-" + UUID.randomUUID()))))
                .andReturn().getResponse().getContentAsString());
        return created.get("id").asLong();
    }
}
