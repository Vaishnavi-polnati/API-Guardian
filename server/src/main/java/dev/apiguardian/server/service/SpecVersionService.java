package dev.apiguardian.server.service;

import dev.apiguardian.core.model.ApiSpec;
import dev.apiguardian.core.parser.SpecParser;
import dev.apiguardian.server.dto.SpecSummary;
import dev.apiguardian.server.entity.Project;
import dev.apiguardian.server.entity.SpecVersion;
import dev.apiguardian.server.exception.ApiException;
import dev.apiguardian.server.repository.SpecVersionRepository;
import dev.apiguardian.server.security.ApiKeys;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SpecVersionService {

    private static final int MAX_LABEL = 60;
    static final int MAX_BRANCH = 200;
    static final int MAX_SHA = 64;

    public record Stored(SpecVersion version, boolean created, ApiSpec spec, List<String> warnings) {
    }

    private final SpecVersionRepository specs;
    private final SpecParser parser = new SpecParser();

    public SpecVersionService(SpecVersionRepository specs) {
        this.specs = specs;
    }

    /** SpecParser with the limits of this server: size in bytes, and nothing PostgreSQL cannot store. */
    public SpecParser.ParseResult parse(String content) {
        if (content != null && content.getBytes(StandardCharsets.UTF_8).length > SpecParser.MAX_BYTES) {
            return failure("Spec is larger than 5 MB");
        }
        SpecParser.ParseResult result = parser.parse(content);
        // an escape in the spec can produce a NUL that the request itself did not contain
        if (result.ok() && result.spec().version() != null && result.spec().version().indexOf('\0') >= 0) {
            return failure("info.version must not contain the NUL character");
        }
        return result;
    }

    // Outside any transaction: the unique violation of a concurrent upload would leave it rollback-only
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Stored store(Project project, String content, String branch, String sha) {
        check("content", content, Integer.MAX_VALUE);
        return store(project, content, branch, sha, parse(content));
    }

    /** For a caller that has parsed the content already. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Stored store(Project project, String content, String branch, String sha, SpecParser.ParseResult parsed) {
        check("branch", branch, MAX_BRANCH);
        check("sha", sha, MAX_SHA);
        if (!parsed.ok()) {
            throw ApiException.invalidSpec(String.join("; ", parsed.errors()));
        }

        String hash = ApiKeys.hash(content); // plain SHA-256 hex of the UTF-8 bytes
        SpecVersion version = specs.findByProjectIdAndSpecHash(project.getId(), hash).orElse(null);
        boolean created = false;
        if (version == null) {
            try {
                version = specs.save(new SpecVersion(project.getId(), label(parsed.spec().version()), sha, branch,
                        hash, content));
                created = true;
            } catch (DataIntegrityViolationException e) {
                version = specs.findByProjectIdAndSpecHash(project.getId(), hash).orElseThrow(() -> e);
            }
        }
        return new Stored(version, created, parsed.spec(), parsed.warnings());
    }

    public SpecVersion require(long projectId, long specId) {
        return specs.findByIdAndProjectId(specId, projectId)
                .orElseThrow(() -> ApiException.notFound("Spec " + specId + " does not exist in this project"));
    }

    public List<SpecSummary> history(long projectId) {
        return specs.findTop100ByProjectIdOrderByCreatedAtDescIdDesc(projectId);
    }

    /** Refuses a value that is too long or that PostgreSQL cannot store, without echoing it. */
    public static void check(String name, String value, int max) {
        if (value == null) {
            return;
        }
        if (value.length() > max) {
            throw ApiException.validation(name + " must be at most " + max + " characters");
        }
        if (value.indexOf('\0') >= 0) {
            throw ApiException.validation(name + " must not contain the NUL character");
        }
    }

    private static String label(String version) {
        if (version == null) {
            return null;
        }
        // half a surrogate pair cannot be written as UTF-8: it becomes '?', as PostgreSQL would store it
        String clean = new String(version.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        if (clean.length() <= MAX_LABEL) {
            return clean;
        }
        int end = Character.isHighSurrogate(clean.charAt(MAX_LABEL - 1)) ? MAX_LABEL - 1 : MAX_LABEL;
        return clean.substring(0, end);
    }

    private static SpecParser.ParseResult failure(String message) {
        return new SpecParser.ParseResult(null, List.of(), List.of(message));
    }
}
