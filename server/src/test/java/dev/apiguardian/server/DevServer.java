package dev.apiguardian.server;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

/**
 * Runs the server without Docker or an installed PostgreSQL: {@code mvn -pl server spring-boot:test-run}.
 * The data lives in a temporary directory and is lost on exit. The admin key comes from APIGUARDIAN_ADMIN_KEY.
 */
public class DevServer {

    public static void main(String[] args) throws Exception {
        EmbeddedPostgres postgres = EmbeddedPostgres.start();
        System.out.println("Embedded PostgreSQL: " + postgres.getJdbcUrl("postgres", "postgres"));
        // system properties beat application.yml (default properties would not)
        System.setProperty("spring.datasource.url", postgres.getJdbcUrl("postgres", "postgres"));
        System.setProperty("spring.datasource.username", "postgres");
        System.setProperty("spring.datasource.password", "postgres");
        SpringApplication.run(ServerApplication.class, args);
    }
}
