package dev.apiguardian.server.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Chooses the credential for a repository: GitHub App installation token, else the static token, else none. */
@Component
public class GitHubAuth {

    private static final int CACHE_SIZE = 1000;
    private static final long REFRESH_BEFORE_SECONDS = 300;

    private record CachedToken(String token, Instant expiresAt) {
    }

    private final GitHubSettings settings;
    private final GitHubHttp http;
    private final ObjectMapper json;
    private final Clock clock;
    private final PrivateKey key;
    private final Map<String, Long> installations = lru();
    private final Map<Long, CachedToken> tokens = lru();

    @Autowired
    public GitHubAuth(GitHubSettings settings, GitHubHttp http, ObjectMapper json) {
        this(settings, http, json, Clock.systemUTC());
    }

    GitHubAuth(GitHubSettings settings, GitHubHttp http, ObjectMapper json, Clock clock) {
        this.settings = settings;
        this.http = http;
        this.json = json;
        this.clock = clock;
        this.key = settings.appConfigured() ? parseKey(settings.privateKey()) : null;
    }

    public boolean appConfigured() {
        return settings.appConfigured();
    }

    public boolean configured() {
        return appConfigured() || !settings.token().isEmpty();
    }

    /** The bearer token for calls about repo; installationId is the one a webhook delivered, or null. */
    public String tokenFor(String repo, Long installationId) {
        if (appConfigured()) {
            GitHubClient.checkRepo(repo);
            long id = installationId != null ? GitHubClient.checkPositive(installationId, "installation id")
                    : installationOf(repo);
            try {
                return installationToken(id);
            } catch (GitHubException e) {
                // a reinstalled App has a new installation id: forget the looked-up one
                if (e.status() == 404 && installationId == null) {
                    synchronized (installations) {
                        installations.remove(repo);
                    }
                }
                throw e;
            }
        }
        if (!settings.token().isEmpty()) {
            return settings.token();
        }
        throw new GitHubException(0, "GitHub is not configured");
    }

    private long installationOf(String repo) {
        synchronized (installations) {
            Long cached = installations.get(repo);
            if (cached != null) {
                return cached;
            }
        }
        JsonNode answer = read(http.sendJson("GET", "/repos/" + repo + "/installation", jwt(), null,
                "looking up the installation"), "looking up the installation");
        long id = answer.path("id").asLong(0);
        if (id <= 0) {
            throw new GitHubException(200, "GitHub sent an unreadable answer for looking up the installation");
        }
        synchronized (installations) {
            installations.put(repo, id);
        }
        return id;
    }

    private String installationToken(long installation) {
        Instant now = clock.instant();
        synchronized (tokens) {
            CachedToken cached = tokens.get(installation);
            if (cached != null && now.isBefore(cached.expiresAt().minusSeconds(REFRESH_BEFORE_SECONDS))) {
                return cached.token();
            }
        }
        // two callers may both get here and both fetch: harmless
        JsonNode answer = read(http.sendJson("POST", "/app/installations/" + installation + "/access_tokens", jwt(),
                null, "requesting an installation token"), "requesting an installation token");
        String token = answer.path("token").asText("");
        Instant expires;
        try {
            expires = Instant.parse(answer.path("expires_at").asText(""));
        } catch (RuntimeException e) {
            expires = null;
        }
        if (token.isEmpty() || expires == null) {
            throw new GitHubException(201, "GitHub sent an unreadable answer for requesting an installation token");
        }
        synchronized (tokens) {
            tokens.put(installation, new CachedToken(token, expires));
        }
        return token;
    }

    private JsonNode read(GitHubHttp.Response response, String what) {
        try {
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new GitHubException(response.status(), "GitHub sent an unreadable answer for " + what);
        }
    }

    /** RS256 app JWT; iat is 60 s back for clock drift, exp 9 minutes ahead (GitHub allows 10). */
    String jwt() {
        long now = clock.instant().getEpochSecond();
        try {
            String header = b64("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String claims = b64(json.writeValueAsBytes(Map.of("iss", settings.appId(), "iat", now - 60,
                    "exp", now + 540)));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update((header + "." + claims).getBytes(StandardCharsets.US_ASCII));
            return header + "." + claims + "." + b64(signature.sign());
        } catch (IOException | GeneralSecurityException e) {
            throw new GitHubException(0, "GitHub App JWT could not be signed");
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** PKCS#8 or PKCS#1 PEM, real or literal "\n" line breaks. The message never contains the key. */
    static PrivateKey parseKey(String pem) {
        try {
            String text = pem.replace("\\r\\n", "\n").replace("\\n", "\n").trim();
            boolean pkcs1 = text.contains("BEGIN RSA PRIVATE KEY");
            String body = text.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(body);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs1 ? wrap(der) : der));
        } catch (RuntimeException | GeneralSecurityException e) {
            throw new IllegalStateException("apiguardian.github.private-key is not a valid RSA private key (PEM, PKCS#1 or PKCS#8)");
        }
    }

    /** PKCS#1 RSAPrivateKey into a PKCS#8 PrivateKeyInfo: SEQUENCE { 0, SEQUENCE { rsaEncryption, NULL }, OCTET STRING }. */
    private static byte[] wrap(byte[] pkcs1) {
        byte[] algorithm = {0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01,
                0x01, 0x01, 0x05, 0x00};
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        inner.writeBytes(new byte[]{0x02, 0x01, 0x00});
        inner.writeBytes(algorithm);
        inner.write(0x04);
        writeLength(inner, pkcs1.length);
        inner.writeBytes(pkcs1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x30);
        writeLength(out, inner.size());
        out.writeBytes(inner.toByteArray());
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 128) {
            out.write(length);
        } else if (length < 256) {
            out.write(0x81);
            out.write(length);
        } else if (length < 65536) {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length);
        } else {
            out.write(0x83);
            out.write(length >> 16);
            out.write(length >> 8);
            out.write(length);
        }
    }

    private static <K, V> Map<K, V> lru() {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > CACHE_SIZE;
            }
        };
    }
}
