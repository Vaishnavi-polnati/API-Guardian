package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/** The real Tomcat, with raw sockets: MockMvc cannot send chunked bodies or conflicting headers. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "apiguardian.rate-limit.per-minute=1000000")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class LimitsHttpTest extends IntegrationTest {

    private static final int CHUNK = 64 * 1024;
    private static final int TOTAL = 13 * 1024 * 1024;

    @Value("${local.server.port}") int port;

    @Test
    void chunkedOversizeBodyWithAValidKeyIs413Json() throws Exception {
        String reply = send("X-API-Key: " + ADMIN_KEY + "\r\n", TOTAL);
        assertThat(reply).startsWith("HTTP/1.1 413").contains("\"error\":\"PAYLOAD_TOO_LARGE\"");
    }

    @Test
    void chunkedWithAConflictingSmallContentLengthIsStillCounted() throws Exception {
        String reply = send("X-API-Key: " + ADMIN_KEY + "\r\nContent-Length: 5\r\n", TOTAL);
        // Tomcat decides what this is; whichever way, a 13 MB body is never accepted
        assertThat(reply).startsWith("HTTP/1.1 413"); // Tomcat ignores the Content-Length when chunked
    }

    @Test
    void chunkedBodyWithoutAKeyIs401AndIsNotReadToTheEnd() throws Exception {
        long start = System.nanoTime();
        String reply = send("", TOTAL);
        assertThat(reply).startsWith("HTTP/1.1 401");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));

        assertThat(send("X-API-Key: random-key\r\n", TOTAL)).startsWith("HTTP/1.1 401");
    }

    @Test
    void anonymousChunkedFormPutIsNotReadBeforeTheFilters() throws Exception {
        // Boot's FormContentFilter would read a PUT form body into memory before Security answers 401.
        // The server stops reading once it has answered, so the client cannot finish sending 13 MB.
        boolean[] finished = new boolean[1];
        String reply = send("PUT", "/api/v1/projects/1", "application/x-www-form-urlencoded", "", TOTAL, finished);
        assertThat(reply).startsWith("HTTP/1.1 401");
        assertThat(finished[0]).as("the whole body was consumed").isFalse();
    }

    private String send(String extraHeaders, int bodyBytes) throws Exception {
        return send("POST", "/api/v1/projects", "application/json", extraHeaders, bodyBytes, new boolean[1]);
    }

    /** Sends a chunked body of the given size; returns the whole response, read while the body is still sent. */
    private String send(String method, String path, String type, String extraHeaders, int bodyBytes,
                        boolean[] finished) throws Exception {
        Socket socket = new Socket();
        // a blocked write cannot time out, so a watchdog closes the socket: no test can hang the build
        Timer watchdog = new Timer(true);
        watchdog.schedule(new TimerTask() {
            @Override public void run() {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // closing is the point
                }
            }
        }, 60_000);
        try (socket) {
            socket.connect(new java.net.InetSocketAddress("localhost", port), 5_000);
            socket.setSoTimeout(20_000);
            InputStream in = socket.getInputStream();
            CompletableFuture<String> reply = CompletableFuture.supplyAsync(() -> {
                try {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) != -1 && out.size() < 1 << 20; ) {
                        out.write(buffer, 0, n);
                    }
                    return out.toString(StandardCharsets.UTF_8);
                } catch (IOException e) {
                    return "read failed: " + e;
                }
            });
            OutputStream out = socket.getOutputStream();
            out.write((method + " " + path + " HTTP/1.1\r\nHost: localhost\r\n" + extraHeaders
                    + "Content-Type: " + type + "\r\nTransfer-Encoding: chunked\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = new byte[CHUNK];
            java.util.Arrays.fill(chunk, (byte) ' ');
            try {
                for (int sent = 0; sent < bodyBytes; sent += CHUNK) {
                    out.write((Integer.toHexString(CHUNK) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(chunk);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                }
                out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                finished[0] = true;
            } catch (IOException e) {
                // the server answered and closed before the end of the body: that is the point
            }
            return reply.get(30, TimeUnit.SECONDS);
        } finally {
            watchdog.cancel();
        }
    }
}
