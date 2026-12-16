package dev.apiguardian.server.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.exception.ApiError;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.github.GitHubClient;
import dev.apiguardian.server.github.GitHubException;
import dev.apiguardian.server.github.GitHubSettings;
import dev.apiguardian.server.github.WebhookService;
import dev.apiguardian.server.github.WebhookSignature;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** GitHub's webhook. Anonymous: the signature over the raw body is the only authentication. */
@RestController
public class WebhookController {

    static final int MAX_BODY = 1024 * 1024;
    private static final Set<String> ACTIONS = Set.of("opened", "reopened", "synchronize", "ready_for_review");

    /** Anonymous callers may hold a worker while they trickle a body: at most 8 reads at once, none waits. */
    final Semaphore readers = new Semaphore(8);
    private final GitHubSettings settings;
    private final WebhookService webhooks;
    private final ObjectMapper json;

    public WebhookController(GitHubSettings settings, WebhookService webhooks, ObjectMapper json) {
        this.settings = settings;
        this.webhooks = webhooks;
        this.json = json;
    }

    @PostMapping("/webhooks/github")
    public ResponseEntity<Object> receive(HttpServletRequest request,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Event", required = false) String event) {
        if (settings.webhookSecret().isEmpty()) {
            throw ApiException.notFound("No such endpoint");
        }
        byte[] body;
        if (!readers.tryAcquire()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "5")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(ApiError.of(503, "SERVICE_UNAVAILABLE", "Too many webhook deliveries are being read, retry shortly",
                            request.getRequestURI()));
        }
        try {
            body = read(request);
        } finally {
            readers.release();
        }
        if (!WebhookSignature.valid(settings.webhookSecret(), body, signature)) {
            throw ApiException.unauthorized("Invalid webhook signature");
        }
        if ("ping".equals(event)) {
            return status(HttpStatus.OK, "pong");
        }
        if (!"pull_request".equals(event)) {
            return status(HttpStatus.OK, "ignored");
        }
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (IOException e) {
            throw ApiException.validation("The webhook body is not valid JSON");
        }
        if (!root.isObject()) {
            throw ApiException.validation("The webhook body is not valid JSON");
        }
        if (!ACTIONS.contains(root.path("action").asText(""))) {
            return status(HttpStatus.OK, "ignored");
        }
        JsonNode pr = root.path("pull_request");
        WebhookService.PullRequest parsed = parse(root, pr);
        int queued = webhooks.handle(parsed).queued();
        if (queued == 0) {
            return status(HttpStatus.OK, "ignored");
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("status", "queued", "projects", queued));
    }

    private static WebhookService.PullRequest parse(JsonNode root, JsonNode pr) {
        try {
            String repo = text(root.path("repository"), "full_name");
            GitHubClient.checkRepo(repo);
            String baseSha = text(pr.path("base"), "sha");
            String headSha = text(pr.path("head"), "sha");
            GitHubClient.checkSha(baseSha);
            GitHubClient.checkSha(headSha);
            String ref = text(pr.path("head"), "ref");
            if (ref.isBlank() || ref.length() > 200 || ref.indexOf('\0') >= 0) {
                throw ApiException.validation("The webhook has an invalid branch");
            }
            JsonNode number = root.path("number");
            if (!number.isIntegralNumber() || !number.canConvertToInt() || number.asInt() <= 0) {
                throw ApiException.validation("The webhook has an invalid pull request number");
            }
            Long installation = null;
            JsonNode id = root.path("installation").path("id");
            if (!id.isMissingNode() && !id.isNull()) {
                if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0) {
                    throw ApiException.validation("The webhook has an invalid installation id");
                }
                installation = id.asLong();
            }
            return new WebhookService.PullRequest(repo, number.asInt(), baseSha, headSha, ref, installation);
        } catch (GitHubException e) {
            throw ApiException.validation("The webhook is not valid: " + e.getMessage());
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }

    /** At most MAX_BODY bytes are read; an oversize declared length is refused before reading anything. */
    private static byte[] read(HttpServletRequest request) {
        if (request.getContentLengthLong() > MAX_BODY) {
            throw ApiException.payloadTooLarge("The webhook body is larger than 1 MiB");
        }
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) { // chunked, or a lying Content-Length
                throw ApiException.payloadTooLarge("The webhook body is larger than 1 MiB");
            }
            return body;
        } catch (IOException e) {
            throw ApiException.validation("The webhook body could not be read");
        }
    }

    private static ResponseEntity<Object> status(HttpStatus http, String status) {
        return ResponseEntity.status(http).body(Map.of("status", status));
    }
}
