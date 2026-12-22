package io.saasforge.document.domain;

import java.util.List;
import java.util.Objects;

public record DocumentFieldMappingRule(
        String targetField,
        String sourcePath,
        DocumentFieldMappingType type,
        boolean required,
        String defaultValue,
        List<DocumentValueTransform> transforms,
        String onValue,
        String offValue,
        boolean invertBoolean
) {

    public DocumentFieldMappingRule {
        requireText(targetField, "targetField");
        requireText(sourcePath, "sourcePath");
        type = Objects.requireNonNull(type, "type must not be null");
        transforms = transforms == null ? List.of() : List.copyOf(transforms);
        if (type == DocumentFieldMappingType.CHECKBOX) {
            requireText(onValue, "onValue");
            requireText(offValue, "offValue");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
