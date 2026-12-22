package io.saasforge.document.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@JsonIgnoreProperties(ignoreUnknown = false)
public record DocumentTemplateMappingDefinition(
        List<DocumentFieldMappingRule> fields
) {

    public DocumentTemplateMappingDefinition {
        fields = List.copyOf(Objects.requireNonNull(fields, "fields must not be null"));
        Set<String> targetFields = new HashSet<>();
        for (DocumentFieldMappingRule field : fields) {
            if (!targetFields.add(field.targetField())) {
                throw new IllegalArgumentException("duplicate targetField: " + field.targetField());
            }
        }
    }
}
