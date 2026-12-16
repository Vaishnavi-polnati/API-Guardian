package dev.apiguardian.server.github;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The apiguardian.github.* settings, validated at startup. toString never shows secrets. */
@Component
public class GitHubSettings {

    private final String apiUrl;
    private final String token;
    private final String appId;
    private final String privateKey;
    private final String webhookSecret;
    private final int queueCapacity;
    private final int executorThreads;

    public GitHubSettings(@Value("${apiguardian.github.api-url}") String apiUrl,
                          @Value("${apiguardian.github.token:}") String token,
                          @Value("${apiguardian.github.app-id:}") String appId,
                          @Value("${apiguardian.github.private-key:}") String privateKey,
                          @Value("${apiguardian.github.webhook-secret:}") String webhookSecret,
                          @Value("${apiguardian.github.queue-capacity}") int queueCapacity,
                          @Value("${apiguardian.analysis.executor-threads}") int executorThreads) {
        if (executorThreads < 1) {
            throw new IllegalStateException("apiguardian.analysis.executor-threads must be at least 1");
        }
        if (queueCapacity < 1) {
            throw new IllegalStateException("apiguardian.github.queue-capacity must be at least 1");
        }
        if (appId.isBlank() != privateKey.isBlank()) {
            throw new IllegalStateException(
                    "apiguardian.github.app-id and apiguardian.github.private-key must be set together");
        }
        this.apiUrl = apiUrl.endsWith("/") ? apiUrl.substring(0, apiUrl.length() - 1) : apiUrl;
        this.token = token.trim();
        this.appId = appId.trim();
        this.privateKey = privateKey;
        this.webhookSecret = webhookSecret.trim(); // a secret pasted with a trailing newline
        this.queueCapacity = queueCapacity;
        this.executorThreads = executorThreads;
    }

    public String apiUrl() {
        return apiUrl;
    }

    public String token() {
        return token;
    }

    public String appId() {
        return appId;
    }

    public String privateKey() {
        return privateKey;
    }

    public String webhookSecret() {
        return webhookSecret;
    }

    public int queueCapacity() {
        return queueCapacity;
    }

    public int executorThreads() {
        return executorThreads;
    }

    public boolean appConfigured() {
        return !appId.isEmpty();
    }

    @Override
    public String toString() {
        return "GitHubSettings[apiUrl=" + apiUrl + ", app=" + appConfigured() + ", token=" + !token.isEmpty() + "]";
    }
}
