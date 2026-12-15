package dev.apiguardian.server.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Upload adds warnings, reading one version adds content. */
public record SpecResponse(@JsonUnwrapped SpecSummary spec,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String content,
                           @JsonInclude(JsonInclude.Include.NON_NULL) List<String> warnings) {

    @Override
    public String toString() {
        return "SpecResponse[spec=" + spec + "]";
    }
}
