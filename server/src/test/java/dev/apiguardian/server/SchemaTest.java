package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.apiguardian.core.FailOn;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.ApiKey;
import dev.apiguardian.server.entity.DetectedChange;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.entity.SpecVersion;
import dev.apiguardian.server.repository.AnalysisRunRepository;
import dev.apiguardian.server.repository.ApiKeyRepository;
import dev.apiguardian.server.repository.DetectedChangeRepository;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.repository.SpecVersionRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

class SchemaTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProjectRepository projects;
    @Autowired ApiKeyRepository apiKeys;
    @Autowired SpecVersionRepository specs;
    @Autowired AnalysisRunRepository runs;
    @Autowired DetectedChangeRepository changes;

    @Test
    void createsAllTables() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class);
        assertThat(tables).contains("projects", "spec_versions", "consumers", "consumer_usages",
                "analysis_runs", "detected_changes", "api_keys");
    }

    @Test
    void savedRecordsRoundTrip() {
        Project project = projects.save(new Project(unique()));
        SpecVersion base = spec(project, "a");
        AnalysisRun run = new AnalysisRun(project.getId(), base.getId(), spec(project, "b").getId(), 7, FailOn.RISKY);
        run.setStatus(AnalysisRun.Status.COMPLETED);
        run.setWarnings("first\nsecond");
        run.setCompletedAt(Instant.parse("2026-01-01T00:00:00.123456789Z"));
        run = runs.save(run);
        DetectedChange change = changes.save(new DetectedChange(run.getId(), change("f".repeat(2000))));

        assertThat(projects.findById(project.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(project);
        assertThat(specs.findByIdAndProjectId(base.getId(), project.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(base);
        assertThat(runs.findById(run.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(run);
        assertThat(changes.findByRunIdOrderById(run.getId()))
                .usingRecursiveFieldByFieldElementComparator().containsExactly(change);
    }

    @Test
    void sameSpecCannotBeStoredTwiceInAProject() {
        Project project = projects.save(new Project(unique()));
        spec(project, "a");

        assertThatThrownBy(() -> spec(project, "a")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingAProjectRemovesEverythingUnderIt() {
        Project project = projects.save(new Project(unique()));
        SpecVersion base = spec(project, "a");
        SpecVersion head = spec(project, "b");
        AnalysisRun run = runs.save(new AnalysisRun(project.getId(), base.getId(), head.getId(), null, FailOn.BREAKING));
        changes.save(new DetectedChange(run.getId(), change("id")));
        apiKeys.save(new ApiKey(project.getId(), hash("c" + project.getId()), "ci"));
        Long consumerId = jdbc.queryForObject(
                "INSERT INTO consumers (project_id, name) VALUES (?, 'web') RETURNING id", Long.class, project.getId());
        jdbc.update("INSERT INTO consumer_usages (consumer_id, http_method, path, direction) "
                + "VALUES (?, 'GET', '/a', 'RESPONSE')", consumerId);

        projects.delete(project);

        for (String table : List.of("spec_versions", "analysis_runs", "api_keys", "consumers")) {
            assertThat(count(table, "project_id", project.getId())).as(table).isZero();
        }
        assertThat(count("detected_changes", "run_id", run.getId())).isZero();
        assertThat(count("consumer_usages", "consumer_id", consumerId)).isZero();
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}", true));
    }

    private int count(String table, String column, Long id) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
    }

    private SpecVersion spec(Project project, String hashSeed) {
        return specs.save(new SpecVersion(project.getId(), "1.0.0", "abc123", "main", hash(hashSeed),
                "openapi: 3.0.3 # café ✓"));
    }

    private static String hash(String seed) {
        return (seed + "0".repeat(64)).substring(0, 64);
    }

    private static String unique() {
        return "schema-" + UUID.randomUUID();
    }

    private static Change change(String fieldPath) {
        return new Change(ChangeType.PROPERTY_REMOVED, Severity.BREAKING, Direction.RESPONSE, HttpMethod.GET,
                "/users/{id}", "response 200", fieldPath, "string", null, "Property removed", List.of("web", "ios"));
    }
}
