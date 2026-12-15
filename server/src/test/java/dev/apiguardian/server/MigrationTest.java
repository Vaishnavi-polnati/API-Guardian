package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.server.entity.DetectedChange;
import dev.apiguardian.server.repository.DetectedChangeRepository;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** V2 on a database that already holds V1 data: new ids must start above the existing ones. */
class MigrationTest {

    @Test
    void changesSavedAfterV2NeverCollideWithRowsFromV1() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.start()) {
            var dataSource = new DriverManagerDataSource(postgres.getJdbcUrl("postgres", "postgres"), "postgres",
                    "postgres");
            Flyway.configure().dataSource(dataSource).target("1").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            jdbc.update("insert into projects(name) values ('p')");
            jdbc.update("insert into spec_versions(project_id, spec_hash, content) "
                    + "values (1, repeat('a', 64), 'x')");
            jdbc.update("insert into analysis_runs(project_id, base_version_id, head_version_id, status, fail_on) "
                    + "values (1, 1, 1, 'COMPLETED', 'BREAKING')");
            jdbc.update("insert into detected_changes(run_id, change_type, severity, message) "
                    + "select 1, 'PATH_REMOVED', 'BREAKING', 'm' from generate_series(1, 300)");
            long max = jdbc.queryForObject("select max(id) from detected_changes", Long.class);

            System.setProperty("spring.datasource.url", postgres.getJdbcUrl("postgres", "postgres"));
            System.setProperty("spring.datasource.username", "postgres");
            System.setProperty("spring.datasource.password", "postgres");
            try (ConfigurableApplicationContext context = SpringApplication.run(ServerApplication.class,
                    "--server.port=0", "--apiguardian.security.admin-key=test-admin-key-0123456789")) {
                Change change = new Change(ChangeType.valueOf("PATH_REMOVED"), Severity.BREAKING, null, null, "/x",
                        null, null, null, null, "m", List.of());
                List<DetectedChange> rows = new ArrayList<>();
                for (int i = 0; i < 120; i++) {
                    rows.add(new DetectedChange(1L, change));
                }
                context.getBean(DetectedChangeRepository.class).saveAll(rows);
                assertThat(jdbc.queryForObject("select min(id) from detected_changes where id > ?", Long.class, max))
                        .isEqualTo(max + 1);
                assertThat(jdbc.queryForObject("select count(*) from detected_changes", Long.class))
                        .isEqualTo(420L);
            } finally {
                System.clearProperty("spring.datasource.url");
                System.clearProperty("spring.datasource.username");
                System.clearProperty("spring.datasource.password");
            }
        }
    }

    /** V3 on V2 data: whole-endpoint duplicates the old constraint let through are merged, then NULLs deduplicate. */
    @Test
    void v3KeepsConsumerDataAndDeduplicatesNullFieldUsages() throws Exception {
        try (EmbeddedPostgres postgres = EmbeddedPostgres.start()) {
            var dataSource = new DriverManagerDataSource(postgres.getJdbcUrl("postgres", "postgres"), "postgres",
                    "postgres");
            Flyway.configure().dataSource(dataSource).target("2").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            jdbc.update("insert into projects(name) values ('p')");
            jdbc.update("insert into consumers(project_id, name) values (1, 'c')");
            jdbc.update("insert into consumer_usages(consumer_id, http_method, path, direction, field_path) values "
                    + "(1, 'GET', '/a', 'REQUEST', NULL), (1, 'GET', '/a', 'REQUEST', NULL), "
                    + "(1, 'GET', '/a', 'REQUEST', 'f'), (1, 'GET', '/b', 'RESPONSE', NULL)");

            Flyway.configure().dataSource(dataSource).load().migrate();

            assertThat(jdbc.queryForObject("select count(*) from consumer_usages", Long.class)).isEqualTo(3L);
            assertThat(jdbc.queryForObject("select min(id) from consumer_usages where field_path is null "
                    + "and path = '/a'", Long.class)).isEqualTo(1L); // the oldest survives
            jdbc.update("insert into consumer_usages(consumer_id, http_method, path) values (1, 'GET', '/c')");
            assertThatThrownBy(() -> jdbc.update(
                    "insert into consumer_usages(consumer_id, http_method, path) values (1, 'GET', '/c')"))
                    .hasMessageContaining("uq_consumer_usages");
            jdbc.update("insert into consumer_usages(consumer_id, http_method, path, direction) "
                    + "values (1, 'GET', '/c', 'REQUEST')"); // a direction makes it a different usage
        }
    }
}
