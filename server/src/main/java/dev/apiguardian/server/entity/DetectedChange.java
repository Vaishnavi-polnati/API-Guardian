package dev.apiguardian.server.entity;

import dev.apiguardian.core.change.Change;
import dev.apiguardian.core.change.ChangeType;
import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.Severity;
import dev.apiguardian.core.model.ApiSpec.HttpMethod;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.util.List;

@Entity
@Table(name = "detected_changes")
public class DetectedChange {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "detected_changes_seq")
    @SequenceGenerator(name = "detected_changes_seq", sequenceName = "detected_changes_seq", allocationSize = 50)
    private Long id;

    private Long runId;

    @Enumerated(EnumType.STRING)
    private ChangeType changeType;

    @Enumerated(EnumType.STRING)
    private Severity severity;

    @Enumerated(EnumType.STRING)
    private Direction direction;

    @Enumerated(EnumType.STRING)
    private HttpMethod httpMethod;

    private String path;
    private String location;
    private String fieldPath;
    private String oldValue;
    private String newValue;
    private String message;
    private String affectedConsumers;

    protected DetectedChange() {
    }

    public DetectedChange(Long runId, Change change) {
        this.runId = runId;
        this.changeType = change.type();
        this.severity = change.severity();
        this.direction = change.direction();
        this.httpMethod = change.method();
        this.path = change.path();
        this.location = change.location();
        this.fieldPath = change.fieldPath();
        this.oldValue = change.oldValue();
        this.newValue = change.newValue();
        this.message = change.message();
        this.affectedConsumers = String.join(",", change.affectedConsumers());
    }

    public Change toChange() {
        return new Change(changeType, severity, direction, httpMethod, path, location, fieldPath, oldValue, newValue,
                message, affectedConsumers.isEmpty() ? List.of() : List.of(affectedConsumers.split(",")));
    }

    public Long getId() {
        return id;
    }

    public Long getRunId() {
        return runId;
    }

    public ChangeType getChangeType() {
        return changeType;
    }

    public Severity getSeverity() {
        return severity;
    }

    public Direction getDirection() {
        return direction;
    }

    public HttpMethod getHttpMethod() {
        return httpMethod;
    }

    public String getPath() {
        return path;
    }

    public String getLocation() {
        return location;
    }

    public String getFieldPath() {
        return fieldPath;
    }

    public String getOldValue() {
        return oldValue;
    }

    public String getNewValue() {
        return newValue;
    }

    public String getMessage() {
        return message;
    }

    /** Comma separated names, empty when none. */
    public String getAffectedConsumers() {
        return affectedConsumers;
    }
}
