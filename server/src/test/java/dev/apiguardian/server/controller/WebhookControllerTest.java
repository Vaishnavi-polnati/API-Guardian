package dev.apiguardian.server.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.github.GitHubSettings;
import dev.apiguardian.server.github.WebhookService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.mock.web.MockHttpServletRequest;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
class WebhookControllerTest {

    static GitHubSettings settings(String secret) {
        return new GitHubSettings("http://127.0.0.1:1", "", "", "", secret, 5, 1);
    }

    @Test
    void emptySecretMeansNoSuchEndpointAndTheBodyIsNotRead() {
        WebhookService service = mock(WebhookService.class);
        WebhookController controller = new WebhookController(settings(" \n"), service, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhooks/github") {
            @Override
            public jakarta.servlet.ServletInputStream getInputStream() {
                throw new AssertionError("the body must not be read");
            }
        };

        assertThatThrownBy(() -> controller.receive(request, null, "ping")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status().value()).isEqualTo(404));
        verifyNoInteractions(service);
    }

    @Test
    void theSecretIsTrimmed() {
        assertThat(settings("secret\n").webhookSecret()).isEqualTo("secret");
    }

    @Test
    void withEveryReadPermitTakenTheAnswerIs503BeforeReadingAnything() {
        WebhookController controller = new WebhookController(settings("s"), mock(WebhookService.class),
                new ObjectMapper());
        assertThat(controller.readers.tryAcquire(8)).isTrue();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/webhooks/github") {
            @Override
            public jakarta.servlet.ServletInputStream getInputStream() {
                throw new AssertionError("the body must not be read");
            }
        };

        var response = controller.receive(request, "sha256=" + "0".repeat(64), "pull_request");

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        controller.readers.release(8);
        // a permit is released after every read: the next call reaches the signature check
        assertThatThrownBy(() -> controller.receive(new MockHttpServletRequest("POST", "/webhooks/github"),
                "sha256=" + "0".repeat(64), "pull_request")).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status().value()).isEqualTo(401));
        assertThat(controller.readers.availablePermits()).isEqualTo(8);
    }
}
