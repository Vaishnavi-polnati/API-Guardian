package dev.apiguardian.server.github;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class WebhookSignatureTest {

    // RFC 4231-style vector computed once with the same algorithm; the test pins our output format
    static final byte[] BODY = "Hello, World!".getBytes(StandardCharsets.UTF_8);

    static String header(String secret) {
        return "sha256=" + HexFormat.of().formatHex(WebhookSignature.hmac(secret, BODY));
    }

    @Test
    void acceptsTheRightSignatureInEitherCase() {
        String header = header("It's a Secret to Everybody");
        assertThat(WebhookSignature.valid("It's a Secret to Everybody", BODY, header)).isTrue();
        assertThat(WebhookSignature.valid("It's a Secret to Everybody", BODY,
                "sha256=" + header.substring(7).toUpperCase())).isTrue();
        assertThat(header).isEqualTo("sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17");
    }

    @Test
    void rejectsEverythingElseWithoutThrowing() {
        String header = header("s");
        assertThat(WebhookSignature.valid("other", BODY, header)).isFalse();
        assertThat(WebhookSignature.valid("s", "x".getBytes(StandardCharsets.UTF_8), header)).isFalse();
        assertThat(WebhookSignature.valid("", BODY, header)).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, null)).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, "")).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, header.substring(7))).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, header + "0")).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, "sha256=" + "g".repeat(64))).isFalse();
        assertThat(WebhookSignature.valid("s", BODY, "sha1=" + header.substring(7) + "000000")).isFalse();
    }
}
