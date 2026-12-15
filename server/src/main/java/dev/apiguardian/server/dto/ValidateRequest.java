package dev.apiguardian.server.dto;

import jakarta.validation.constraints.NotBlank;

/** NUL is checked by the controller: a constraint would put the whole spec into the exception message. */
public record ValidateRequest(@NotBlank String content) {

    @Override
    public String toString() {
        return "ValidateRequest[content=<omitted>]";
    }
}
