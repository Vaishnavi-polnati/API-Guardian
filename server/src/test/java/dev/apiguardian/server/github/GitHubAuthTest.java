package dev.apiguardian.server.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import dev.apiguardian.server.FakeGitHub;
import dev.apiguardian.server.FakeGitHub.Reply;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(value = 60, unit = TimeUnit.SECONDS)
class GitHubAuthTest {

    static final KeyPair PAIR = newPair();

    static class Ticking extends Clock {
        Instant now = Instant.parse("2030-01-01T00:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    FakeGitHub fake;
    Ticking clock = new Ticking();

    static KeyPair newPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void start() {
        fake = new FakeGitHub();
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    GitHubAuth app(String pem) {
        GitHubSettings settings = new GitHubSettings(fake.url(), "", "4242", pem, "", 50, 4);
        return new GitHubAuth(settings, new GitHubHttp(settings), GitHubClientTest.JSON, clock);
    }

    static String pkcs8() {
        return pem("PRIVATE KEY", PAIR.getPrivate().getEncoded());
    }

    static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    @Test
    void jwtHasTheRightShapeAndTheSignatureVerifies() throws Exception {
        String[] parts = app(pkcs8()).jwt().split("\\.");

        assertThat(parts).hasSize(3);
        JsonNode header = GitHubClientTest.JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
        JsonNode claims = GitHubClientTest.JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        assertThat(header.toString()).isEqualTo("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        assertThat(claims.get("iss").asText()).isEqualTo("4242");
        long now = clock.now.getEpochSecond();
        assertThat(claims.get("iat").asLong()).isEqualTo(now - 60);
        assertThat(claims.get("exp").asLong()).isEqualTo(now + 540);
        assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isLessThanOrEqualTo(600);
        assertThat(parts[2]).doesNotContain("=").doesNotContain("+").doesNotContain("/");
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(PAIR.getPublic());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }

    @Test
    void pkcs1AndEscapedNewlineKeysAreAccepted() {
        byte[] pkcs8 = PAIR.getPrivate().getEncoded();
        byte[] pkcs1 = Arrays.copyOfRange(pkcs8, 26, pkcs8.length); // fixed 26-byte PrivateKeyInfo header for RSA-2048
        String one = pem("RSA PRIVATE KEY", pkcs1);
        assertThat(app(one).jwt()).isEqualTo(app(pkcs8()).jwt());
        assertThat(app(one.replace("\n", "\\n")).jwt()).isEqualTo(app(pkcs8()).jwt());
        assertThat(app(pkcs8().replace("\n", "\\n")).jwt()).isNotEmpty();
    }

    @Test
    void installationIsLookedUpOnceAndTheTokenIsCachedUntilFiveMinutesBeforeExpiry() {
        fake.script("GET /repos/o/r/installation", Reply.json("{\"id\":99}"));
        fake.script("POST /app/installations/99/access_tokens",
                Reply.of(201, "{\"token\":\"t1\",\"expires_at\":\"2030-01-01T01:00:00Z\"}"),
                Reply.of(201, "{\"token\":\"t2\",\"expires_at\":\"2030-01-01T02:00:00Z\"}"));
        GitHubAuth auth = app(pkcs8());

        assertThat(auth.tokenFor("o/r", null)).isEqualTo("t1");
        clock.now = clock.now.plus(Duration.ofMinutes(54));
        assertThat(auth.tokenFor("o/r", null)).isEqualTo("t1");
        clock.now = clock.now.plus(Duration.ofMinutes(2)); // 4 minutes left: refresh
        assertThat(auth.tokenFor("o/r", null)).isEqualTo("t2");

        assertThat(fake.requests("GET", "/repos/o/r/installation")).hasSize(1);
        assertThat(fake.requests("POST", "/app/installations/99")).hasSize(2);
        assertThat(fake.requests("GET", "/").get(0).headers().get("authorization")).startsWith("Bearer ey");
    }

    @Test
    void aReinstalledAppRecoversAfterTheStaleInstallationIsForgotten() {
        fake.script("GET /repos/o/r/installation", Reply.json("{\"id\":1}"), Reply.json("{\"id\":2}"));
        fake.script("POST /app/installations/1/access_tokens", Reply.of(404, "{}"));
        fake.script("POST /app/installations/2/access_tokens",
                Reply.of(201, "{\"token\":\"t2\",\"expires_at\":\"2030-01-01T01:00:00Z\"}"));
        GitHubAuth auth = app(pkcs8());

        assertThatThrownBy(() -> auth.tokenFor("o/r", null)).isInstanceOf(GitHubException.class);
        assertThat(auth.tokenFor("o/r", null)).isEqualTo("t2");
    }

    @Test
    void windowsLineEndingsInASingleLineKeyAreAccepted() {
        assertThat(app(pkcs8().replace("\n", "\\r\\n")).jwt()).isNotEmpty();
        assertThatThrownBy(() -> app("-----BEGIN PRIVATE KEY-----\n!!!SECRETSECRET!!!\n-----END PRIVATE KEY-----"))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRETSECRET"));
    }

    @Test
    void aGivenInstallationSkipsTheLookup() {
        fake.script("POST /app/installations/5/access_tokens",
                Reply.of(201, "{\"token\":\"t\",\"expires_at\":\"2030-01-01T01:00:00Z\"}"));
        assertThat(app(pkcs8()).tokenFor("o/r", 5L)).isEqualTo("t");
        assertThat(fake.requests()).hasSize(1);
        assertThatThrownBy(() -> app(pkcs8()).tokenFor("o/r", 0L)).isInstanceOf(GitHubException.class);
    }

    @Test
    void failuresCarryNoBodyOrKey() {
        fake.script("GET /repos/o/r/installation", Reply.of(404, "{\"message\":\"LEAK\"}"));
        assertThatThrownBy(() -> app(pkcs8()).tokenFor("o/r", null)).isInstanceOf(GitHubException.class)
                .hasMessage("GitHub answered 404 for looking up the installation");
        fake.script("GET /repos/o/r/installation", Reply.json("{\"id\":9}"));
        fake.script("POST /app/installations/9/access_tokens", Reply.of(201, "not json LEAK"));
        assertThatThrownBy(() -> app(pkcs8()).tokenFor("o/r", null)).isInstanceOf(GitHubException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("LEAK"));
    }

    @Test
    void staticTokenIsUsedWithoutAnApp() {
        GitHubSettings settings = new GitHubSettings(fake.url(), " tok ", "", "", "", 50, 4);
        GitHubAuth auth = new GitHubAuth(settings, new GitHubHttp(settings), GitHubClientTest.JSON);
        assertThat(auth.configured()).isTrue();
        assertThat(auth.appConfigured()).isFalse();
        assertThat(auth.tokenFor("o/r", 5L)).isEqualTo("tok");
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void nothingConfiguredThrows() {
        GitHubSettings settings = new GitHubSettings(fake.url(), "", "", "", "", 50, 4);
        GitHubAuth auth = new GitHubAuth(settings, new GitHubHttp(settings), GitHubClientTest.JSON);
        assertThat(auth.configured()).isFalse();
        assertThatThrownBy(() -> auth.tokenFor("o/r", null)).isInstanceOf(GitHubException.class)
                .hasMessage("GitHub is not configured");
    }

    @Test
    void startupValidation() {
        assertThatThrownBy(() -> new GitHubSettings("http://x", "", "1", "", "", 50, 4))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("together");
        assertThatThrownBy(() -> new GitHubSettings("http://x", "", "", pkcs8(), "", 50, 4))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("together");
        assertThatThrownBy(() -> new GitHubSettings("http://x", "", "", "", "", 0, 4))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("queue-capacity");
        assertThatThrownBy(() -> new GitHubSettings("http://x", "", "", "", "", 50, 0))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("executor-threads");
        String garbage = "-----BEGIN PRIVATE KEY-----\nSECRETSECRET\n-----END PRIVATE KEY-----";
        assertThatThrownBy(() -> app(garbage)).isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRETSECRET"));
    }
}
