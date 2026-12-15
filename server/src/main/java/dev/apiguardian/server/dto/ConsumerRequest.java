package dev.apiguardian.server.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import dev.apiguardian.server.exception.UnknownPropertyException;

/** Create and full replace; checked in ConsumerService. An unknown property is a 400 (a typo must not clear a field). */
public record ConsumerRequest(@JsonDeserialize(using = StrictText.class) String name,
                              @JsonDeserialize(using = StrictText.class) String ownerEmail,
                              @JsonDeserialize(using = StrictText.class) String description) {

    // Spring Boot's mapper ignores unknown properties; here a typo must not silently mean "omitted"
    @JsonAnySetter
    void unknown(String property, Object value) {
        throw new UnknownPropertyException(property);
    }
}
