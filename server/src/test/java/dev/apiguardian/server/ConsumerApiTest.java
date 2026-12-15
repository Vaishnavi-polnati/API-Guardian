package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class ConsumerApiTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void createListUpdateDeleteConsumer() throws Exception {
        long project = project();
        JsonNode b = consumer(project, Map.of("name", "  web-b  ", "ownerEmail", "b@example.com", "description", "d"));
        JsonNode a = consumer(project, Map.of("name", "web-a"));
        assertThat(b.get("name").asText()).isEqualTo("web-b"); // trimmed
        assertThat(a.get("ownerEmail").isNull()).isTrue();
        assertThat(a.get("usages")).isEmpty();
        assertThat(a.get("createdAt").asText()).endsWith("Z");

        call(get(consumers(project)), ADMIN_KEY).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains("web-a", "web-b")));

        String url = "/api/v1/consumers/" + b.get("id").asLong();
        send(put(url), ADMIN_KEY, Map.of("name", "web-c")) // full replace: omitted fields are cleared
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("web-c"))
                .andExpect(jsonPath("$.ownerEmail").isEmpty()).andExpect(jsonPath("$.description").isEmpty())
                .andExpect(jsonPath("$.createdAt").value(b.get("createdAt").asText()));
        send(put(url), ADMIN_KEY, Map.of("name", "web-c")).andExpect(status().isOk()); // same name, same consumer

        call(delete(url), ADMIN_KEY).andExpect(status().isNoContent());
        call(delete(url), ADMIN_KEY).andExpect(status().isNotFound());
        call(get(consumers(project)), ADMIN_KEY).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void usagesAreCreatedPerFieldAndIdempotent() throws Exception {
        long project = project();
        long cid = consumer(project, Map.of("name", "c")).get("id").asLong();
        String url = "/api/v1/consumers/" + cid + "/usages";

        JsonNode created = body(send(post(url), ADMIN_KEY,
                Map.of("method", "get", "path", "/users", "direction", "response", "fields", List.of("id", "name", "id")))
                .andExpect(status().isCreated()));
        assertThat(created).hasSize(2); // duplicate field in one request collapses
        assertThat(created.get(0).get("method").asText()).isEqualTo("GET");
        assertThat(created.get(0).get("direction").asText()).isEqualTo("RESPONSE");
        assertThat(created.get(1).get("fieldPath").asText()).isEqualTo("name");

        JsonNode again = body(send(post(url), ADMIN_KEY,
                Map.of("method", "GET", "path", "/users", "direction", "RESPONSE", "fields", List.of("name", "id")))
                .andExpect(status().isOk()));
        assertThat(again.get(0).get("id")).isEqualTo(created.get(1).get("id"));

        // whole endpoint, any direction; twice is one row (NULLs must not defeat the unique index)
        JsonNode whole = body(send(post(url), ADMIN_KEY, Map.of("method", "POST", "path", "/users"))
                .andExpect(status().isCreated()));
        assertThat(whole.get(0).get("direction").isNull()).isTrue();
        assertThat(whole.get(0).get("fieldPath").isNull()).isTrue();
        send(post(url), ADMIN_KEY, Map.of("method", "POST", "path", "/users")).andExpect(status().isOk());
        // one new field and one known: 201 with both
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/users", "direction", "RESPONSE",
                "fields", List.of("id", "email"))).andExpect(status().isCreated()).andExpect(jsonPath("$.length()").value(2));
        // core matches a whole-endpoint usage in either direction, so a direction without fields is refused
        send(post(url), ADMIN_KEY, Map.of("method", "POST", "path", "/users", "direction", "REQUEST"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));

        call(get(consumers(project)), ADMIN_KEY).andExpect(jsonPath("$[0].usages.length()").value(4));

        long uid = created.get(0).get("id").asLong();
        call(delete(url + "/" + uid), ADMIN_KEY).andExpect(status().isNoContent());
        call(delete(url + "/" + uid), ADMIN_KEY).andExpect(status().isNotFound());
        // a usage of another consumer is a 404, and survives
        long other = consumer(project, Map.of("name", "other")).get("id").asLong();
        long keep = whole.get(0).get("id").asLong();
        call(delete("/api/v1/consumers/" + other + "/usages/" + keep), ADMIN_KEY).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where id = ?", Long.class, keep))
                .isEqualTo(1L);
    }

    @Test
    void authorisation() throws Exception {
        long mine = project();
        long theirs = project();
        String key = key(mine);
        long cid = consumer(mine, Map.of("name", "c")).get("id").asLong();
        long foreign = consumer(theirs, Map.of("name", "c")).get("id").asLong();

        mvc.perform(get(consumers(mine))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/consumers/" + cid)).andExpect(status().isUnauthorized());

        // own project: allowed
        send(post(consumers(mine)), key, Map.of("name", "k")).andExpect(status().isCreated());
        call(get(consumers(mine)), key).andExpect(status().isOk());
        send(put("/api/v1/consumers/" + cid), key, Map.of("name", "renamed")).andExpect(status().isOk());
        send(post("/api/v1/consumers/" + cid + "/usages"), key, Map.of("method", "GET", "path", "/a"))
                .andExpect(status().isCreated());

        // another project's routes: 403, also for a project that does not exist
        for (long id : new long[] {theirs, 987654321L}) {
            call(get(consumers(id)), key).andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("FORBIDDEN"));
            send(post(consumers(id)), key, Map.of("name", "x")).andExpect(status().isForbidden());
        }
        // consumer routes: foreign and unknown consumers answer identically
        for (long other : new long[] {foreign, 987654321L}) {
            String message = "Consumer " + other + " does not exist";
            String base = "/api/v1/consumers/" + other;
            for (ResultActions r : List.of(send(put(base), key, Map.of("name", "x")), call(delete(base), key),
                    send(post(base + "/usages"), key, Map.of("method", "GET", "path", "/a")),
                    call(delete(base + "/usages/1"), key))) {
                r.andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"))
                        .andExpect(jsonPath("$.message").value(message));
            }
        }
        call(get(consumers(theirs)), ADMIN_KEY).andExpect(jsonPath("$.length()").value(1)); // untouched
        call(get(consumers(987654321L)), ADMIN_KEY).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("PROJECT_NOT_FOUND"));
        send(post(consumers(987654321L)), ADMIN_KEY, Map.of("name", "x")).andExpect(status().isNotFound());
    }

    @Test
    void invalidConsumersAre400() throws Exception {
        long project = project();
        Map<String, Object> nul = Map.of("name", "a\u0000b");
        List<Map<String, Object>> bad = List.of(Map.of(), Map.of("name", "   "), Map.of("name", "a,b"), nul,
                Map.of("name", "a\nb"), Map.of("name", "a".repeat(121)),
                Map.of("name", "ok", "ownerEmail", "a".repeat(200) + "@x.io"),
                Map.of("name", "ok", "ownerEmail", "no-at"), Map.of("name", "ok", "ownerEmail", "a@b@c"),
                Map.of("name", "ok", "ownerEmail", "a b@c"), Map.of("name", "ok", "ownerEmail", "a@c\u0001"),
                Map.of("name", "ok", "ownerEmail", ""), Map.of("name", "ok", "ownerEmail", "a@c\u0000"),
                Map.of("name", "ok", "description", "x".repeat(2001)), Map.of("name", "ok", "description", "a\u0000"));
        for (Map<String, Object> request : bad) {
            send(post(consumers(project)), ADMIN_KEY, request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        long cid = consumer(project, Map.of("name", "ok")).get("id").asLong();
        for (Map<String, Object> request : bad) {
            send(put("/api/v1/consumers/" + cid), ADMIN_KEY, request).andExpect(status().isBadRequest());
        }
        consumer(project, Map.of("name", "a".repeat(120), "ownerEmail", "a@c")); // the limit itself is fine
        mvc.perform(post(consumers(project)).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": [1]}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        mvc.perform(post(consumers(project)).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{")).andExpect(status().isBadRequest());
    }

    @Test
    void invalidUsagesAre400() throws Exception {
        long cid = consumer(project(), Map.of("name", "c")).get("id").asLong();
        String url = "/api/v1/consumers/" + cid + "/usages";
        List<String> hundredOne = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            hundredOne.add("f" + i);
        }
        List<Map<String, Object>> bad = List.of(Map.of(), Map.of("path", "/a"), Map.of("method", "GET"),
                Map.of("method", "FETCH", "path", "/a"), Map.of("method", "GET", "path", "a"),
                Map.of("method", "GET", "path", ""), Map.of("method", "GET", "path", "/a\u0000"),
                Map.of("method", "GET", "path", "/" + "a".repeat(300)),
                Map.of("method", "GET", "path", "/a", "direction", "BOTH"),
                Map.of("method", "GET", "path", "/a", "direction", "NONE"),
                Map.of("method", "GET", "path", "/a", "fields", List.of("id")), // fields need a direction
                Map.of("method", "GET", "path", "/a", "direction", "REQUEST", "fields", List.of(" ")),
                Map.of("method", "GET", "path", "/a", "direction", "REQUEST", "fields", List.of("a\u0000")),
                Map.of("method", "GET", "path", "/a", "direction", "REQUEST", "fields", List.of("f".repeat(301))),
                Map.of("method", "GET", "path", "/a", "direction", "REQUEST", "fields", hundredOne));
        for (Map<String, Object> request : bad) {
            send(post(url), ADMIN_KEY, request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        Map<String, Object> nullField = new HashMap<>(Map.of("method", "GET", "path", "/a", "direction", "REQUEST"));
        nullField.put("fields", java.util.Arrays.asList("a", null));
        send(post(url), ADMIN_KEY, nullField).andExpect(status().isBadRequest());
        mvc.perform(post(url).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\":\"GET\",\"path\":\"/a\",\"direction\":\"REQUEST\",\"fields\":\"x\"}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where consumer_id = ?", Long.class, cid))
                .isZero();
        // exactly 100 fields and a 300 character path are accepted
        List<String> hundred = hundredOne.subList(0, 100);
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/" + "a".repeat(299), "direction", "REQUEST",
                "fields", hundred)).andExpect(status().isCreated()).andExpect(jsonPath("$.length()").value(100));
    }

    @Test
    void lookAlikeNamesAreRejectedOrTrimmed() throws Exception {
        long project = project();
        consumer(project, Map.of("name", "x"));
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", "x ")).andExpect(status().isConflict());
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", "\u00a0x\u2003")).andExpect(status().isConflict());
        for (String bad : List.of("x\u202e", "x\u2028", "x\u2029", "x\u200b", "\u200bx", "x\u00a0y", "x\u2003y",
                "x\ufeff")) {
            assertThat(send(post(consumers(project)), ADMIN_KEY, Map.of("name", bad)).andReturn().getResponse()
                    .getStatus()).as("U+%04x", (int) bad.charAt(bad.length() > 1 ? 1 : 0)).isEqualTo(400);
        }
        mvc.perform(post(consumers(project)).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\\ud800b\"}")).andExpect(status().isBadRequest()); // lone surrogate
        consumer(project, Map.of("name", "x y")); // a plain inner space is fine
        assertThat(jdbc.queryForObject("select count(*) from consumers where project_id = ?", Long.class, project))
                .isEqualTo(2L);
    }

    @Test
    void unknownPropertiesAndWrongTypesAre400() throws Exception {
        long project = project();
        long cid = consumer(project, Map.of("name", "keep", "ownerEmail", "o@example.com")).get("id").asLong();
        // a typo on a full replace must not silently clear ownerEmail
        send(put("/api/v1/consumers/" + cid), ADMIN_KEY, Map.of("name", "keep", "ownerEmal", "o@example.com"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", "n", "extra", 1)).andExpect(status().isBadRequest());
        send(post("/api/v1/consumers/" + cid + "/usages"), ADMIN_KEY, Map.of("method", "GET", "path", "/a", "feilds", 1))
                .andExpect(status().isBadRequest());
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", 123)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", true)).andExpect(status().isBadRequest());
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", "n", "ownerEmail", 5)).andExpect(status().isBadRequest());
        send(post("/api/v1/consumers/" + cid + "/usages"), ADMIN_KEY,
                Map.of("method", "GET", "path", "/a", "direction", "REQUEST", "fields", List.of(1, 2)))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/consumers/" + cid + "/usages"), ADMIN_KEY, Map.of("method", "GET", "path", 5))
                .andExpect(status().isBadRequest());
        call(get(consumers(project)), ADMIN_KEY).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].ownerEmail").value("o@example.com"))
                .andExpect(jsonPath("$[0].usages.length()").value(0));
    }

    @Test
    void unknownPropertyIsNamedButNoValueIsEchoed() throws Exception {
        long project = project();
        mvc.perform(post(consumers(project)).header("X-API-Key", ADMIN_KEY).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"n\",\"ownerEmal\":\"secret@example.com\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("Unknown property 'ownerEmal'"));
    }

    @Test
    void ownerEmailWithInvisibleOrControlCharactersIsRejected() throws Exception {
        long project = project();
        for (String bad : List.of("a@b\u202emoc.evil", "a@b x", "a@b\u009b31m", "a@b\u200b.io", "a@b\u2028.io",
                "a@b\u00a0.io")) {
            send(post(consumers(project)), ADMIN_KEY, Map.of("name", "ok", "ownerEmail", bad))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void consumersAreListedInJavaStringOrder() throws Exception {
        long project = project();
        consumer(project, Map.of("name", "alpha"));
        consumer(project, Map.of("name", "Zeta"));
        call(get(consumers(project)), ADMIN_KEY).andExpect(jsonPath("$[*].name", contains("Zeta", "alpha")));
    }

    @Test
    void unknownConsumerIsA404EvenForAdmin() throws Exception {
        long project = project();
        long cid = consumer(project, Map.of("name", "c")).get("id").asLong();
        send(put("/api/v1/consumers/987654321"), ADMIN_KEY, Map.of("name", "x")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        call(delete("/api/v1/consumers/987654321"), ADMIN_KEY).andExpect(status().isNotFound());
        send(post("/api/v1/consumers/987654321/usages"), ADMIN_KEY, Map.of("method", "GET", "path", "/a"))
                .andExpect(status().isNotFound());
        call(delete("/api/v1/consumers/987654321/usages/1"), ADMIN_KEY).andExpect(status().isNotFound());
        call(delete("/api/v1/consumers/" + cid + "/usages/987654321"), ADMIN_KEY).andExpect(status().isNotFound());
    }

    @Test
    void duplicateNamesAreConflicts() throws Exception {
        long project = project();
        long other = project();
        consumer(project, Map.of("name", "dup"));
        long second = consumer(project, Map.of("name", "second")).get("id").asLong();
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", " dup ")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));
        send(put("/api/v1/consumers/" + second), ADMIN_KEY, Map.of("name", "dup")).andExpect(status().isConflict());
        consumer(other, Map.of("name", "dup")); // same name in another project is fine
    }

    @Test
    void capsAreEnforced() throws Exception {
        long project = project();
        jdbc.update("insert into consumers(project_id, name) select ?, 'c' || g from generate_series(1, 199) g",
                project);
        consumer(project, Map.of("name", "last"));
        send(post(consumers(project)), ADMIN_KEY, Map.of("name", "one-too-many")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("A project may have at most 200 consumers"));

        long cid = jdbc.queryForObject("select id from consumers where project_id = ? and name = 'c1'", Long.class,
                project);
        jdbc.update("insert into consumer_usages(consumer_id, http_method, path, direction, field_path) "
                + "select ?, 'GET', '/x', 'REQUEST', 'f' || g from generate_series(1, 4998) g", cid);
        String url = "/api/v1/consumers/" + cid + "/usages";
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/y", "direction", "REQUEST",
                "fields", List.of("a", "b", "c"))).andExpect(status().isConflict()) // 4998 + 3 = 5001: nothing stored
                .andExpect(jsonPath("$.error").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value("A project may have at most 5000 registered usages"));
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where consumer_id = ?", Long.class, cid))
                .isEqualTo(4998L);
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/y")).andExpect(status().isCreated()); // 4999
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/z")).andExpect(status().isCreated()); // 5000
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/w")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A project may have at most 5000 registered usages"));
        send(post(url), ADMIN_KEY, Map.of("method", "GET", "path", "/z")).andExpect(status().isOk()); // known: fine
        // the cap is per project: a consumer of another project is not affected by it
        long second = consumer(project(), Map.of("name", "s")).get("id").asLong();
        send(post("/api/v1/consumers/" + second + "/usages"), ADMIN_KEY, Map.of("method", "GET", "path", "/q"))
                .andExpect(status().isCreated());
    }

    @Test
    void deletingConsumerOrProjectRemovesUsages() throws Exception {
        long project = project();
        long cid = consumer(project, Map.of("name", "c")).get("id").asLong();
        send(post("/api/v1/consumers/" + cid + "/usages"), ADMIN_KEY, Map.of("method", "GET", "path", "/a"))
                .andExpect(status().isCreated());
        call(delete("/api/v1/consumers/" + cid), ADMIN_KEY).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where consumer_id = ?", Long.class, cid))
                .isZero();

        long cid2 = consumer(project, Map.of("name", "c")).get("id").asLong(); // the name is free again
        send(post("/api/v1/consumers/" + cid2 + "/usages"), ADMIN_KEY, Map.of("method", "GET", "path", "/a"))
                .andExpect(status().isCreated());
        call(delete("/api/v1/projects/" + project), ADMIN_KEY).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from consumers where project_id = ?", Long.class, project))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where consumer_id = ?", Long.class, cid2))
                .isZero();
    }

    @Test
    void concurrentIdenticalPostsStoreOneRow() throws Exception {
        long cid = consumer(project(), Map.of("name", "c")).get("id").asLong();
        String url = "/api/v1/consumers/" + cid + "/usages";
        Map<String, Object> request = Map.of("method", "PUT", "path", "/race", "direction", "REQUEST",
                "fields", List.of("a", "b"));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Callable<Integer> post = () -> send(post(url), ADMIN_KEY, request).andReturn().getResponse().getStatus();
                results.add(pool.submit(post));
            }
            int created = 0;
            for (Future<Integer> result : results) {
                int code = result.get(60, TimeUnit.SECONDS);
                assertThat(code).isIn(200, 201);
                created += code == 201 ? 1 : 0;
            }
            assertThat(created).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from consumer_usages where consumer_id = ?", Long.class, cid))
                .isEqualTo(2L);
    }

    private static String consumers(long project) {
        return "/api/v1/projects/" + project + "/consumers";
    }

    private JsonNode consumer(long project, Map<String, Object> request) throws Exception {
        return body(send(post(consumers(project)), ADMIN_KEY, request).andExpect(status().isCreated()));
    }

    private long project() throws Exception {
        return body(send(post("/api/v1/projects"), ADMIN_KEY, Map.of("name", "p-" + UUID.randomUUID()))
                .andExpect(status().isCreated())).get("id").asLong();
    }

    private String key(long project) throws Exception {
        return body(call(post("/api/v1/projects/" + project + "/api-keys"), ADMIN_KEY)
                .andExpect(status().isCreated())).get("key").asText();
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String key) throws Exception {
        return mvc.perform(request.header("X-API-Key", key));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String key, Object body) throws Exception {
        return call(request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), key);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
