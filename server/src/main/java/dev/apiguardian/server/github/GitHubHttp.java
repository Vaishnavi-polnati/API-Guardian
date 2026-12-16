package dev.apiguardian.server.github;

import java.nio.ByteBuffer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** The one place that talks HTTP to GitHub: fixed headers, timeouts, a size cap, fixed error messages. */
@Component
public class GitHubHttp {

    public static final String JSON = "application/vnd.github+json";
    private static final int MAX_JSON_BYTES = 16 * 1024 * 1024;

    public record Response(int status, byte[] body) {
    }

    private final HttpClient client;
    private final String base;
    private final Duration readTimeout;

    @Autowired
    public GitHubHttp(GitHubSettings settings) {
        this(settings, Duration.ofSeconds(5), Duration.ofSeconds(15));
    }

    GitHubHttp(GitHubSettings settings, Duration connectTimeout, Duration readTimeout) {
        this.base = settings.apiUrl();
        this.readTimeout = readTimeout;
        // redirects stay off (the default): a token must never follow a Location header
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
    }

    /** Throws GitHubException on a non-2xx answer (a 404 is returned when notFoundOk) or an I/O failure. */
    public Response send(String method, String path, String bearer, String accept, String jsonBody, int maxBytes,
                         boolean notFoundOk, String what) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(readTimeout)
                .header("Authorization", "Bearer " + bearer)
                .header("Accept", accept)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "api-guardian");
        if (jsonBody == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(jsonBody));
        }
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request.build(), info -> {
            int status = info.statusCode();
            // bodies of errors are never read; a 404 is expected only when notFoundOk
            return status >= 200 && status <= 299 ? new Capped(maxBytes)
                    : HttpResponse.BodySubscribers.replacing(new byte[0]);
        });
        try {
            // HttpRequest.timeout covers only the headers; this bounds a body that stalls half way
            HttpResponse<byte[]> response = future.get(readTimeout.toMillis() + 1000, TimeUnit.MILLISECONDS);
            int status = response.statusCode();
            if (status == 404 && notFoundOk) {
                return new Response(404, new byte[0]);
            }
            if (status < 200 || status > 299) {
                throw new GitHubException(status, "GitHub answered " + status + " for " + what);
            }
            return new Response(status, response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new GitHubException(0, "GitHub timed out for " + what);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof TooBig) {
                throw new GitHubException(200, "response for " + what + " is larger than the limit");
            }
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new GitHubException(0, "GitHub timed out for " + what);
            }
            throw new GitHubException(0, "GitHub could not be reached for " + what);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new GitHubException(0, "GitHub call interrupted for " + what);
        }
    }

    private static final class TooBig extends RuntimeException {
        TooBig() {
            super(null, null, false, false);
        }
    }

    /** Collects the body but aborts the transfer as soon as it passes the cap. */
    private static final class Capped implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> inner = HttpResponse.BodySubscribers.ofByteArray();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final int max;
        private long seen;
        private boolean over;
        private Flow.Subscription subscription;

        Capped(int max) {
            this.max = max;
            inner.getBody().whenComplete((body, error) -> {
                if (error != null) {
                    result.completeExceptionally(error);
                } else {
                    result.complete(body);
                }
            });
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            inner.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (over) {
                return;
            }
            for (ByteBuffer item : items) {
                seen += item.remaining();
            }
            if (seen > max) {
                over = true;
                subscription.cancel();
                result.completeExceptionally(new TooBig());
                return;
            }
            inner.onNext(items);
        }

        @Override
        public void onError(Throwable error) {
            if (!over) {
                inner.onError(error);
            }
        }

        @Override
        public void onComplete() {
            if (!over) {
                inner.onComplete();
            }
        }
    }

    public Response sendJson(String method, String path, String bearer, String jsonBody, String what) {
        return send(method, path, bearer, JSON, jsonBody, MAX_JSON_BYTES, false, what);
    }
}
