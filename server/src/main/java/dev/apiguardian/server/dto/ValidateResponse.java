package dev.apiguardian.server.dto;

import java.util.List;

public record ValidateResponse(boolean valid, List<String> errors, List<String> warnings) {
}
