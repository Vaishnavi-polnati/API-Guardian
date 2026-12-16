package dev.apiguardian.server.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.service.ReportService;
import org.junit.jupiter.api.Test;

class GitHubPublisherTest {

    @Test
    void anyFailureAfterTheRunIsStoredBecomesAFixedWarning() {
        ReportService reports = mock(ReportService.class);
        AnalysisRun run = mock(AnalysisRun.class);
        when(reports.render(run, "markdown")).thenThrow(new IllegalStateException("SPEC-CONTENT"));
        Project project = mock(Project.class);
        when(project.getRepoFullName()).thenReturn("o/r");

        var warning = new GitHubPublisher(mock(GitHubClient.class), mock(GitHubAuth.class), reports)
                .post(project, run, 5);

        assertThat(warning).contains("GitHub comment not posted: unexpected error");
    }
}
