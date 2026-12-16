package dev.apiguardian.server.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Body size and rate limit. Runs after the CORS filter (so 413 and 429 carry the CORS headers) and after
 * ApiKeyFilter (so only a valid key gets a bucket). Not a bean: see SecurityConfig.
 */
public class LimitFilter extends OncePerRequestFilter {

    /** Above the 5 MB spec limit, because a request can hold two specs. */
    public static final int MAX_BODY_BYTES = 12 * 1024 * 1024;
    /** shortcut: one bucket per recent key, evicting the least recently used; an evicted caller starts fresh. */
    public static final int MAX_BUCKETS = 10_000;

    private final int perMinute;
    private final ObjectMapper json;
    private final Map<String, Bucket> buckets = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
            return size() > MAX_BUCKETS;
        }
    };

    public LimitFilter(int perMinute, ObjectMapper json) {
        if (perMinute < 1) {
            throw new IllegalStateException("apiguardian.rate-limit.per-minute must be at least 1");
        }
        this.perMinute = perMinute;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            tooLarge(request, response);
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String key = request.getHeader(ApiKeyFilter.HEADER);
        boolean authenticated = auth != null && auth.isAuthenticated() && key != null;
        if (authenticated && request.getRequestURI().startsWith("/api/")) {
            ConsumptionProbe probe = bucket(ApiKeys.hash(key)).tryConsumeAndReturnRemaining(1);
            if (!probe.isConsumed()) {
                response.setHeader("Retry-After", String.valueOf(Math.max(1,
                        Duration.ofNanos(probe.getNanosToWaitForRefill()).plusMillis(999).toSeconds())));
                SecurityConfig.write(json, request, response, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "Too many requests, retry later");
                return;
            }
        }
        if (!authenticated && (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null)) {
            // Anonymous callers: most are answered before any body is read (the webhook reads its own, capped), so
            // close instead of leaving Tomcat to wait for a client that keeps sending into a connection nobody reads
            response.setHeader("Connection", "close");
        }
        // Counted as it is read, for authenticated callers only: Tomcat may show a Content-Length next to chunked
        if (authenticated && (request.getContentLengthLong() < 0 || request.getHeader("Transfer-Encoding") != null)) {
            request = new Counted(request);
        }
        chain.doFilter(request, response);
    }

    public int buckets() {
        synchronized (buckets) {
            return buckets.size();
        }
    }

    private Bucket bucket(String id) {
        synchronized (buckets) {
            return buckets.computeIfAbsent(id, k -> Bucket.builder().addLimit(limit -> limit.capacity(perMinute)
                    .refillGreedy(perMinute, Duration.ofMinutes(1))).build());
        }
    }

    private void tooLarge(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Connection", "close"); // the body is not read, so the connection cannot be reused
        SecurityConfig.write(json, request, response, HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                "The request body is larger than 12 MB");
    }

    /** Thrown from the body stream once it passes the limit; GlobalExceptionHandler turns it into a 413. */
    public static final class BodyTooLargeException extends IOException {
        BodyTooLargeException() {
            super("The request body is larger than 12 MB");
        }
    }

    /** Counts what the controller reads; nothing is buffered. Form parameters are parsed by Tomcat, not here. */
    private static final class Counted extends HttpServletRequestWrapper {
        private ServletInputStream stream;

        Counted(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream == null) {
                stream = new Limited(super.getInputStream());
            }
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String charset = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    charset == null ? StandardCharsets.UTF_8 : Charset.forName(charset)));
        }
    }

    private static final class Limited extends ServletInputStream {
        private final ServletInputStream in;
        private long count;

        Limited(ServletInputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            add(b < 0 ? 0 : 1);
            return b;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            int n = in.read(buffer, off, len);
            add(Math.max(n, 0));
            return n;
        }

        private void add(int n) throws BodyTooLargeException {
            count += n;
            if (count > MAX_BODY_BYTES) {
                throw new BodyTooLargeException();
            }
        }

        @Override public boolean isFinished() {
            return in.isFinished();
        }

        @Override public boolean isReady() {
            return in.isReady();
        }

        @Override public void setReadListener(ReadListener listener) {
            in.setReadListener(listener);
        }
    }
}
