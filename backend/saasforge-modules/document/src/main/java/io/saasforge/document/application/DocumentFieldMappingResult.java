package io.saasforge.document.application;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record DocumentFieldMappingResult(
        Map<String, String> fields,
        Set<String> requiredFields
) {

    public DocumentFieldMappingResult {
        fields = Map.copyOf(Objects.requireNonNull(fields, "fields must not be null"));
        requiredFields = Set.copyOf(Objects.requireNonNull(requiredFields, "requiredFields must not be null"));
    }
}
