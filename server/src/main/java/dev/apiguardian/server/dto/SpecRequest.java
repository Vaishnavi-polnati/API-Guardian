package dev.apiguardian.server.dto;

import jakarta.validation.constraints.NotBlank;

/** Lengths and NUL are checked by SpecVersionService.store, which other endpoints use too. */
public record SpecRequest(@NotBlank String content, String branch, String sha) {

    // Spring MVC logs request bodies with toString() at DEBUG; spec content is never logged
    @Override
    public String toString() {
        return "SpecRequest[branch=" + branch + ", sha=" + sha + "]";
    }
}
