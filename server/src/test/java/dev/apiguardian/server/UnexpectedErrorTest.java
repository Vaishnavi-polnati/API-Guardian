package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import dev.apiguardian.server.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class UnexpectedErrorTest {

    @RestController
    static class Failing {
        @GetMapping("/boom")
        String boom() {
            throw new IllegalStateException("SELECT secret FROM somewhere");
        }
    }

    @Test
    void a500CarriesAFixedMessageOnly() throws Exception {
        Logger log = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        log.setLevel(Level.OFF); // the expected stack trace would clutter the test output
        try {
            String body = MockMvcBuilders.standaloneSetup(new Failing())
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .build()
                    .perform(get("/boom"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.error").value("INTERNAL_ERROR"))
                    .andExpect(jsonPath("$.message").value("Unexpected server error"))
                    .andReturn().getResponse().getContentAsString();

            assertThat(body).doesNotContain("secret", "IllegalStateException");
        } finally {
            log.setLevel(null);
        }
    }
}
