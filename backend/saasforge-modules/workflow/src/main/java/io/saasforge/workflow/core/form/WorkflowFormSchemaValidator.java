package io.saasforge.workflow.core.form;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WorkflowFormSchemaValidator {

    public void validateStructure(WorkflowFormSchema schema) {
        List<WorkflowFormFieldError> errors = new ArrayList<>();
        validateStructure(schema, errors);
        if (!errors.isEmpty()) {
            throw WorkflowFormException.validationFailed(errors);
        }
    }

    public void validate(WorkflowFormSchema schema, WorkflowFormContract contract) {
        List<WorkflowFormFieldError> errors = new ArrayList<>();
        Map<String, WorkflowFormField> fields = validateStructure(schema, errors);
        validateContract(schema, contract, fields, errors);
        if (!errors.isEmpty()) {
            throw WorkflowFormException.validationFailed(errors);
        }
    }

    public void validateSubset(WorkflowFormSchema original, WorkflowFormSchema subset) {
        List<WorkflowFormFieldError> errors = new ArrayList<>();
        validateStructure(subset, errors);
        if (!original.formCode().equals(subset.formCode())) {
            add(errors, "formCode", "SUBSET_FORM_CODE_MISMATCH",
                    "schema subset must keep the original form code");
        }
        if (original.schemaVersion() != subset.schemaVersion()) {
            add(errors, "schemaVersion", "SUBSET_SCHEMA_VERSION_MISMATCH",
                    "schema subset must keep the original version");
        }
        Map<String, WorkflowFormField> originalFields = new LinkedHashMap<>();
        original.fields().forEach(field -> originalFields.putIfAbsent(field.key(), field));
        for (WorkflowFormField field : subset.fields()) {
            WorkflowFormField originalField = originalFields.get(field.key());
            if (originalField == null) {
                add(errors, field.key(), "SUBSET_FIELD_NOT_ALLOWED",
                        "schema subset cannot add fields");
            } else if (!originalField.equals(field)) {
                add(errors, field.key(), "SUBSET_FIELD_MODIFIED",
                        "schema subset cannot modify field definitions");
            }
        }
        if (!errors.isEmpty()) {
            throw WorkflowFormException.validationFailed(errors);
        }
    }

    private Map<String, WorkflowFormField> validateStructure(
            WorkflowFormSchema schema,
            List<WorkflowFormFieldError> errors
    ) {
        Map<String, WorkflowFormField> fields = new LinkedHashMap<>();
        for (WorkflowFormField field : schema.fields()) {
            if (fields.putIfAbsent(field.key(), field) != null) {
                add(errors, field.key(), "DUPLICATE_FIELD", "field key must be unique");
            }
        }

        Set<String> fieldKeys = fields.keySet();
        for (WorkflowFormField field : schema.fields()) {
            validateFieldStructure(field, fieldKeys, errors);
        }
        return fields;
    }

    private void validateFieldStructure(
            WorkflowFormField field,
            Set<String> fieldKeys,
            List<WorkflowFormFieldError> errors
    ) {
        if (field.minLength() != null && field.minLength() < 0) {
            add(errors, field.key() + ".minLength", "INVALID_MIN_LENGTH", "minimum length cannot be negative");
        }
        if (field.maxLength() != null && field.maxLength() < 0) {
            add(errors, field.key() + ".maxLength", "INVALID_MAX_LENGTH", "maximum length cannot be negative");
        }
        if (field.minLength() != null && field.maxLength() != null
                && field.minLength() > field.maxLength()) {
            add(errors, field.key(), "INVALID_LENGTH_RANGE", "minimum length cannot exceed maximum length");
        }
        if (field.minimum() != null && field.maximum() != null
                && field.minimum().compareTo(field.maximum()) > 0) {
            add(errors, field.key(), "INVALID_NUMERIC_RANGE", "minimum cannot exceed maximum");
        }
        if (field.decimalScale() != null && field.type() != WorkflowFormFieldType.DECIMAL) {
            add(errors, field.key() + ".decimalScale", "DECIMAL_SCALE_NOT_ALLOWED",
                    "decimal scale is only supported by DECIMAL fields");
        }
        if (field.decimalScale() != null && field.decimalScale() < 0) {
            add(errors, field.key() + ".decimalScale", "INVALID_DECIMAL_SCALE",
                    "decimal scale cannot be negative");
        }
        if (!field.options().isEmpty() && field.dictionaryCode() != null) {
            add(errors, field.key(), "OPTIONS_AND_DICTIONARY_CONFLICT",
                    "options and dictionaryCode are mutually exclusive");
        }
        if (field.defaultValue() != null && field.sensitivity() != WorkflowFormSensitivity.NORMAL) {
            add(errors, field.key() + ".defaultValue", "SENSITIVE_DEFAULT_NOT_ALLOWED",
                    "non-normal fields cannot define default values");
        }
        if (new HashSet<>(field.options()).size() != field.options().size()) {
            add(errors, field.key() + ".options", "DUPLICATE_OPTION", "options must be unique");
        }
        validateConditions(field.key() + ".visibleWhen", field.visibleWhen(), fieldKeys, errors);
        validateConditions(field.key() + ".requiredWhen", field.requiredWhen(), fieldKeys, errors);
    }

    private void validateConditions(
            String path,
            List<WorkflowFormCondition> conditions,
            Set<String> fieldKeys,
            List<WorkflowFormFieldError> errors
    ) {
        for (WorkflowFormCondition condition : conditions) {
            if (!fieldKeys.contains(condition.field())) {
                add(errors, path, "UNKNOWN_CONDITION_FIELD",
                        "condition references unregistered field " + condition.field());
            }
            if (condition.operator() != WorkflowFormConditionOperator.NOT_EMPTY && condition.value() == null) {
                add(errors, path, "CONDITION_VALUE_REQUIRED", "condition operator requires a value");
            }
            if (condition.operator() == WorkflowFormConditionOperator.NOT_EMPTY && condition.value() != null) {
                add(errors, path, "CONDITION_VALUE_NOT_ALLOWED", "NOT_EMPTY condition cannot contain a value");
            }
        }
    }

    private void validateContract(
            WorkflowFormSchema schema,
            WorkflowFormContract contract,
            Map<String, WorkflowFormField> fields,
            List<WorkflowFormFieldError> errors
    ) {
        if (!schema.formCode().equals(contract.formCode())) {
            add(errors, "formCode", "FORM_CODE_MISMATCH", "form code does not match handler contract");
        }
        if (schema.schemaVersion() < contract.minimumSchemaVersion()
                || schema.schemaVersion() > contract.maximumSchemaVersion()) {
            add(errors, "schemaVersion", "UNSUPPORTED_SCHEMA_VERSION",
                    "schema version is outside the handler's supported range");
        }

        for (String coreField : contract.coreFieldTypes().keySet()) {
            WorkflowFormField field = fields.get(coreField);
            if (field == null || field.storage() != WorkflowFormStorage.CORE) {
                boolean required = contract.requiredCoreFields().contains(coreField);
                add(
                        errors,
                        coreField,
                        required ? "REQUIRED_CORE_FIELD_MISSING" : "CORE_FIELD_MISSING",
                        required ? "required core field is missing" : "core field is missing"
                );
                continue;
            }
        }

        for (String requiredCoreField : contract.requiredCoreFields()) {
            WorkflowFormField field = fields.get(requiredCoreField);
            if (field == null || field.storage() != WorkflowFormStorage.CORE) {
                continue;
            }
            if (!field.required()) {
                add(errors, field.key(), "REQUIRED_CORE_FIELD_OPTIONAL",
                        "required core field cannot be changed to optional");
            }
            if (!field.visibleWhen().isEmpty()) {
                add(errors, field.key() + ".visibleWhen", "REQUIRED_CORE_FIELD_CANNOT_BE_HIDDEN",
                        "required core field cannot contain visibility conditions");
            }
        }

        for (WorkflowFormField field : schema.fields()) {
            validateFieldContract(field, contract, errors);
        }
    }

    private void validateFieldContract(
            WorkflowFormField field,
            WorkflowFormContract contract,
            List<WorkflowFormFieldError> errors
    ) {
        if (field.storage() == WorkflowFormStorage.CORE) {
            WorkflowFormFieldType expectedType = contract.coreFieldTypes().get(field.key());
            if (expectedType == null) {
                add(errors, field.key(), "CORE_FIELD_NOT_REGISTERED", "core field is not registered by the handler");
            } else if (expectedType != field.type()) {
                add(errors, field.key(), "CORE_FIELD_TYPE_MISMATCH",
                        "core field type does not match the handler contract");
            }
            Set<WorkflowFormSensitivity> allowedSensitivities = contract.allowedCoreSensitivities()
                    .getOrDefault(field.key(), Set.of());
            if (!allowedSensitivities.contains(field.sensitivity())) {
                add(errors, field.key() + ".sensitivity", "CORE_SENSITIVITY_NOT_ALLOWED",
                        "core field sensitivity is not allowed by the handler");
            }
        } else {
            if (!contract.extensionAllowed()) {
                add(errors, field.key(), "EXTENSION_NOT_ALLOWED", "extension fields are not allowed");
            }
            if (!contract.allowedExtensionTypes().contains(field.type())) {
                add(errors, field.key(), "EXTENSION_TYPE_NOT_ALLOWED",
                        "extension field type is not allowed by the handler");
            }
            if (!contract.allowedExtensionSensitivities().contains(field.sensitivity())) {
                add(errors, field.key() + ".sensitivity", "EXTENSION_SENSITIVITY_NOT_ALLOWED",
                        "extension field sensitivity is not allowed by the handler");
            }
        }

        if (field.formatCode() != null && !contract.allowedFormatCodes().contains(field.formatCode())) {
            add(errors, field.key() + ".formatCode", "FORMAT_CODE_NOT_ALLOWED",
                    "format code is not registered by the handler");
        }
        if (field.dictionaryCode() != null
                && !contract.allowedDictionaryCodes().contains(field.dictionaryCode())) {
            add(errors, field.key() + ".dictionaryCode", "DICTIONARY_CODE_NOT_ALLOWED",
                    "dictionary code is not registered by the handler");
        }
    }

    private void add(List<WorkflowFormFieldError> errors, String field, String code, String message) {
        errors.add(new WorkflowFormFieldError(field, code, message));
    }
}
