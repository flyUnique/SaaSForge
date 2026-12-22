package io.saasforge.metadata;

import com.fasterxml.jackson.annotation.JsonCreator;
import tools.jackson.databind.JsonNode;

/** Exact resource ownership, independent of execution and data access scopes. */
public enum MetadataScope {
    GLOBAL,
    APP,
    TENANT;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static MetadataScope fromJson(JsonNode value) {
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException("metadataScope must be an exact current string name");
        }
        return valueOf(value.textValue());
    }
}
