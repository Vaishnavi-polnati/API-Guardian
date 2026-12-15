package dev.apiguardian.server.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "spec_versions")
public class SpecVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long projectId;
    private String versionLabel;
    private String gitSha;
    private String branch;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 64)
    private String specHash;

    private String content;
    private Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

    protected SpecVersion() {
    }

    public SpecVersion(Long projectId, String versionLabel, String gitSha, String branch, String specHash,
                       String content) {
        this.projectId = projectId;
        this.versionLabel = versionLabel;
        this.gitSha = gitSha;
        this.branch = branch;
        this.specHash = specHash;
        this.content = content;
    }

    public Long getId() {
        return id;
    }

    public Long getProjectId() {
        return projectId;
    }

    public String getVersionLabel() {
        return versionLabel;
    }

    public String getGitSha() {
        return gitSha;
    }

    public String getBranch() {
        return branch;
    }

    public String getSpecHash() {
        return specHash;
    }

    public String getContent() {
        return content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
