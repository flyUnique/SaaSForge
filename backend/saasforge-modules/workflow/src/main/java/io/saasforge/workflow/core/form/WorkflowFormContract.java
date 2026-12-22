package io.saasforge.workflow.core.form;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public record WorkflowFormContract(
        String formCode,
        int minimumSchemaVersion,
        int maximumSchemaVersion,
        Map<String, WorkflowFormFieldType> coreFieldTypes,
        Set<String> requiredCoreFields,
        Map<String, Set<WorkflowFormSensitivity>> allowedCoreSensitivities,
        boolean extensionAllowed,
        Set<WorkflowFormFieldType> allowedExtensionTypes,
        Set<WorkflowFormSensitivity> allowedExtensionSensitivities,
        Set<String> allowedFormatCodes,
        Set<String> allowedDictionaryCodes
) {

    public WorkflowFormContract {
        formCode = requireText(formCode, "formCode");
        coreFieldTypes = Map.copyOf(coreFieldTypes);
        requiredCoreFields = Set.copyOf(requiredCoreFields);
        Map<String, Set<WorkflowFormSensitivity>> sensitivities = new LinkedHashMap<>();
        allowedCoreSensitivities.forEach((key, value) -> sensitivities.put(key, Set.copyOf(value)));
        allowedCoreSensitivities = Map.copyOf(sensitivities);
        allowedExtensionTypes = Set.copyOf(allowedExtensionTypes);
        allowedExtensionSensitivities = Set.copyOf(allowedExtensionSensitivities);
        allowedFormatCodes = Set.copyOf(allowedFormatCodes);
        allowedDictionaryCodes = Set.copyOf(allowedDictionaryCodes);
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
