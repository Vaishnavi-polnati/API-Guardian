package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.server.dto.SpecRequest;
import dev.apiguardian.server.dto.ValidateRequest;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.SpecVersionRepository;
import dev.apiguardian.server.service.SpecVersionService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class SpecApiTest extends IntegrationTest {

    private static final String BASE = "/api/v1/projects";
    private static final String VALIDATE = "/api/v1/validate";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SpecVersionRepository specs;
    @Autowired SpecVersionService service;

    private record Reply(int status, JsonNode body) {
    }

    @Test
    void newContentIs201AndTheSameContentAgainIs200() throws Exception {
        long project = project();
        String content = spec("1.2.3");

        Reply first = send(post(specsUrl(project)), ADMIN_KEY,
                Map.of("content", content, "branch", "main", "sha", "abc123"));
        Reply again = send(post(specsUrl(project)), ADMIN_KEY, Map.of("content", content, "branch", "other"));

        assertThat(first.status()).isEqualTo(201);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().get("id")).isEqualTo(first.body().get("id"));
        assertThat(again.body().get("branch").asText()).isEqualTo("main");
        assertThat(first.body().get("versionLabel").asText()).isEqualTo("1.2.3");
        assertThat(first.body().get("gitSha").asText()).isEqualTo("abc123");
        assertThat(first.body().get("specHash").asText()).matches("[0-9a-f]{64}");
        assertThat(first.body().get("createdAt").asText()).endsWith("Z");
        assertThat(first.body().get("warnings").isArray()).isTrue();
        assertThat(first.body().has("content")).isFalse();
    }

    @Test
    void sameContentInTwoProjectsIsTwoRows() throws Exception {
        String content = spec("1");
        Reply one = store(project(), content);
        Reply two = store(project(), content);

        assertThat(two.status()).isEqualTo(201);
        assertThat(two.body().get("id")).isNotEqualTo(one.body().get("id"));
    }

    @Test
    void historyIsNewestFirstWithoutContentAndOneSpecHasIt() throws Exception {
        long project = project();
        long first = store(project, spec("1")).body().get("id").asLong();
        long second = store(project, spec("2")).body().get("id").asLong();

        Reply list = send(get(specsUrl(project)), ADMIN_KEY, null);
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body()).extracting(row -> row.get("id").asLong()).containsExactly(second, first);
        assertThat(list.body().get(0).has("content")).isFalse();
        assertThat(list.body().get(0).get("versionLabel").asText()).isEqualTo("2");
        assertThat(list.body().get(0).get("branch").isNull()).isTrue();

        Reply one = send(get(specsUrl(project) + "/" + first), ADMIN_KEY, null);
        assertThat(one.status()).isEqualTo(200);
        assertThat(one.body().get("content").asText()).isEqualTo(spec("1"));
        assertThat(one.body().get("versionLabel").asText()).isEqualTo("1");
        assertThat(one.body().get("specHash").asText()).hasSize(64);
    }

    @Test
    void specOfAnotherProjectIs404() throws Exception {
        long project = project();
        long specId = store(project(), spec("1")).body().get("id").asLong();

        for (String url : List.of(specsUrl(project) + "/" + specId, specsUrl(project) + "/999999")) {
            assertError(send(get(url), ADMIN_KEY, null), 404, "NOT_FOUND");
        }
        assertError(send(get(specsUrl(999999)), ADMIN_KEY, null), 404, "PROJECT_NOT_FOUND");
        assertError(store(999999, spec("1")), 404, "PROJECT_NOT_FOUND");
    }

    @Test
    void projectKeyIsLimitedToItsProjectButMayValidate() throws Exception {
        long own = project();
        long other = project();
        String key = send(post(BASE + "/" + own + "/api-keys"), ADMIN_KEY, null).body().get("key").asText();
        long otherSpec = store(other, spec("1")).body().get("id").asLong();

        assertThat(send(post(specsUrl(own)), key, Map.of("content", spec("1"))).status()).isEqualTo(201);
        assertThat(send(get(specsUrl(own)), key, null).status()).isEqualTo(200);
        assertError(send(post(specsUrl(other)), key, Map.of("content", spec("2"))), 403, "FORBIDDEN");
        assertError(send(get(specsUrl(other)), key, null), 403, "FORBIDDEN");
        assertError(send(get(specsUrl(other) + "/" + otherSpec), key, null), 403, "FORBIDDEN");
        assertThat(send(post(VALIDATE), key, Map.of("content", spec("1"))).status()).isEqualTo(200);
        assertError(send(post(VALIDATE), "ag_wrong", Map.of("content", spec("1"))), 401, "UNAUTHORIZED");
    }

    @Test
    void invalidSpecIs400AndNothingIsStored() throws Exception {
        long project = project();
        for (String bad : List.of("just text", "{\"openapi\":", "a: 1")) {
            assertError(store(project, bad), 400, "INVALID_SPEC");
        }
        assertThat(store(project, "a: 1").body().get("message").asText()).contains("OpenAPI");
        assertThat(rows(project)).isZero();
    }

    @Test
    void badInputIs400() throws Exception {
        long project = project();
        String good = spec("1");
        List<Map<String, Object>> bad = new ArrayList<>(List.of(
                Map.of(),
                Map.of("content", "  "),
                Map.of("content", "a\u0000"),
                Map.of("content", good, "branch", "b".repeat(201)),
                Map.of("content", good, "branch", "a\u0000"),
                Map.of("content", good, "sha", "s".repeat(65)),
                Map.of("content", good, "sha", "a\u0000")));
        for (Map<String, Object> body : bad) {
            assertError(send(post(specsUrl(project)), ADMIN_KEY, body), 400, "VALIDATION_ERROR");
        }
        assertThat(rows(project)).isZero();
        assertThat(send(post(specsUrl(project)), ADMIN_KEY,
                Map.of("content", good, "branch", "b".repeat(200), "sha", "s".repeat(64))).status()).isEqualTo(201);

        for (Map<String, Object> body : List.<Map<String, Object>>of(
                Map.of(), Map.of("content", " "), Map.of("content", "a\u0000"))) {
            assertError(send(post(VALIDATE), ADMIN_KEY, body), 400, "VALIDATION_ERROR");
        }
    }

    @Test
    void nulEscapedInsideTheSpecVersionIsInvalid() throws Exception {
        long project = project();
        // the request holds no NUL: the parser creates it from the escape
        for (String content : List.of(spec("1\\u0000"), "openapi: 3.0.3\ninfo: {title: t, version: \"\\0\"}\npaths: {}")) {
            Reply stored = store(project, content);
            assertError(stored, 400, "INVALID_SPEC");
            assertThat(stored.body().get("message").asText()).contains("NUL");

            Reply validated = send(post(VALIDATE), ADMIN_KEY, Map.of("content", content));
            assertThat(validated.body().get("valid").asBoolean()).isFalse();
        }
        assertThat(rows(project)).isZero();
    }

    @Test
    void longVersionIsTruncatedWithoutSplittingACharacter() throws Exception {
        long project = project();

        assertThat(store(project, spec("v".repeat(100))).body().get("versionLabel").asText())
                .isEqualTo("v".repeat(60));
        // the surrogate pair sits on positions 60 and 61
        assertThat(store(project, spec("v".repeat(59) + "\uD83D\uDE00")).body().get("versionLabel").asText())
                .isEqualTo("v".repeat(59));
        assertThat(store(project, spec("w".repeat(58) + "\uD83D\uDE00x")).body().get("versionLabel").asText())
                .isEqualTo("w".repeat(58) + "\uD83D\uDE00");
    }

    @Test
    void halfASurrogatePairInTheVersionIsNotA500() throws Exception {
        Reply stored = store(project(), spec("1\\ud800"));

        assertThat(stored.status()).isEqualTo(201);
        assertThat(stored.body().get("versionLabel").asText()).isEqualTo("1?");
    }

    @Test
    void halfASurrogatePairQuotedByAParserMessageIsNotA500() throws Exception {
        // the path name ends up in the parser's "responses is missing" warning
        String content = spec("1").replace("\"paths\":{}", "\"paths\":{\"/a\\ud800\":{\"get\":{}}}");

        Reply validated = send(post(VALIDATE), ADMIN_KEY, Map.of("content", content));
        assertThat(validated.status()).isEqualTo(200);
        assertThat(validated.body().toString()).contains("/a");
        assertThat(store(project(), content).status()).isEqualTo(201);
    }

    @Test
    void specOverFiveMegabytesIsRejected() throws Exception {
        long project = project();
        String tooManyChars = spec("1") + " ".repeat(SpecParser.MAX_BYTES);
        // under the limit in characters, over it in bytes
        String tooManyBytes = spec("1") + "\n#" + "\u20AC".repeat(SpecParser.MAX_BYTES / 3);
        for (String content : List.of(tooManyChars, tooManyBytes)) {
            Reply stored = store(project, content);
            assertError(stored, 400, "INVALID_SPEC");
            assertThat(stored.body().get("message").asText()).contains("5 MB");
            assertThat(send(post(VALIDATE), ADMIN_KEY, Map.of("content", content)).body().get("valid").asBoolean())
                    .isFalse();
        }
        assertThat(rows(project)).isZero();
    }

    @Test
    void validateReportsValidAndInvalid() throws Exception {
        Reply good = send(post(VALIDATE), ADMIN_KEY, Map.of("content", spec("1")));
        assertThat(good.status()).isEqualTo(200);
        assertThat(good.body().get("valid").asBoolean()).isTrue();
        assertThat(good.body().get("errors")).isEmpty();
        assertThat(good.body().get("warnings").isArray()).isTrue();

        Reply bad = send(post(VALIDATE), ADMIN_KEY, Map.of("content", "a: 1"));
        assertThat(bad.status()).isEqualTo(200);
        assertThat(bad.body().get("valid").asBoolean()).isFalse();
        assertThat(bad.body().get("errors")).isNotEmpty();
    }

    @Test
    void nullContentIsInvalidNotACrash() {
        assertThat(service.parse(null).ok()).isFalse();
        assertThatThrownBy(() -> service.store(new Project("unsaved"), null, null, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void requestsDoNotPrintTheSpec() {
        assertThat(new SpecRequest("secret-content", "main", "abc").toString()).doesNotContain("secret-content");
        assertThat(new ValidateRequest("secret-content").toString()).doesNotContain("secret-content");
    }

    @Test
    void parallelUploadsOfTheSameContentMakeOneRow() throws Exception {
        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 3; round++) {
                long project = project();
                CyclicBarrier together = new CyclicBarrier(threads);
                Callable<Reply> upload = () -> {
                    together.await();
                    return store(project, spec("1"));
                };
                List<Reply> replies = new ArrayList<>();
                for (Future<Reply> future : pool.invokeAll(java.util.Collections.nCopies(threads, upload))) {
                    replies.add(future.get());
                }

                assertThat(replies).extracting(Reply::status).containsOnly(200, 201).containsOnlyOnce(201);
                assertThat(replies).extracting(reply -> reply.body().get("id").asLong()).containsOnly(
                        replies.get(0).body().get("id").asLong());
                assertThat(rows(project)).isOne();
            }
        } finally {
            pool.shutdown();
        }
    }

    private long rows(long project) {
        return specs.findTop100ByProjectIdOrderByCreatedAtDescIdDesc(project).size();
    }

    private static String spec(String version) {
        return "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"" + version + "\"},\"paths\":{}}";
    }

    private static String specsUrl(long project) {
        return BASE + "/" + project + "/specs";
    }

    private long project() throws Exception {
        return send(post(BASE), ADMIN_KEY, Map.of("name", "spec-" + UUID.randomUUID())).body().get("id").asLong();
    }

    private Reply store(long project, String content) throws Exception {
        return send(post(specsUrl(project)), ADMIN_KEY, new HashMap<>(Map.of("content", content)));
    }

    private Reply send(MockHttpServletRequestBuilder request, String key, Object body) throws Exception {
        request.header("X-API-Key", key);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        }
        var response = mvc.perform(request).andReturn().getResponse();
        return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
    }

    private static void assertError(Reply reply, int status, String code) {
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.body().get("error").asText()).isEqualTo(code);
        assertThat(reply.body().get("message").asText()).isNotBlank();
    }
}
