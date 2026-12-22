package io.saasforge.document.application;

import java.util.Map;
import java.util.Set;

public record GenerateDocumentCommand(
        Long appId,
        String templateCode,
        String templateVersion,
        String mappingCode,
        Map<String, String> fields,
        Map<String, Object> businessData,
        Set<String> requiredFields
) {

    public GenerateDocumentCommand {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
        businessData = businessData == null ? Map.of() : Map.copyOf(businessData);
        requiredFields = requiredFields == null ? Set.of() : Set.copyOf(requiredFields);
    }
}
