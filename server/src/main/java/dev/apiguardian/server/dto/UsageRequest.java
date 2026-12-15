package dev.apiguardian.server.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import dev.apiguardian.server.exception.UnknownPropertyException;
import java.util.List;

/** {@code method} and {@code direction} are text so that a bad value is a 400 with our message. */
public record UsageRequest(@JsonDeserialize(using = StrictText.class) String method,
                           @JsonDeserialize(using = StrictText.class) String path,
                           @JsonDeserialize(using = StrictText.class) String direction,
                           @JsonDeserialize(contentUsing = StrictText.class) List<String> fields) {

    // Spring Boot's mapper ignores unknown properties; here a typo must not silently mean "omitted"
    @JsonAnySetter
    void unknown(String property, Object value) {
        throw new UnknownPropertyException(property);
    }
}
