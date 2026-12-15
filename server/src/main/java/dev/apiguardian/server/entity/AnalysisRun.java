package dev.apiguardian.server.entity;

import dev.apiguardian.core.FailOn;
import dev.apiguardian.core.semver.SemverSuggester.Bump;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

@Entity
@Table(name = "analysis_runs")
public class AnalysisRun {

    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long projectId;
    private Long baseVersionId;
    private Long headVersionId;
    private Integer prNumber;

    @Enumerated(EnumType.STRING)
    private Status status = Status.QUEUED;

    @Enumerated(EnumType.STRING)
    private Bump suggestedBump;

    private int breakingCount;
    private int riskyCount;
    private int safeCount;
    private Boolean passed;
    private String errorMessage;
    private String warnings;

    @Enumerated(EnumType.STRING)
    private FailOn failOn;

    private String baseVersion;
    private String headVersion;
    private String suggestedVersion;
    private Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private Instant completedAt;

    protected AnalysisRun() {
    }

    public AnalysisRun(Long projectId, Long baseVersionId, Long headVersionId, Integer prNumber, FailOn failOn) {
        this.projectId = projectId;
        this.baseVersionId = baseVersionId;
        this.headVersionId = headVersionId;
        this.prNumber = prNumber;
        this.failOn = failOn;
    }

    public Long getId() {
        return id;
    }

    public Long getProjectId() {
        return projectId;
    }

    public Long getBaseVersionId() {
        return baseVersionId;
    }

    public Long getHeadVersionId() {
        return headVersionId;
    }

    public Integer getPrNumber() {
        return prNumber;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public Bump getSuggestedBump() {
        return suggestedBump;
    }

    public void setSuggestedBump(Bump suggestedBump) {
        this.suggestedBump = suggestedBump;
    }

    public int getBreakingCount() {
        return breakingCount;
    }

    public void setBreakingCount(int breakingCount) {
        this.breakingCount = breakingCount;
    }

    public int getRiskyCount() {
        return riskyCount;
    }

    public void setRiskyCount(int riskyCount) {
        this.riskyCount = riskyCount;
    }

    public int getSafeCount() {
        return safeCount;
    }

    public void setSafeCount(int safeCount) {
        this.safeCount = safeCount;
    }

    public Boolean getPassed() {
        return passed;
    }

    public void setPassed(Boolean passed) {
        this.passed = passed;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getWarnings() {
        return warnings;
    }

    public void setWarnings(String warnings) {
        this.warnings = warnings;
    }

    public List<String> warningList() {
        return warnings == null ? List.of() : List.of(warnings.split("\n", -1));
    }

    // one warning per line, so line breaks inside a warning become spaces
    public void setWarningList(List<String> list) {
        this.warnings = list.isEmpty() ? null
                : list.stream().map(w -> w.replaceAll("[\r\n]+", " ")).collect(Collectors.joining("\n"));
    }

    public FailOn getFailOn() {
        return failOn;
    }

    public String getBaseVersion() {
        return baseVersion;
    }

    public void setBaseVersion(String baseVersion) {
        this.baseVersion = baseVersion;
    }

    public String getHeadVersion() {
        return headVersion;
    }

    public void setHeadVersion(String headVersion) {
        this.headVersion = headVersion;
    }

    public String getSuggestedVersion() {
        return suggestedVersion;
    }

    public void setSuggestedVersion(String suggestedVersion) {
        this.suggestedVersion = suggestedVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt == null ? null : completedAt.truncatedTo(ChronoUnit.MICROS);
    }
}
