package dev.apiguardian.server;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base for tests of the GitHub features: one cached Spring context in App mode, GitHub faked at FAKE.url(),
 * a test RSA key generated at startup, a webhook secret and a small executor. Extend this, do not add
 * properties of your own, so every GitHub test shares the context.
 */
abstract class GitHubIntegrationTest extends IntegrationTest {

    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final FakeGitHub FAKE = new FakeGitHub();
    static final KeyPair APP_KEY = generateKey();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(FAKE::close));
    }

    private static KeyPair generateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String pem(KeyPair pair) {
        return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes())
                .encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
    }

    @DynamicPropertySource
    static void github(DynamicPropertyRegistry registry) {
        registry.add("apiguardian.github.api-url", FAKE::url);
        registry.add("apiguardian.github.app-id", () -> "12345");
        registry.add("apiguardian.github.private-key", () -> pem(APP_KEY));
        registry.add("apiguardian.github.webhook-secret", () -> WEBHOOK_SECRET);
        registry.add("apiguardian.github.queue-capacity", () -> "5");
        registry.add("apiguardian.analysis.executor-threads", () -> "2");
    }

    /** A clean fake with the App endpoints answered; tokens are cached in the context, so these may go unused. */
    @BeforeEach
    void resetFake() {
        FAKE.reset();
        FAKE.script("GET /repos/octo/api/installation", FakeGitHub.Reply.json("{\"id\":777}"));
        FAKE.script("POST /app/installations/777/access_tokens", FakeGitHub.Reply.of(201,
                "{\"token\":\"ghs_test\",\"expires_at\":\"2099-01-01T00:00:00Z\"}"));
    }
}
