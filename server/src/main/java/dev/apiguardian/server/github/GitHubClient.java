package dev.apiguardian.server.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.core.report.MarkdownRenderer;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** The GitHub REST calls API Guardian needs. Every URL is built from validated parts. */
@Component
public class GitHubClient {

    static final int COMMENT_LIMIT = 65_000;
    static final int FILE_PAGES = 30;
    static final int COMMENT_PAGES = 10;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
    private static final Pattern SHA = Pattern.compile("[0-9a-fA-F]{40,64}");

    private final GitHubAuth auth;
    private final GitHubHttp http;
    private final ObjectMapper json;
    private final Duration deadline;
    private final ReentrantLock[] stripes = new ReentrantLock[64];

    @Autowired
    public GitHubClient(GitHubAuth auth, GitHubHttp http, ObjectMapper json) {
        this(auth, http, json, Duration.ofSeconds(30));
    }

    GitHubClient(GitHubAuth auth, GitHubHttp http, ObjectMapper json, Duration deadline) {
        this.deadline = deadline;
        this.auth = auth;
        this.http = http;
        this.json = json;
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    /** The file at path in repo at the commit ref; empty when it does not exist. */
    public Optional<String> contents(String repo, String path, String ref, Long installationId) {
        checkRepo(repo);
        checkSha(ref);
        String url = "/repos/" + repo + "/contents/" + encodePath(path) + "?ref=" + ref;
        GitHubHttp.Response response = http.send("GET", url, auth.tokenFor(repo, installationId),
                "application/vnd.github.raw+json", null, SpecParser.MAX_BYTES, true, "reading file");
        return response.status() == 404 ? Optional.empty()
                : Optional.of(new String(response.body(), StandardCharsets.UTF_8));
    }

    /** One entry of the pull request's file list; previous is null unless the file was renamed. */
    public record ChangedFile(String filename, String status, String previous) {
    }

    /** possiblyTruncated: every one of the 30 pages was full, so GitHub's own 3,000 file cap may hide entries. */
    public record ChangedFiles(List<ChangedFile> files, boolean possiblyTruncated) {
    }

    /** The PR's files with their status, up to 30 pages of 100 (GitHub itself stops at 3,000 files). */
    public ChangedFiles changedFiles(String repo, int pr, Long installationId) {
        checkRepo(repo);
        checkPositive(pr, "pull request number");
        List<ChangedFile> names = new ArrayList<>();
        long limit = System.nanoTime() + deadline.toNanos();
        boolean full = false;
        for (int page = 1; page <= FILE_PAGES; page++) {
            checkDeadline(limit);
            JsonNode files = list(repo, installationId, "/repos/" + repo + "/pulls/" + pr + "/files?per_page=100&page="
                    + page, "listing changed files");
            for (JsonNode file : files) {
                names.add(new ChangedFile(file.path("filename").asText(), file.path("status").asText(""),
                        file.hasNonNull("previous_filename") ? file.get("previous_filename").asText() : null));
            }
            full = files.size() >= 100;
            if (!full) {
                break;
            }
        }
        return new ChangedFiles(names, full);
    }

    /** Updates the first comment that starts with the marker, else creates one. */
    public void upsertComment(String repo, int pr, String markdown, Long installationId) {
        checkRepo(repo);
        checkPositive(pr, "pull request number");
        String body = cut(markdown);
        long limit = System.nanoTime() + deadline.toNanos();
        ReentrantLock lock = stripes[stripeOf(repo, pr)];
        try {
            if (!lock.tryLock(deadline.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new GitHubException(0, "GitHub comment update is busy");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException(0, "GitHub comment update interrupted");
        }
        try {
            String payload = json.writeValueAsString(Map.of("body", body));
            Long existing = findComment(repo, pr, installationId, limit);
            checkDeadline(limit);
            String token = auth.tokenFor(repo, installationId);
            if (existing != null) {
                http.sendJson("PATCH", "/repos/" + repo + "/issues/comments/" + existing, token, payload,
                        "updating the comment");
            } else {
                http.sendJson("POST", "/repos/" + repo + "/issues/" + pr + "/comments", token, payload,
                        "creating the comment");
            }
        } catch (IOException e) {
            throw new GitHubException(0, "comment could not be encoded");
        } finally {
            lock.unlock();
        }
    }

    public record Annotation(String path, String level, String title, String message) {
    }

    static final int CHECK_ANNOTATIONS = 50;
    private static final java.util.Set<String> CONCLUSIONS = java.util.Set.of("success", "failure", "neutral");

    /** A completed check run named "API Guardian" on the commit. Needs an App token; limits are enforced here. */
    public void createCheckRun(String repo, String headSha, String conclusion, String title, String summary,
                               List<Annotation> annotations, Long installationId) {
        checkRepo(repo);
        checkSha(headSha);
        if (!CONCLUSIONS.contains(conclusion)) {
            throw new GitHubException(0, "invalid check conclusion");
        }
        List<Map<String, Object>> notes = new ArrayList<>();
        for (Annotation a : annotations.subList(0, Math.min(annotations.size(), CHECK_ANNOTATIONS))) {
            Map<String, Object> note = new java.util.LinkedHashMap<>();
            note.put("path", a.path());
            note.put("start_line", 1);
            note.put("end_line", 1);
            note.put("annotation_level", a.level());
            note.put("title", truncate(a.title(), 255));
            note.put("message", truncate(a.message(), 4_000));
            notes.add(note);
        }
        Map<String, Object> output = new java.util.LinkedHashMap<>();
        output.put("title", truncate(title, 255));
        output.put("summary", truncate(summary, 65_535));
        output.put("annotations", notes);
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("name", "API Guardian");
        body.put("head_sha", headSha);
        body.put("status", "completed");
        body.put("conclusion", conclusion);
        body.put("output", output);
        try {
            http.sendJson("POST", "/repos/" + repo + "/check-runs", auth.tokenFor(repo, installationId),
                    json.writeValueAsString(body), "creating the check run");
        } catch (IOException e) {
            throw new GitHubException(0, "check run could not be encoded");
        }
    }

    static String truncate(String text, int max) {
        String value = text == null ? "" : text;
        if (value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max; // no split pair
        return value.substring(0, end);
    }

    public static void checkSha(String sha) {
        if (sha == null || !SHA.matcher(sha).matches()) {
            throw new GitHubException(0, "invalid commit sha");
        }
    }

    /** GitHub repository names are case-insensitive, so O/R and o/r share a lock. */
    static int stripeOf(String repo, int pr) {
        return Math.floorMod((repo + "#" + pr).toLowerCase(Locale.ROOT).hashCode(), 64);
    }

    private Long findComment(String repo, int pr, Long installationId, long limit) {
        for (int page = 1; page <= COMMENT_PAGES; page++) {
            checkDeadline(limit);
            JsonNode comments = list(repo, installationId, "/repos/" + repo + "/issues/" + pr
                    + "/comments?per_page=100&page=" + page, "listing comments");
            for (JsonNode comment : comments) {
                long id = comment.path("id").asLong(0);
                if (id > 0 && comment.path("body").asText("").startsWith(MarkdownRenderer.MARKER)) {
                    return id;
                }
            }
            if (comments.size() < 100) {
                break;
            }
        }
        return null;
    }

    private JsonNode list(String repo, Long installationId, String path, String what) {
        GitHubHttp.Response response = http.sendJson("GET", path, auth.tokenFor(repo, installationId), null, what);
        try {
            JsonNode node = json.readTree(response.body());
            if (!node.isArray()) {
                throw new GitHubException(response.status(), "GitHub sent an unreadable answer for " + what);
            }
            return node;
        } catch (IOException e) {
            throw new GitHubException(response.status(), "GitHub sent an unreadable answer for " + what);
        }
    }

    private static void checkDeadline(long deadline) {
        if (System.nanoTime() - deadline > 0) {
            throw new GitHubException(0, "GitHub comment update took too long");
        }
    }

    /** At COMMENT_LIMIT characters, cut at a line end so no line is split. */
    static String cut(String markdown) {
        if (markdown.length() <= COMMENT_LIMIT) {
            return markdown;
        }
        int end = markdown.lastIndexOf('\n', COMMENT_LIMIT);
        return markdown.substring(0, end > 0 ? end : COMMENT_LIMIT);
    }

    public static void checkRepo(String repo) {
        if (repo == null || !REPO.matcher(repo).matches()) {
            throw new GitHubException(0, "invalid repository name");
        }
        for (String half : repo.split("/")) {
            if (half.equals(".") || half.equals("..")) {
                throw new GitHubException(0, "invalid repository name");
            }
        }
    }

    public static long checkPositive(long value, String what) {
        if (value <= 0) {
            throw new GitHubException(0, "invalid " + what);
        }
        return value;
    }

    /** Each segment percent-encoded on its own; an empty, "." or ".." segment is refused. */
    static String encodePath(String path) {
        if (path == null) {
            throw new GitHubException(0, "invalid file path");
        }
        List<String> out = new ArrayList<>();
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new GitHubException(0, "invalid file path");
            }
            out.add(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return String.join("/", out);
    }
}
