package dev.apiguardian.server;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** One embedded PostgreSQL per JVM; its own shutdown hook stops it. */
@SpringBootTest(properties = "apiguardian.rate-limit.per-minute=1000000") // one admin key for the whole suite; LimitsTest lowers it
@AutoConfigureMockMvc
abstract class IntegrationTest {

    static final String ADMIN_KEY = "test-admin-key-0123456789";

    private static final EmbeddedPostgres POSTGRES = start();

    private static EmbeddedPostgres start() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("apiguardian.security.admin-key", () -> ADMIN_KEY);
    }
}
