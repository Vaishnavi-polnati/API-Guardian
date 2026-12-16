package dev.apiguardian.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * A GitHub on a free local port. Scripted replies per "METHOD /raw/path" (the last one repeats), or a handler
 * per path; every request is recorded. Unscripted paths answer 404. Close it: it owns a server and its threads.
 */
public class FakeGitHub implements AutoCloseable {

    public record Request(String method, String path, String query, Map<String, String> headers, String body) {
    }

    public record Reply(int status, String body, boolean hang, boolean stall) {
        public static Reply of(int status, String body) {
            return new Reply(status, body, false, false);
        }

        public static Reply json(String body) {
            return new Reply(200, body, false, false);
        }

        public static Reply hung() {
            return new Reply(200, "", true, false);
        }

        /** Headers and the first bytes of the body, then silence. */
        public static Reply stalled() {
            return new Reply(200, "partial", false, true);
        }
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Deque<Reply>> scripts = new ConcurrentHashMap<>();
    private final Map<String, Function<Request, Reply>> handlers = new ConcurrentHashMap<>();
    private final CountDownLatch released = new CountDownLatch(1);

    public FakeGitHub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-github");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public FakeGitHub script(String methodAndPath, Reply... replies) {
        scripts.put(methodAndPath, new ArrayDeque<>(List.of(replies)));
        return this;
    }

    public FakeGitHub handle(String methodAndPath, Function<Request, Reply> handler) {
        handlers.put(methodAndPath, handler);
        return this;
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    public List<Request> requests(String method, String pathPrefix) {
        return requests.stream().filter(r -> r.method().equals(method) && r.path().startsWith(pathPrefix)).toList();
    }

    public void reset() {
        requests.clear();
        scripts.clear();
        handlers.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getRawPath();
            Map<String, String> headers = new ConcurrentHashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
            Request request = new Request(exchange.getRequestMethod(), path, exchange.getRequestURI().getRawQuery(),
                    headers, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            requests.add(request);
            String key = request.method() + " " + path;
            Reply reply = Reply.of(404, "{}");
            Function<Request, Reply> handler = handlers.get(key);
            Deque<Reply> script = scripts.get(key);
            if (handler != null) {
                reply = handler.apply(request);
            } else if (script != null) {
                synchronized (script) {
                    reply = script.size() > 1 ? script.poll() : script.peek();
                }
            }
            if (reply.hang()) {
                try {
                    released.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            if (reply.stall()) {
                byte[] part = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), part.length + 1000);
                exchange.getResponseBody().write(part);
                exchange.getResponseBody().flush();
                try {
                    released.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            String text = reply.body();
            if (reply.status() >= 300 && reply.status() < 400) { // for a redirect the body is the Location
                exchange.getResponseHeaders().add("Location", text);
                text = "";
            }
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
        }
    }

    @Override
    public void close() {
        released.countDown();
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }
}
