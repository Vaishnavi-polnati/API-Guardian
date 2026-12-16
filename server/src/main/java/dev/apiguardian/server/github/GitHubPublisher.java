package dev.apiguardian.server.github;

import dev.apiguardian.server.dto.AnalysisRequest;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.service.ReportService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Posts a stored run's markdown report as the PR comment. */
@Component
public class GitHubPublisher {

    private static final Logger log = LoggerFactory.getLogger(GitHubPublisher.class);

    private final GitHubClient client;
    private final GitHubAuth auth;
    private final ReportService reports;

    public GitHubPublisher(GitHubClient client, GitHubAuth auth, ReportService reports) {
        this.client = client;
        this.auth = auth;
        this.reports = reports;
    }

    /** Everything that can be known before any work: nothing is stored when this throws. */
    public void requirePostable(Project project, AnalysisRequest request) {
        if (!request.postToGitHub()) {
            return;
        }
        if (request.prNumber() == null) {
            throw ApiException.validation("postToGitHub requires prNumber");
        }
        if (project.getRepoFullName() == null) {
            throw ApiException.validation("postToGitHub requires the project to have a repoFullName");
        }
        if (!auth.configured()) {
            throw ApiException.validation("GitHub is not configured on this server");
        }
    }

    /** Empty on success, else the warning to show; the run is already stored, so this never throws. */
    public Optional<String> post(Project project, AnalysisRun run, int pr) {
        try {
            client.upsertComment(project.getRepoFullName(), pr, reports.render(run, "markdown").body(), null);
            return Optional.empty();
        } catch (GitHubException e) {
            log.warn("GitHub comment not posted for {}#{}: status {}", project.getRepoFullName(), pr, e.status());
            return Optional.of("GitHub comment not posted: " + e.getMessage());
        } catch (RuntimeException e) {
            // the run is stored: whatever went wrong must not turn into a 500; never log the message (may hold content)
            log.warn("GitHub comment not posted for {}#{}: {}", project.getRepoFullName(), pr, e.getClass().getName());
            return Optional.of("GitHub comment not posted: unexpected error");
        }
    }
}
