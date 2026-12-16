package dev.apiguardian.server.github;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.server.dto.AnalysisRequest;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.service.AnalysisService;
import dev.apiguardian.server.service.ReportService;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** Queues one job per project for a pull request event; the job compares the spec and reports to GitHub. */
@Service
public class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);
    private static final String FAILED_TITLE = "API Guardian could not analyse this pull request";
    private static final String INTERNAL = "API Guardian hit an internal error; push a new commit";

    /** Everything taken from the delivery, already validated. installationId may be null. */
    public record PullRequest(String repo, int number, String baseSha, String headSha, String headRef,
                              Long installationId) {
    }

    /** queued is the number of jobs accepted; zero means no project matched. */
    public record Outcome(int queued) {
    }

    private final ProjectRepository projects;
    private final GitHubClient github;
    private final AnalysisService analyses;
    private final ReportService reports;
    private final ThreadPoolExecutor executor;

    @Autowired
    public WebhookService(ProjectRepository projects, GitHubClient github, AnalysisService analyses,
                          ReportService reports, GitHubSettings settings) {
        this(projects, github, analyses, reports, newExecutor(settings.executorThreads(), settings.queueCapacity()));
    }

    WebhookService(ProjectRepository projects, GitHubClient github, AnalysisService analyses, ReportService reports,
                   ThreadPoolExecutor executor) {
        this.projects = projects;
        this.github = github;
        this.analyses = analyses;
        this.reports = reports;
        this.executor = executor;
    }

    static ThreadPoolExecutor newExecutor(int threads, int queue) {
        AtomicInteger n = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queue),
                r -> new Thread(r, "github-webhook-" + n.incrementAndGet()), new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** Waits until every accepted job has finished; for tests and shutdown checks. */
    public boolean awaitIdle(java.time.Duration timeout) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (executor.getTaskCount() != executor.getCompletedTaskCount()) {
            if (System.nanoTime() > end) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }

    /** Throws a 503 ApiException when the queue is full. One project per repository: two fail the check. */
    public Outcome handle(PullRequest pr) {
        // two are enough to know the repository is configured twice
        List<Project> found = projects.findByRepoFullNameIgnoreCaseOrderById(pr.repo(), PageRequest.of(0, 2));
        if (found.isEmpty()) {
            return new Outcome(0);
        }
        try {
            if (found.size() > 1) {
                log.warn("{} has more than one project (ids {}, {}); the check fails", pr.repo(),
                        found.get(0).getId(), found.get(1).getId());
                executor.execute(() -> safely(null, pr));
            } else {
                Project project = found.get(0);
                executor.execute(() -> safely(project, pr));
            }
        } catch (RejectedExecutionException e) {
            log.warn("Webhook queue is full for {}#{}", pr.repo(), pr.number());
            throw ApiException.unavailable("Too many webhook jobs are waiting, retry shortly");
        }
        return new Outcome(1);
    }

    /** Nothing may kill the worker; a message can hold content, so only the class is logged. */
    void safely(Project project, PullRequest pr) {
        try {
            run(project, pr);
        } catch (VirtualMachineError e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Webhook job on {}#{} failed: {}", pr.repo(), pr.number(), e.getClass().getName());
            try {
                check(pr, "failure", INTERNAL); // a required check must not stay pending
            } catch (RuntimeException ignored) {
                // already logged by publish; nothing more to do
            }
        } catch (Throwable e) {
            log.error("Webhook job on {}#{} failed: {}", pr.repo(), pr.number(), e.getClass().getName());
        }
    }

    /** A null project means the repository has several. */
    private void run(Project project, PullRequest pr) {
        if (project == null) {
            check(pr, "failure", "More than one API Guardian project is configured for " + pr.repo()
                    + "; only one project per repository is supported");
            return;
        }
        String path = project.getSpecPath();
        try {
            GitHubClient.encodePath(path);
        } catch (GitHubException e) {
            log.warn("Project {} has an invalid specPath", project.getId());
            check(pr, "failure", "project misconfigured: specPath is not a valid file path");
            return;
        }
        Long installation = pr.installationId();
        GitHubClient.ChangedFile entry = null;
        GitHubClient.ChangedFile renamedAway = null;
        boolean truncated;
        try {
            GitHubClient.ChangedFiles listing = github.changedFiles(pr.repo(), pr.number(), installation);
            truncated = listing.possiblyTruncated();
            for (GitHubClient.ChangedFile file : listing.files()) {
                if (file.filename().equals(path)) {
                    entry = file;
                } else if (path.equals(file.previous())) {
                    renamedAway = file;
                }
            }
        } catch (GitHubException e) {
            logGitHub(pr, e);
            check(pr, "failure", "Could not list the changed files; push a new commit");
            return;
        }
        if (entry == null && renamedAway == null && !truncated) {
            check(pr, "success", path + " not changed in this pull request");
            return;
        }
        // a missing file is only "new" or "removed" when the PR's own file list says so; any other 404 is unknown
        boolean mayBeNew = entry != null && ("added".equals(entry.status())
                || entry.previous() != null && !entry.previous().equals(path));
        boolean mayBeRemoved = renamedAway != null || entry != null && "removed".equals(entry.status());
        String base;
        String head;
        try {
            // GitHub serves the head commit of a fork's pull request through the base repository
            var baseSpec = github.contents(pr.repo(), path, pr.baseSha(), installation);
            var headSpec = github.contents(pr.repo(), path, pr.headSha(), installation);
            if (baseSpec.isEmpty()) {
                if (mayBeNew) {
                    check(pr, "neutral", "No spec at " + path + " on the base branch, nothing to compare");
                } else {
                    check(pr, "failure", "Could not read " + path + " at the base commit; push a new commit");
                }
                return;
            }
            if (headSpec.isEmpty()) {
                if (mayBeRemoved) {
                    check(pr, "neutral", path + " was removed in this pull request");
                } else {
                    check(pr, "failure", "Could not read " + path + " at the head commit; push a new commit");
                }
                return;
            }
            base = baseSpec.get();
            head = headSpec.get();
            if (entry == null && renamedAway == null && base.equals(head)) { // listing was cut: decide by content
                check(pr, "success", path + " not changed in this pull request");
                return;
            }
        } catch (GitHubException e) { // the spec changed but cannot be read: fail closed
            logGitHub(pr, e);
            publish(pr, "failure", FAILED_TITLE, e.getMessage(), List.of());
            return;
        }
        AnalysisRun run;
        String report;
        List<GitHubClient.Annotation> notes = new ArrayList<>();
        try {
            run = analyses.analyze(project, new AnalysisRequest(base, null, head, null, pr.number(), pr.headSha(),
                    pr.headRef(), false));
            report = reports.render(run, "markdown").body();
            List<Change> changes = analyses.changes(run.getId());
            for (Severity severity : List.of(Severity.BREAKING, Severity.RISKY)) {
                for (Change change : changes) {
                    if (change.severity() == severity && notes.size() < GitHubClient.CHECK_ANNOTATIONS) {
                        notes.add(new GitHubClient.Annotation(path,
                                severity == Severity.BREAKING ? "failure" : "warning", change.type().name(),
                                change.message()));
                    }
                }
            }
        } catch (ApiException e) {
            publish(pr, "failure", FAILED_TITLE, e.getMessage(), List.of());
            return;
        } catch (RuntimeException e) { // a message can hold content: only the class is logged
            log.error("Analysis failed for {}#{}: {}", pr.repo(), pr.number(), e.getClass().getName());
            check(pr, "failure", INTERNAL);
            return;
        }
        String title = run.getBreakingCount() + run.getRiskyCount() + run.getSafeCount() == 0
                ? "No breaking changes"
                : run.getBreakingCount() + " breaking, " + run.getRiskyCount() + " risky, " + run.getSafeCount()
                        + " safe";
        publish(pr, Boolean.TRUE.equals(run.getPassed()) ? "success" : "failure", title, report, notes);
        try {
            github.upsertComment(pr.repo(), pr.number(), report, installation);
        } catch (GitHubException e) {
            logGitHub(pr, e);
        }
    }

    private void check(PullRequest pr, String conclusion, String message) {
        publish(pr, conclusion, message, message, List.of());
    }

    private void publish(PullRequest pr, String conclusion, String title, String summary,
                         List<GitHubClient.Annotation> notes) {
        try {
            github.createCheckRun(pr.repo(), pr.headSha(), conclusion, title, summary, notes, pr.installationId());
        } catch (GitHubException e) {
            logGitHub(pr, e);
        }
    }

    private static void logGitHub(PullRequest pr, GitHubException e) {
        log.warn("GitHub call failed for {}#{}: status {}: {}", pr.repo(), pr.number(), e.status(), e.getMessage());
    }
}
