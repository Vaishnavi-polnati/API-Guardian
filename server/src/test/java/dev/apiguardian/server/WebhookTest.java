package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.server.FakeGitHub.Reply;
import dev.apiguardian.server.github.WebhookService;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@Timeout(value = 90, unit = TimeUnit.SECONDS)
@ExtendWith(OutputCaptureExtension.class)
class WebhookTest extends GitHubIntegrationTest {

    static final String BASE_SHA = "b".repeat(40);
    static final String HEAD_SHA = "c".repeat(40);
    static final AtomicInteger REPOS = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    // each test has its own repo: projects of other tests stay in the shared database
    String repo = "wh/r" + REPOS.incrementAndGet();

    static String spec(String operationId, int... paths) {
        StringBuilder sb = new StringBuilder("openapi: 3.0.0\ninfo: {title: t, version: '1'}\npaths:\n");
        if (paths.length == 0) {
            sb.append("  {}\n");
        }
        for (int p : paths) {
            sb.append("  /p").append(p).append(":\n    get:\n      operationId: ").append(operationId)
                    .append(p).append("\n      responses:\n        '200': {description: ok}\n");
        }
        return sb.toString();
    }

    static int[] range(int n) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = i;
        }
        return out;
    }

    long project(String repoName, String specPath) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", "wh-" + UUID.randomUUID(), "specPath", specPath));
        body.put("repoFullName", repoName);
        var response = mvc.perform(post("/api/v1/projects").header("X-API-Key", ADMIN_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);
        return json.readTree(response.getContentAsByteArray()).get("id").asLong();
    }

    /** Scripts the PR file list and the spec at the base and head commits (both are read from the base repo). */
    void github(String repoName, List<String> files, String base, String head) throws Exception {
        // an entry is "name", "name|status" or "name|status|previous"
        List<Map<String, Object>> list = files.stream().map(f -> {
            String[] part = f.split("\\|");
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("filename", part[0]);
            entry.put("status", part.length > 1 ? part[1] : "modified");
            if (part.length > 2) {
                entry.put("previous_filename", part[2]);
            }
            return entry;
        }).toList();
        FAKE.script("GET /repos/" + repoName + "/pulls/5/files", Reply.json(json.writeValueAsString(list)));
        FAKE.handle("GET /repos/" + repoName + "/contents/openapi.yaml", r -> {
            String content = r.query().contains(BASE_SHA) ? base : r.query().contains(HEAD_SHA) ? head : null;
            return content == null ? Reply.of(404, "{}") : Reply.of(200, content);
        });
    }

    String payload(String repoName, String headRepo, String action) throws Exception {
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("sha", HEAD_SHA);
        head.put("ref", "feature");
        if (headRepo != null) { // a fork; null stands for a deleted one
            head.put("repo", Map.of("full_name", headRepo));
        }
        Map<String, Object> pr = Map.of("base", Map.of("sha", BASE_SHA), "head", head);
        return json.writeValueAsString(Map.of("action", action, "number", 5, "pull_request", pr,
                "repository", Map.of("full_name", repoName), "installation", Map.of("id", 777)));
    }

    static String sign(String body) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + java.util.HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    MockHttpServletResponse deliver(String body, String signature, String event) throws Exception {
        MockHttpServletRequestBuilder request = post("/webhooks/github").contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            request.header("X-Hub-Signature-256", signature);
        }
        if (event != null) {
            request.header("X-GitHub-Event", event);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    MockHttpServletResponse deliver(String body) throws Exception {
        return deliver(body, sign(body), "pull_request");
    }

    String status(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsByteArray()).path("status").asText();
    }

    static void await(BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("condition not reached in 30 s");
            }
            Thread.sleep(25);
        }
    }

    void awaitCheck(String repoName, int count) throws Exception {
        await(() -> FAKE.requests("POST", "/repos/" + repoName + "/check-runs").size() >= count);
    }

    JsonNode lastCheck(String repoName) throws Exception {
        List<FakeGitHub.Request> checks = FAKE.requests("POST", "/repos/" + repoName + "/check-runs");
        return json.readTree(checks.get(checks.size() - 1).body());
    }

    /** Before a negative assertion: every accepted job has finished, so nothing is still in flight. */
    @Autowired WebhookService webhooks;

    void quiet() throws Exception {
        assertThat(webhooks.awaitIdle(java.time.Duration.ofSeconds(30))).isTrue();
    }

    @org.junit.jupiter.api.AfterEach
    void drain() throws Exception {
        quiet();
    }

    @Test
    void validDeliveryIsQueuedAndTheJobChecksAndComments() throws Exception {
        project(repo, "openapi.yaml");
        github(repo, List.of("README.md", "openapi.yaml"), spec("o", 1), spec("o", 1, 2));
        FAKE.script("GET /repos/" + repo + "/issues/5/comments", Reply.json("[]"));
        FAKE.script("POST /repos/" + repo + "/issues/5/comments", Reply.of(201, "{\"id\":9}"));
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));

        MockHttpServletResponse response = deliver(payload(repo, repo, "opened"));

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat(json.readTree(response.getContentAsByteArray()).get("projects").asInt()).isEqualTo(1);
        await(() -> !FAKE.requests("POST", "/repos/" + repo + "/issues/5/comments").isEmpty());
        awaitCheck(repo, 1);
        assertThat(FAKE.requests("GET", "/repos/" + repo + "/contents/")).hasSize(2);
        JsonNode check = lastCheck(repo);
        assertThat(check.get("name").asText()).isEqualTo("API Guardian");
        assertThat(check.get("head_sha").asText()).isEqualTo(HEAD_SHA);
        assertThat(check.get("status").asText()).isEqualTo("completed");
        assertThat(check.get("conclusion").asText()).isEqualTo("success");
        assertThat(check.get("output").get("title").asText()).isEqualTo("0 breaking, 0 risky, 1 safe");
        assertThat(check.get("output").get("summary").asText()).startsWith(MarkdownRenderer.MARKER);
        assertThat(check.get("output").get("annotations")).isEmpty();
        assertThat(FAKE.requests("POST", "/repos/" + repo + "/check-runs").get(0).headers().get("authorization"))
                .isEqualTo("Bearer ghs_test");
    }

    @Test
    void badSignaturesAre401AndNothingReachesGitHub() throws Exception {
        project(repo, "openapi.yaml");
        String body = payload(repo, repo, "opened");
        String good = sign(body);
        String upper = "sha256=" + good.substring(7).toUpperCase();
        String[] bad = {null, "", "sha256=", good.replace("sha256=", "sha1="), good.substring(7),
                good.substring(0, good.length() - 2), good + "00", "sha256=" + "z".repeat(64),
                good.substring(0, 20) + (good.charAt(20) == 'a' ? 'b' : 'a') + good.substring(21)};
        for (String header : bad) {
            MockHttpServletResponse response = deliver(body, header, "pull_request");
            assertThat(response.getStatus()).as("header %s", header).isEqualTo(401);
            assertThat(json.readTree(response.getContentAsByteArray()).get("error").asText()).isEqualTo("UNAUTHORIZED");
        }
        assertThat(deliver("not json", sign("other"), "pull_request").getStatus()).isEqualTo(401);
        assertThat(deliver(body, upper, "ping").getStatus()).isEqualTo(200); // hex case does not matter
        quiet();
        assertThat(FAKE.requests()).isEmpty();
    }

    @Test
    void pingAndOtherEventsAndActionsAreAnswered() throws Exception {
        project(repo, "openapi.yaml");
        assertThat(status(deliver("{}", sign("{}"), "ping"))).isEqualTo("pong");
        assertThat(status(deliver("{}", sign("{}"), "push"))).isEqualTo("ignored");
        assertThat(status(deliver(payload(repo, repo, "closed")))).isEqualTo("ignored");
        assertThat(deliver("{not json", sign("{not json"), "pull_request").getStatus()).isEqualTo(400);
        String badSha = payload(repo, repo, "opened").replace(BASE_SHA, "zz");
        assertThat(deliver(badSha).getStatus()).isEqualTo(400);
        String badRepo = payload(repo, repo, "opened").replace("\"full_name\":\"" + repo + "\"}", "\"full_name\":\"../x\"}");
        assertThat(deliver(badRepo).getStatus()).isEqualTo(400);
        // integral numbers only
        assertThat(deliver(payload(repo, repo, "opened").replace("\"number\":5", "\"number\":5.7")).getStatus())
                .isEqualTo(400);
        assertThat(deliver(payload(repo, repo, "opened").replace("\"id\":777", "\"id\":7.5")).getStatus())
                .isEqualTo(400);
        quiet();
        assertThat(FAKE.requests()).isEmpty();
    }

    @Test
    void unknownRepoIsIgnoredAndRepoMatchIgnoresCase() throws Exception {
        assertThat(status(deliver(payload("wh/nobody", "wh/nobody", "opened")))).isEqualTo("ignored");
        quiet();
        assertThat(FAKE.requests()).isEmpty();

        project(repo.toUpperCase(), "openapi.yaml");
        github(repo, List.of("openapi.yaml"), spec("o", 1), spec("o", 1));
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        assertThat(deliver(payload(repo, repo, "synchronize")).getStatus()).isEqualTo(202);
        awaitCheck(repo, 1);
    }

    @Test
    void specNotTouchedIsASuccessCheckWithoutAnalysisOrComment() throws Exception {
        project(repo, "openapi.yaml");
        github(repo, List.of("README.md", "docs/openapi.yaml.bak"), spec("o", 1), spec("o", 2));
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));

        assertThat(deliver(payload(repo, repo, "opened")).getStatus()).isEqualTo(202);
        awaitCheck(repo, 1);
        quiet();

        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("success");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("openapi.yaml not changed in this pull request");
        assertThat(FAKE.requests()).extracting(FakeGitHub.Request::path)
                .containsOnly("/repos/" + repo + "/pulls/5/files", "/repos/" + repo + "/check-runs");
    }

    @Test
    void anUnlistableFileListIsAFailureCheck() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("GET /repos/" + repo + "/pulls/5/files", Reply.of(500, "LEAK"));
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));

        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);

        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("Could not list the changed files; push a new commit");
        assertThat(lastCheck(repo).toString()).doesNotContain("LEAK").doesNotContain("500");
    }

    @Test
    void missingBaseAndRemovedSpecAreNeutralWithoutComment() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        github(repo, List.of("openapi.yaml|added"), null, spec("o", 1));
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("neutral");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("No spec at openapi.yaml on the base branch, nothing to compare");

        github(repo, List.of("openapi.yaml|removed"), spec("o", 1), null);
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 2);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("neutral");
        assertThat(lastCheck(repo).get("output").get("title").asText()).isEqualTo("openapi.yaml was removed in this pull request");
        quiet();
        assertThat(FAKE.requests("POST", "/repos/" + repo + "/issues")).isEmpty();
    }

    @Test
    void renamesAreNeutralButAnUnexplainedMissingFileFailsClosed() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        github(repo, List.of("openapi.yaml|renamed|old.yaml"), null, spec("o", 1)); // renamed onto the path
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("neutral");

        github(repo, List.of("new.yaml|renamed|openapi.yaml"), spec("o", 1), null); // renamed away
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 2);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("neutral");
        assertThat(lastCheck(repo).get("output").get("title").asText()).isEqualTo("openapi.yaml was removed in this pull request");

        github(repo, List.of("openapi.yaml|modified"), spec("o", 1), null); // 404 that nothing explains
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 3);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("Could not read openapi.yaml at the head commit; push a new commit");

        github(repo, List.of("openapi.yaml|modified"), null, spec("o", 1));
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 4);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("Could not read openapi.yaml at the base commit; push a new commit");
        quiet();
        assertThat(FAKE.requests("POST", "/repos/" + repo + "/issues")).isEmpty();
    }

    @Test
    void aFullyListedThirtyPagesWithoutTheSpecDecidesByContent() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        StringBuilder page = new StringBuilder("[");
        for (int i = 0; i < 100; i++) {
            page.append(i == 0 ? "" : ",").append("{\"filename\":\"f").append(i).append("\",\"status\":\"modified\"}");
        }
        FAKE.script("GET /repos/" + repo + "/pulls/5/files", Reply.json(page.append("]").toString()));
        FAKE.handle("GET /repos/" + repo + "/contents/openapi.yaml", r -> Reply.of(200, spec("o", 1)));
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        assertThat(FAKE.requests("GET", "/repos/" + repo + "/pulls/5/files")).hasSize(30);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("success"); // identical text
        assertThat(lastCheck(repo).get("output").get("title").asText()).isEqualTo("openapi.yaml not changed in this pull request");

        FAKE.handle("GET /repos/" + repo + "/contents/openapi.yaml",
                r -> Reply.of(200, r.query().contains(BASE_SHA) ? spec("o", 1, 2) : spec("o", 1)));
        deliver(payload(repo, repo, "synchronize"));
        awaitCheck(repo, 2);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure"); // a path was removed: analysed

        FAKE.handle("GET /repos/" + repo + "/contents/openapi.yaml", r -> Reply.of(404, "{}"));
        deliver(payload(repo, repo, "synchronize"));
        awaitCheck(repo, 3);
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("Could not read openapi.yaml at the base commit; push a new commit");
    }

    @Test
    void invalidOrUnreadableSpecFailsClosedWithAMessage() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        github(repo, List.of("openapi.yaml"), spec("o", 1), "this: is: not: valid: [");
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        JsonNode check = lastCheck(repo);
        assertThat(check.get("conclusion").asText()).isEqualTo("failure");
        assertThat(check.get("output").get("title").asText()).isEqualTo("API Guardian could not analyse this pull request");
        assertThat(check.get("output").get("summary").asText()).isNotBlank();

        FAKE.script("GET /repos/" + repo + "/contents/openapi.yaml", Reply.of(500, "LEAK"));
        FAKE.handle("GET /repos/" + repo + "/contents/openapi.yaml", r -> Reply.of(500, "LEAK"));
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 2);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure");
        assertThat(lastCheck(repo).get("output").get("summary").asText()).isEqualTo("GitHub answered 500 for reading file");
        assertThat(FAKE.requests("POST", "/repos/" + repo + "/issues")).isEmpty();
    }

    @Test
    void breakingChangesFailAndAnnotationsAreBreakingFirstAndCapped() throws Exception {
        project(repo, "openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        FAKE.script("GET /repos/" + repo + "/issues/5/comments", Reply.json("[]"));
        FAKE.script("POST /repos/" + repo + "/issues/5/comments", Reply.of(201, "{\"id\":9}"));
                github(repo, List.of("openapi.yaml"), spec("a", 1, 2), spec("b", 1)); // /p1 risky comes before /p2 breaking
        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        JsonNode check = lastCheck(repo);
        assertThat(check.get("conclusion").asText()).isEqualTo("failure");
        JsonNode notes = check.get("output").get("annotations");
        assertThat(notes.get(0).get("annotation_level").asText()).isEqualTo("failure");
        assertThat(notes.get(notes.size() - 1).get("annotation_level").asText()).isEqualTo("warning");
        assertThat(notes.get(0).get("path").asText()).isEqualTo("openapi.yaml");
        assertThat(notes.get(0).get("start_line").asInt()).isEqualTo(1);
        assertThat(notes.get(0).get("end_line").asInt()).isEqualTo(1);

        github(repo, List.of("openapi.yaml"), spec("a", range(60)), spec("a"));
        deliver(payload(repo, repo, "synchronize"));
        awaitCheck(repo, 2);
        JsonNode many = lastCheck(repo).get("output").get("annotations");
        assertThat(many).hasSize(50);
        assertThat(many).allSatisfy(n -> assertThat(n.get("annotation_level").asText()).isEqualTo("failure"));
        assertThat(lastCheck(repo).get("output").get("title").asText()).startsWith("60 breaking");
    }

    @Test
    void forkAndDeletedForkPullRequestsReadBothSpecsFromTheBaseRepo() throws Exception {
        project(repo, "openapi.yaml");
        String fork = "forker/" + repo.substring(3);
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        github(repo, List.of("openapi.yaml"), spec("o", 1), spec("o", 1));
        deliver(payload(repo, fork, "opened"));
        awaitCheck(repo, 1);
        deliver(payload(repo, null, "synchronize"));
        awaitCheck(repo, 2);
        quiet();
        assertThat(FAKE.requests("GET", "/repos/" + repo + "/contents/openapi.yaml")).hasSize(4);
        assertThat(FAKE.requests().stream().filter(r -> r.path().contains("forker"))).isEmpty();
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("success");
    }

    @Test
    void twoProjectsOnOneRepoGetOneFailingCheckAndNoAnalysis() throws Exception {
        project(repo, "openapi.yaml");
        project(repo, "other.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));

        deliver(payload(repo, repo, "opened"));
        awaitCheck(repo, 1);
        quiet();

        assertThat(FAKE.requests()).hasSize(1);
        JsonNode check = lastCheck(repo);
        assertThat(check.get("name").asText()).isEqualTo("API Guardian");
        assertThat(check.get("head_sha").asText()).isEqualTo(HEAD_SHA);
        assertThat(check.get("conclusion").asText()).isEqualTo("failure");
        assertThat(check.get("output").get("summary").asText()).isEqualTo("More than one API Guardian project is"
                + " configured for " + repo + "; only one project per repository is supported");
    }

    @Test
    void aRedeliveryUpdatesTheSameComment() throws Exception {
        project(repo, "openapi.yaml");
        github(repo, List.of("openapi.yaml"), spec("o", 1), spec("o", 1, 2));
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        List<String> comments = new java.util.concurrent.CopyOnWriteArrayList<>();
        FAKE.handle("GET /repos/" + repo + "/issues/5/comments", r -> Reply.json(commentsJson(comments)));
        FAKE.handle("POST /repos/" + repo + "/issues/5/comments", r -> {
            comments.add(r.body());
            return Reply.of(201, "{\"id\":1}");
        });
        FAKE.handle("PATCH /repos/" + repo + "/issues/comments/1", r -> Reply.json("{}"));

        deliver(payload(repo, repo, "opened"));
        quiet();
        deliver(payload(repo, repo, "synchronize"));
        quiet();

        assertThat(FAKE.requests("POST", "/repos/" + repo + "/issues/5/comments")).hasSize(1);
        assertThat(FAKE.requests("PATCH", "/repos/" + repo + "/issues/comments/1")).hasSize(1);
    }

    String commentsJson(List<String> created) {
        try {
            return created.isEmpty() ? "[]" : "[{\"id\":1,\"body\":" + json.writeValueAsString(MarkdownRenderer.MARKER + "\nx") + "}]";
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aFullQueueIs503WithRetryAfterEndToEnd() throws Exception {
        project(repo, "openapi.yaml");
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        FAKE.handle("GET /repos/" + repo + "/pulls/5/files", r -> {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Reply.json("[]");
        });
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        try {
            MockHttpServletResponse last = null;
            for (int i = 0; i < 8; i++) { // 2 threads running + 5 queued = 7 accepted
                last = deliver(payload(repo, repo, "synchronize"));
                if (i < 7) {
                    assertThat(last.getStatus()).as("delivery %d", i).isEqualTo(202);
                }
            }
            assertThat(last.getStatus()).isEqualTo(503);
            assertThat(last.getHeader("Retry-After")).isEqualTo("30");
        } finally {
            release.countDown();
        }
    }

    @Test
    void invalidSpecPathProjectGetsAFailureCheck() throws Exception {
        project(repo, "a/../openapi.yaml");
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(201, "{}"));
        assertThat(deliver(payload(repo, repo, "opened")).getStatus()).isEqualTo(202);
        awaitCheck(repo, 1);
        quiet();
        assertThat(FAKE.requests()).hasSize(1);
        assertThat(lastCheck(repo).get("conclusion").asText()).isEqualTo("failure");
        assertThat(lastCheck(repo).get("output").get("title").asText())
                .isEqualTo("project misconfigured: specPath is not a valid file path");
    }

    @Test
    void oversizeBodyIs413() throws Exception {
        byte[] big = new byte[1024 * 1024 + 1];
        var response = mvc.perform(post("/webhooks/github").content(big).header("X-GitHub-Event", "pull_request")
                .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(413);
        // exactly the cap is read and then rejected by the signature, not by size
        var atCap = mvc.perform(post("/webhooks/github").content(new byte[1024 * 1024])
                .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))).andReturn().getResponse();
        assertThat(atCap.getStatus()).isEqualTo(401);
    }

    @Test
    void neighbouringPathsAreNotPublic() throws Exception {
        assertThat(mvc.perform(post("/webhooks/github/x")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(get("/webhooks/github/x")).andReturn().getResponse().getStatus()).isEqualTo(401);
        try { // the firewall may refuse the dot segments outright; either way nothing is served
            assertThat(mvc.perform(get("/webhooks/github/../api/v1/projects")).andReturn().getResponse().getStatus())
                    .isIn(400, 401, 404);
        } catch (Exception rejected) {
            assertThat(rejected.getClass().getSimpleName()).contains("Reject");
        }
    }

    @Test
    void anonymousCallersStillCannotReachTheApi(CapturedOutput output) throws Exception {
        assertThat(mvc.perform(get("/api/v1/projects")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(post("/api/v1/projects").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void logsNeverHoldThePayloadSignatureOrSecret(CapturedOutput output) throws Exception {
        project(repo, "openapi.yaml");
        String marker = "LEAKMARKER" + UUID.randomUUID();
        FAKE.script("POST /repos/" + repo + "/check-runs", Reply.of(403, marker));
        github(repo, List.of("openapi.yaml"), spec("o", 1), spec("o", 1, 2));
        String body = payload(repo, repo, "opened").replace("feature", marker);
        deliver(body, "sha256=" + "1".repeat(64), "pull_request");
        deliver(body);
        awaitCheck(repo, 1);
        quiet();
        assertThat(output.getAll()).doesNotContain(marker).doesNotContain(WEBHOOK_SECRET)
                .doesNotContain(sign(body)).doesNotContain("ghs_test");
        assertThat(output.getAll()).contains("status 403"); // the failure itself is logged, without the body
    }
}
