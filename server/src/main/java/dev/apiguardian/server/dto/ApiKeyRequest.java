package dev.apiguardian.server.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ApiKeyRequest(
        @Size(max = 100) @Pattern(regexp = Text.NO_NUL, message = Text.NUL_MESSAGE) String label) {
}
