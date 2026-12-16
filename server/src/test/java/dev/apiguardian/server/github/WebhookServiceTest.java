package dev.apiguardian.server.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.ProjectRepository;
import dev.apiguardian.server.service.AnalysisService;
import dev.apiguardian.server.service.ReportService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.data.domain.Pageable;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
class WebhookServiceTest {

    static final WebhookService.PullRequest PR = new WebhookService.PullRequest("o/r", 1, "a".repeat(40),
            "b".repeat(40), "main", null);

    final ProjectRepository projects = mock(ProjectRepository.class);
    final GitHubClient github = mock(GitHubClient.class);
    WebhookService service;

    static List<Project> projects(int n) {
        List<Project> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Project p = new Project("p" + i);
            p.setSpecPath("openapi.yaml");
            list.add(p);
        }
        return list;
    }

    WebhookService service(int threads, int queue) {
        service = new WebhookService(projects, github, mock(AnalysisService.class), mock(ReportService.class),
                WebhookService.newExecutor(threads, queue));
        return service;
    }

    @AfterEach
    void stop() {
        service.shutdown();
    }

    @Test
    void aFullQueueIs503WithTheJobsAlreadyAcceptedKeptRunning() throws Exception {
        when(projects.findByRepoFullNameIgnoreCaseOrderById(any(), any(Pageable.class))).thenReturn(projects(1));
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger finished = new AtomicInteger();
        when(github.changedFiles(any(), anyInt(), any())).thenAnswer(call -> {
            started.countDown();
            release.await(20, TimeUnit.SECONDS);
            finished.incrementAndGet();
            return new GitHubClient.ChangedFiles(List.of(), false);
        });
        service(1, 1);

        service.handle(PR); // running
        service.handle(PR); // queued
        assertThatThrownBy(() -> service.handle(PR)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.status().value()).isEqualTo(503));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        assertThat(service.awaitIdle(java.time.Duration.ofSeconds(10))).isTrue();
        assertThat(finished.get()).isEqualTo(2);
    }

    @Test
    void anUnexpectedAnalysisErrorIsAGenericFailureCheckWithoutItsText() throws Exception {
        AnalysisService analyses = mock(AnalysisService.class);
        when(github.changedFiles(any(), anyInt(), any())).thenReturn(new GitHubClient.ChangedFiles(
                List.of(new GitHubClient.ChangedFile("openapi.yaml", "modified", null)), false));
        when(github.contents(any(), any(), any(), any())).thenReturn(java.util.Optional.of("x"));
        when(analyses.analyze(any(), any())).thenThrow(new IllegalStateException("db password hunter2"));
        service = new WebhookService(projects, github, analyses, mock(ReportService.class),
                WebhookService.newExecutor(1, 1));

        service.safely(projects(1).get(0), PR);

        String message = "API Guardian hit an internal error; push a new commit";
        org.mockito.Mockito.verify(github).createCheckRun("o/r", PR.headSha(), "failure", message, message,
                List.of(), null);
    }

    @Test
    void aRuntimeErrorOutsideTheAnalysisIsAGenericFailureCheck() throws Exception {
        when(github.changedFiles(any(), anyInt(), any())).thenThrow(new IllegalStateException("secret text"));
        service(1, 1);

        service.safely(projects(1).get(0), PR);

        String message = "API Guardian hit an internal error; push a new commit";
        org.mockito.Mockito.verify(github).createCheckRun("o/r", PR.headSha(), "failure", message, message,
                List.of(), null);
    }

    @Test
    void twoProjectsOnOneRepoMakeOneFailingCheckAndNothingElse() throws Exception {
        when(projects.findByRepoFullNameIgnoreCaseOrderById(any(), any(Pageable.class))).thenReturn(projects(2));
        service(1, 5);

        assertThat(service.handle(PR).queued()).isEqualTo(1);
        assertThat(service.awaitIdle(java.time.Duration.ofSeconds(10))).isTrue();

        String message = "More than one API Guardian project is configured for o/r;"
                + " only one project per repository is supported";
        org.mockito.Mockito.verify(github).createCheckRun("o/r", PR.headSha(), "failure", message, message,
                List.of(), null);
        org.mockito.Mockito.verifyNoMoreInteractions(github);
    }

    @Test
    void aJobThatThrowsAnythingDoesNotKillTheWorker() throws Exception {
        when(projects.findByRepoFullNameIgnoreCaseOrderById(any(), any(Pageable.class))).thenReturn(projects(1));
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch third = new CountDownLatch(1);
        Thread[] threads = new Thread[3];
        when(github.changedFiles(any(), anyInt(), any())).thenAnswer(call -> {
            int n = calls.getAndIncrement();
            threads[n] = Thread.currentThread();
            if (n == 0) {
                throw new IllegalStateException("secret-looking message");
            }
            if (n == 1) {
                throw new AssertionError("an Error");
            }
            third.countDown();
            return new GitHubClient.ChangedFiles(List.of(), false);
        });
        service(1, 5);

        for (int i = 0; i < 3; i++) {
            service.handle(PR);
        }

        assertThat(third.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(threads[2]).isSameAs(threads[0]).isSameAs(threads[1]);
        assertThat(threads[0].getName()).startsWith("github-webhook-");
    }
}
