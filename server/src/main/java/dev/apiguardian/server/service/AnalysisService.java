package dev.apiguardian.server.service;

import dev.apiguardian.core.AnalysisResult;
import dev.apiguardian.core.ApiGuardian;
import dev.apiguardian.core.GuardianConfig;
import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.diff.DiffEngine;
import dev.apiguardian.core.impact.ConsumerUsage;
import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.server.dto.AnalysisRequest;
import dev.apiguardian.server.dto.AnalysisResponse;
import dev.apiguardian.server.entity.AnalysisRun;
import dev.apiguardian.server.entity.DetectedChange;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.entity.SpecVersion;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.AnalysisRunRepository;
import dev.apiguardian.server.repository.DetectedChangeRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AnalysisService {

    private record Side(SpecVersion stored, String content, SpecParser.ParseResult parsed) {
        ApiSpec spec() {
            return parsed.spec();
        }
    }

    private final SpecVersionService specs;
    private final ConsumerService consumers;
    private final AnalysisRunRepository runs;
    private final DetectedChangeRepository changes;
    private final TransactionTemplate transaction;
    private final Semaphore turns;
    private final int waitSeconds;
    private final int maxChanges;
    private final long maxConsumerNames;
    private final long maxConsumerChars;

    public AnalysisService(SpecVersionService specs, ConsumerService consumers, AnalysisRunRepository runs, DetectedChangeRepository changes,
                           TransactionTemplate transaction,
                           @Value("${apiguardian.analysis.max-concurrent}") int maxConcurrent,
                           @Value("${apiguardian.analysis.wait-seconds}") int waitSeconds,
                           @Value("${apiguardian.analysis.max-changes}") int maxChanges,
                           @Value("${apiguardian.analysis.max-consumer-names}") long maxConsumerNames,
                           @Value("${apiguardian.analysis.max-consumer-chars}") long maxConsumerChars) {
        this.specs = specs;
        this.consumers = consumers;
        this.runs = runs;
        this.changes = changes;
        this.transaction = transaction;
        if (maxConcurrent < 1) {
            throw new IllegalStateException("apiguardian.analysis.max-concurrent must be at least 1");
        }
        this.turns = new Semaphore(maxConcurrent);
        this.waitSeconds = waitSeconds;
        this.maxChanges = maxChanges;
        this.maxConsumerNames = maxConsumerNames;
        this.maxConsumerChars = maxConsumerChars;
    }

    /**
     * Not transactional as a whole: SpecVersionService.store must run outside any transaction.
     * Nothing is stored until both specs parsed and the comparison is within limits.
     */
    public AnalysisRun analyze(Project project, AnalysisRequest request) {
        requireOne("base", request.baseSpec(), request.baseSpecId());
        requireOne("head", request.headSpec(), request.headSpecId());
        SpecVersionService.check("baseSpec", request.baseSpec(), Integer.MAX_VALUE);
        SpecVersionService.check("headSpec", request.headSpec(), Integer.MAX_VALUE);
        SpecVersionService.check("branch", request.branch(), SpecVersionService.MAX_BRANCH);
        SpecVersionService.check("headSha", request.headSha(), SpecVersionService.MAX_SHA);
        // both ids are looked up before anything is parsed
        SpecVersion baseVersion = request.baseSpecId() == null ? null
                : specs.require(project.getId(), request.baseSpecId());
        SpecVersion headVersion = request.headSpecId() == null ? null
                : specs.require(project.getId(), request.headSpecId());

        // a few at a time: a big analysis costs CPU, memory and database connections that other requests need
        boolean acquired;
        try {
            acquired = turns.tryAcquire(waitSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.tooManyAnalyses();
        }
        if (!acquired) {
            throw ApiException.tooManyAnalyses();
        }
        try {
            return run(project, request, read("base", baseVersion, request.baseSpec()),
                    read("head", headVersion, request.headSpec()));
        } finally {
            turns.release();
        }
    }

    private AnalysisRun run(Project project, AnalysisRequest request, Side base, Side head) {
        List<String> parseWarnings = new ArrayList<>();
        base.parsed().warnings().forEach(w -> parseWarnings.add("base: " + w));
        head.parsed().warnings().forEach(w -> parseWarnings.add("head: " + w));

        AnalysisResult result = compare(base.spec(), head.spec(), project, consumers.coreUsages(project.getId()),
                parseWarnings);
        if (result.changes().size() > maxChanges) {
            throw ApiException.invalidSpec("The specs differ in " + result.changes().size()
                    + " places; at most " + maxChanges + " changes are analysed per request");
        }
        requireNamesWithinBudget(result);
        List<String> warnings = new ArrayList<>(result.warnings());
        if (request.postToGitHub()) {
            warnings.add("postToGitHub is not supported yet");
        }
        requireNoNul(result, warnings);

        // identical inline contents share one row: store it once, with the branch and sha of the head
        boolean same = base.stored() == null && head.stored() == null && base.content().equals(head.content());
        long headId = store(project, head, request.branch(), request.headSha());
        long baseId = same ? headId : store(project, base, null, null);

        // no run without its changes
        return transaction.execute(status -> {
            AnalysisRun run = new AnalysisRun(project.getId(), baseId, headId, request.prNumber(), result.failOn());
            run.setStatus(AnalysisRun.Status.COMPLETED);
            run.setSuggestedBump(result.suggestedBump());
            run.setBreakingCount(result.summary().breaking());
            run.setRiskyCount(result.summary().risky());
            run.setSafeCount(result.summary().safe());
            run.setPassed(result.passed());
            run.setWarningList(warnings);
            run.setBaseVersion(result.baseVersion());
            run.setHeadVersion(result.headVersion());
            run.setSuggestedVersion(result.suggestedVersion());
            run.setCompletedAt(Instant.now());
            AnalysisRun saved = runs.save(run);
            changes.saveAll(result.changes().stream().map(c -> new DetectedChange(saved.getId(), c)).toList());
            return saved;
        });
    }

    public Optional<AnalysisRun> find(long runId) {
        return runs.findById(runId);
    }

    public List<AnalysisResponse> history(long projectId) {
        return runs.findTop100ByProjectIdOrderByCreatedAtDescIdDesc(projectId).stream()
                .map(run -> AnalysisResponse.of(run, null))
                .toList();
    }

    public List<Change> changes(long runId) {
        return changes.findByRunIdOrderById(runId).stream().map(DetectedChange::toChange).toList();
    }

    /** Read back from the database, so that POST and GET cannot differ. */
    public AnalysisResponse response(AnalysisRun run) {
        return AnalysisResponse.of(runs.findById(run.getId()).orElseThrow(), changes(run.getId()));
    }

    private Side read(String side, SpecVersion stored, String content) {
        SpecParser.ParseResult parsed = specs.parse(stored != null ? stored.getContent() : content);
        if (!parsed.ok()) {
            throw invalid(side, String.join("; ", parsed.errors()));
        }
        return new Side(stored, content, parsed);
    }

    private long store(Project project, Side side, String branch, String sha) {
        if (side.stored() != null) {
            return side.stored().getId();
        }
        return specs.store(project, side.content(), branch, sha, side.parsed()).version().getId();
    }

    private static AnalysisResult compare(ApiSpec base, ApiSpec head, Project project, List<ConsumerUsage> usages,
                                          List<String> warnings) {
        try {
            return ApiGuardian.analyze(base, head, GuardianConfig.defaults(), usages, project.getFailOn(),
                    warnings);
        } catch (DiffEngine.TooLargeException e) {
            throw ApiException.invalidSpec("The specs cannot be compared: " + e.getMessage());
        }
    }

    /**
     * Every change stores and returns the names of all consumers it hits, so names x changes multiplies: 200
     * consumers on an endpoint with 10,000 removed fields would be 2,000,000 names. Stored runs obey the same
     * bound, so reading one back (GET, reports) is bounded too.
     */
    private void requireNamesWithinBudget(AnalysisResult result) {
        long names = 0;
        long chars = 0;
        for (Change c : result.changes()) {
            names += c.affectedConsumers().size();
            for (String name : c.affectedConsumers()) {
                chars += name.length();
            }
        }
        if (names > maxConsumerNames || chars > maxConsumerChars) {
            throw ApiException.invalidSpec("The changes name consumers " + names + " times (" + chars
                    + " characters); at most " + maxConsumerNames + " names and " + maxConsumerChars
                    + " characters are analysed per request. Register fewer consumers on the affected endpoints"
                    + " or compare smaller specs");
        }
    }

    // escapes in a spec can produce a NUL that the request itself did not contain
    private static void requireNoNul(AnalysisResult result, List<String> warnings) {
        Stream<String> inChanges = result.changes().stream().flatMap(c -> Stream.concat(
                Stream.of(c.path(), c.location(), c.fieldPath(), c.oldValue(), c.newValue(), c.message()),
                c.affectedConsumers().stream()));
        if (Stream.concat(inChanges, warnings.stream()).anyMatch(s -> s != null && s.indexOf('\0') >= 0)) {
            throw ApiException.invalidSpec("The specs contain the NUL character in a path, name or value");
        }
    }

    private static void requireOne(String side, String content, Long id) {
        if ((content == null) == (id == null)) {
            throw ApiException.validation("Give exactly one of " + side + "Spec and " + side + "SpecId");
        }
    }

    private static ApiException invalid(String side, String message) {
        return ApiException.invalidSpec(side + " spec: " + message);
    }
}
