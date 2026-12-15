package dev.apiguardian.server.dto;

import java.util.List;

/** {@code fields} empty means the consumer uses the whole endpoint; {@code direction} null means either. */
public record MatrixResponse(List<Who> consumers, List<Endpoint> endpoints) {

    public record Who(long id, String name) {
    }

    public record Endpoint(String method, String path, List<Use> consumers) {
    }

    public record Use(String name, String direction, List<String> fields) {
    }
}
