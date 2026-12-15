package dev.apiguardian.server.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Project key format and hashing, and the check for the configured admin key. */
@Component
public class ApiKeys {

    private static final int MIN_ADMIN_KEY_LENGTH = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] adminDigest;

    public ApiKeys(@Value("${apiguardian.security.admin-key:}") String adminKey) {
        if (!adminKey.isBlank() && adminKey.length() < MIN_ADMIN_KEY_LENGTH) {
            throw new IllegalStateException(
                    "apiguardian.security.admin-key must be at least " + MIN_ADMIN_KEY_LENGTH + " characters");
        }
        this.adminDigest = adminKey.isBlank() ? null : sha256(adminKey);
    }

    public boolean isAdmin(String key) {
        // digests have equal length, so the comparison time says nothing about the key
        return adminDigest != null && MessageDigest.isEqual(adminDigest, sha256(key));
    }

    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "ag_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String key) {
        return HexFormat.of().formatHex(sha256(key));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
