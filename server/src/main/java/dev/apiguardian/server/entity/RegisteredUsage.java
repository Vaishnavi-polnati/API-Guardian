package dev.apiguardian.server.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A row of consumer_usages. Named so it does not clash with core's ConsumerUsage. */
@Entity
@Table(name = "consumer_usages")
public class RegisteredUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long consumerId;
    private String httpMethod;
    private String path;
    private String direction; // null = both
    private String fieldPath; // null = whole endpoint

    protected RegisteredUsage() {
    }

    public RegisteredUsage(Long consumerId, String httpMethod, String path, String direction, String fieldPath) {
        this.consumerId = consumerId;
        this.httpMethod = httpMethod;
        this.path = path;
        this.direction = direction;
        this.fieldPath = fieldPath;
    }

    public Long getId() {
        return id;
    }

    public Long getConsumerId() {
        return consumerId;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public String getPath() {
        return path;
    }

    public String getDirection() {
        return direction;
    }

    public String getFieldPath() {
        return fieldPath;
    }
}
