package dev.apiguardian.server.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.report.MarkdownRenderer;
import dev.apiguardian.server.FakeGitHub;
import dev.apiguardian.server.FakeGitHub.Reply;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(value = 60, unit = TimeUnit.SECONDS)
class GitHubClientTest {

    static final String SHA = "a".repeat(40);
    static final ObjectMapper JSON = new ObjectMapper();

    FakeGitHub fake;
    GitHubClient client;

    static GitHubClient clientFor(FakeGitHub fake, Duration read) {
        return clientFor(fake, read, Duration.ofSeconds(30));
    }

    static GitHubClient clientFor(FakeGitHub fake, Duration read, Duration deadline) {
        GitHubSettings settings = new GitHubSettings(fake.url(), "static-token", "", "", "", 50, 4);
        GitHubHttp http = new GitHubHttp(settings, Duration.ofSeconds(5), read);
        return new GitHubClient(new GitHubAuth(settings, http, JSON), http, JSON, deadline);
    }

    @BeforeEach
    void start() {
        fake = new FakeGitHub();
        client = clientFor(fake, Duration.ofSeconds(15));
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    @Test
    void contentsIsFetchedRawWithTheRightHeadersAndEncodedPath() {
        fake.script("GET /repos/o/r/contents/dir%20with%20space/a%23b%3Fc%25d.yaml", Reply.of(200, "caf\u00e9: 1"));

        assertThat(client.contents("o/r", "dir with space/a#b?c%d.yaml", SHA, null)).contains("caf\u00e9: 1");

        FakeGitHub.Request request = fake.requests().get(0);
        assertThat(request.query()).isEqualTo("ref=" + SHA);
        assertThat(request.headers()).containsEntry("authorization", "Bearer static-token")
                .containsEntry("accept", "application/vnd.github.raw+json")
                .containsEntry("x-github-api-version", "2022-11-28").containsEntry("user-agent", "api-guardian");
    }

    @Test
    void missingFileIsEmptyAndOtherErrorsThrow() {
        assertThat(client.contents("o/r", "openapi.yaml", SHA, null)).isEmpty();
        fake.script("GET /repos/o/r/contents/openapi.yaml", Reply.of(500, "{\"secret\":\"BODY-TEXT\"}"));
        assertThatThrownBy(() -> client.contents("o/r", "openapi.yaml", SHA, null))
                .isInstanceOf(GitHubException.class).hasMessage("GitHub answered 500 for reading file")
                .satisfies(e -> assertThat(((GitHubException) e).status()).isEqualTo(500));
    }

    @Test
    void oversizedFileIsRefused() {
        fake.script("GET /repos/o/r/contents/openapi.yaml", Reply.of(200, "x".repeat(SpecParser.MAX_BYTES + 1)));
        assertThatThrownBy(() -> client.contents("o/r", "openapi.yaml", SHA, null))
                .isInstanceOf(GitHubException.class).hasMessageContaining("larger than the limit");
    }

    @Test
    void invalidPartsNeverReachGitHub() {
        for (String repo : List.of("a", "a/b/c", "../x", "x/..", "./x", "a b/c", "a/b?x=1", "")) {
            assertThatThrownBy(() -> client.contents(repo, "openapi.yaml", SHA, null))
                    .as(repo).isInstanceOf(GitHubException.class);
        }
        for (String path : List.of("../x.yaml", "a/../b", "a//b", "/a", "a/", ".", "")) {
            assertThatThrownBy(() -> client.contents("o/r", path, SHA, null)).as(path)
                    .isInstanceOf(GitHubException.class);
        }
        for (String ref : List.of("main", "abc", SHA + "&x=1", "g".repeat(40))) {
            assertThatThrownBy(() -> client.contents("o/r", "a.yaml", ref, null)).as(ref)
                    .isInstanceOf(GitHubException.class);
        }
        assertThatThrownBy(() -> client.changedFiles("o/r", 0, null)).isInstanceOf(GitHubException.class);
        assertThatThrownBy(() -> client.upsertComment("o/r", -1, "x", null)).isInstanceOf(GitHubException.class);
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void changedFilesFollowPagesAndIncludePreviousNames() {
        fake.handle("GET /repos/o/r/pulls/5/files", request -> request.query().endsWith("page=1")
                ? Reply.json(files(100, "f")) : Reply.json("[{\"filename\":\"new.yaml\",\"status\":\"renamed\","
                        + "\"previous_filename\":\"old.yaml\"}]"));

        GitHubClient.ChangedFiles listing = client.changedFiles("o/r", 5, null);

        assertThat(listing.files()).hasSize(101);
        assertThat(listing.files().get(100)).isEqualTo(new GitHubClient.ChangedFile("new.yaml", "renamed", "old.yaml"));
        assertThat(listing.files().get(0).filename()).isEqualTo("f0");
        assertThat(listing.possiblyTruncated()).isFalse();
        assertThat(fake.requests()).hasSize(2);
        assertThat(fake.requests().get(0).query()).isEqualTo("per_page=100&page=1");
    }

    @Test
    void changedFilesStopAtThirtyPages() {
        fake.script("GET /repos/o/r/pulls/5/files", Reply.json(files(100, "f")));
        GitHubClient.ChangedFiles listing = client.changedFiles("o/r", 5, null);
        assertThat(listing.files()).hasSize(3000);
        assertThat(listing.possiblyTruncated()).isTrue();
        assertThat(fake.requests()).hasSize(30);
    }

    @Test
    void commentIsCreatedThenTheMarkerCommentIsUpdated() throws Exception {
        String marker = MarkdownRenderer.MARKER;
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json("[]"));
        fake.script("POST /repos/o/r/issues/5/comments", Reply.of(201, "{}"));
        client.upsertComment("o/r", 5, marker + "\nfirst", null);
        assertThat(fake.requests("POST", "/repos/o/r/issues/5/comments")).hasSize(1);
        assertThat(JSON.readTree(fake.requests("POST", "/").get(0).body()).get("body").asText()).endsWith("first");

        // a comment that only mentions the marker is not ours; the one that starts with it is
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json("[{\"id\":1,\"body\":\"quote " + marker
                + "\"},{\"id\":2,\"body\":\"" + marker + "\\nold\"},{\"id\":3,\"body\":\"" + marker + "\"}]"));
        fake.script("PATCH /repos/o/r/issues/comments/2", Reply.json("{}"));
        client.upsertComment("o/r", 5, marker + "\nsecond", null);
        List<FakeGitHub.Request> patches = fake.requests("PATCH", "/");
        assertThat(patches).hasSize(1);
        assertThat(patches.get(0).path()).isEqualTo("/repos/o/r/issues/comments/2");
        assertThat(fake.requests("POST", "/")).hasSize(1);
    }

    @Test
    void commentSearchStopsAtTenPagesThenCreates() {
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json(comments(100)));
        fake.script("POST /repos/o/r/issues/5/comments", Reply.of(201, "{}"));
        client.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null);
        assertThat(fake.requests("GET", "/")).hasSize(10);
        assertThat(fake.requests("POST", "/")).hasSize(1);
    }

    @Test
    void longBodyIsCutAtAWholeLine() throws Exception {
        String line = "x".repeat(99) + "\n";
        String body = MarkdownRenderer.MARKER + "\n" + line.repeat(1000);
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json("[]"));
        fake.script("POST /repos/o/r/issues/5/comments", Reply.of(201, "{}"));
        client.upsertComment("o/r", 5, body, null);
        JsonNode sent = JSON.readTree(fake.requests("POST", "/").get(0).body());
        String text = sent.get("body").asText();
        assertThat(text.length()).isLessThanOrEqualTo(65_000).isGreaterThan(64_000);
        assertThat(text).startsWith(MarkdownRenderer.MARKER).doesNotEndWith("x\n").endsWith("x");
        assertThat(text.lines().skip(1)).allMatch(l -> l.length() == 99);
    }

    @Test
    void aHungGitHubTimesOutAndNoSecretIsInTheMessage() {
        GitHubClient quick = clientFor(fake, Duration.ofMillis(300));
        fake.script("GET /repos/o/r/contents/openapi.yaml", Reply.hung());
        long start = System.nanoTime();
        assertThatThrownBy(() -> quick.contents("o/r", "openapi.yaml", SHA, null))
                .isInstanceOf(GitHubException.class).hasMessage("GitHub timed out for reading file")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("static-token"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void aBodyThatStallsHalfWayTimesOutAndReleasesTheCommentLock() {
        GitHubClient quick = clientFor(fake, Duration.ofMillis(500));
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        fake.handle("GET /repos/o/r/issues/5/comments", request -> calls.getAndIncrement() == 0 ? Reply.stalled()
                : Reply.json("[]"));
        fake.script("POST /repos/o/r/issues/5/comments", Reply.of(201, "{}"));

        long start = System.nanoTime();
        assertThatThrownBy(() -> quick.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null))
                .isInstanceOf(GitHubException.class).hasMessageContaining("timed out");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));

        quick.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null); // same repo#pr: the lock was released
        assertThat(fake.requests("POST", "/")).hasSize(1);
    }

    @Test
    void anOverlongJsonPageIsRefusedAtTheCap() {
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json("[\"" + "x".repeat(16 * 1024 * 1024) + "\"]"));
        assertThatThrownBy(() -> client.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null))
                .isInstanceOf(GitHubException.class).hasMessageContaining("larger than the limit");
        assertThat(fake.requests("POST", "/")).isEmpty();
    }

    @Test
    void redirectsAreNotFollowed() {
        try (FakeGitHub other = new FakeGitHub()) {
            other.script("GET /repos/o/r/contents/a.yaml", Reply.of(200, "stolen"));
            fake.script("GET /repos/o/r/contents/a.yaml", Reply.of(302, other.url() + "/repos/o/r/contents/a.yaml"));
            assertThatThrownBy(() -> client.contents("o/r", "a.yaml", SHA, null))
                    .isInstanceOf(GitHubException.class).hasMessage("GitHub answered 302 for reading file");
            assertThat(other.requests()).isEmpty();
        }
    }

    @Test
    void theDeadlineStopsSlowPagination() {
        GitHubClient slow = clientFor(fake, Duration.ofSeconds(15), Duration.ofMillis(400));
        fake.handle("GET /repos/o/r/issues/5/comments", request -> {
            sleep(300);
            return Reply.json(comments(100));
        });
        fake.handle("GET /repos/o/r/pulls/5/files", request -> {
            sleep(300);
            return Reply.json(files(100, "f"));
        });
        assertThatThrownBy(() -> slow.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null))
                .isInstanceOf(GitHubException.class).hasMessage("GitHub comment update took too long");
        assertThat(fake.requests("GET", "/repos/o/r/issues")).hasSizeLessThan(5);
        assertThatThrownBy(() -> slow.changedFiles("o/r", 5, null)).isInstanceOf(GitHubException.class);
        assertThat(fake.requests("POST", "/")).isEmpty();
    }

    @Test
    void aCommentWithoutAnIdIsNeverPatched() {
        fake.script("GET /repos/o/r/issues/5/comments", Reply.json("[{\"body\":\"" + MarkdownRenderer.MARKER + "\"}]"));
        fake.script("POST /repos/o/r/issues/5/comments", Reply.of(201, "{}"));
        client.upsertComment("o/r", 5, MarkdownRenderer.MARKER, null);
        assertThat(fake.requests("PATCH", "/")).isEmpty();
        assertThat(fake.requests("POST", "/")).hasSize(1);
    }

    @Test
    void repoCaseDoesNotChangeTheLock() {
        assertThat(GitHubClient.stripeOf("Octo/API", 5)).isEqualTo(GitHubClient.stripeOf("octo/api", 5));
    }

    static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void anUnreachableGitHubIsAFixedMessage() {
        String url = fake.url();
        fake.close();
        GitHubSettings settings = new GitHubSettings(url, "static-token", "", "", "", 50, 4);
        GitHubHttp http = new GitHubHttp(settings);
        GitHubClient dead = new GitHubClient(new GitHubAuth(settings, http, JSON), http, JSON);
        assertThatThrownBy(() -> dead.contents("o/r", "openapi.yaml", SHA, null))
                .isInstanceOf(GitHubException.class).hasMessage("GitHub could not be reached for reading file");
    }

    static String files(int count, String prefix) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            sb.append(i == 0 ? "" : ",").append("{\"filename\":\"").append(prefix).append(i).append("\"}");
        }
        return sb.append("]").toString();
    }

    static String comments(int count) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            sb.append(i == 0 ? "" : ",").append("{\"id\":").append(i + 10).append(",\"body\":\"other\"}");
        }
        return sb.append("]").toString();
    }
}
