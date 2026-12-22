package io.saasforge.workflow.core.form;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowFormDataValidator {

    public void validateForDraft(WorkflowFormSchema schema, Map<String, Object> data) {
        validate(schema, data, false);
    }

    public void validateForSubmit(WorkflowFormSchema schema, Map<String, Object> data) {
        validate(schema, data, true);
    }

    private void validate(WorkflowFormSchema schema, Map<String, Object> data, boolean enforceRequired) {
        Map<String, Object> requiredData = new LinkedHashMap<>(Objects.requireNonNull(
                data,
                "data must not be null"
        ));
        Map<String, WorkflowFormField> fields = new LinkedHashMap<>();
        schema.fields().forEach(field -> fields.put(field.key(), field));
        List<WorkflowFormFieldError> errors = new ArrayList<>();

        for (String key : requiredData.keySet()) {
            if (!fields.containsKey(key)) {
                add(errors, key, "UNKNOWN_FIELD", "field is not present in the writable schema");
            }
        }
        for (WorkflowFormField field : schema.fields()) {
            boolean visible = conditionsMatch(field.visibleWhen(), requiredData);
            if (requiredData.containsKey(field.key()) && !visible) {
                add(errors, field.key(), "HIDDEN_FIELD", "hidden field cannot be submitted");
                continue;
            }
            Object value = requiredData.get(field.key());
            boolean required = enforceRequired && (field.required()
                    || (!field.requiredWhen().isEmpty() && conditionsMatch(field.requiredWhen(), requiredData)));
            if (required && isEmpty(value)) {
                add(errors, field.key(), "REQUIRED", "field is required");
                continue;
            }
            if (value == null && requiredData.containsKey(field.key())) {
                add(errors, field.key(), "NULL_NOT_ALLOWED", "explicit null value is not allowed");
                continue;
            }
            if (!requiredData.containsKey(field.key())) {
                continue;
            }
            if (!required && isBlankOptionalText(field, value)) {
                continue;
            }
            validateValue(field, value, errors);
        }

        if (!errors.isEmpty()) {
            throw WorkflowFormException.validationFailed(errors);
        }
    }

    private void validateValue(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        switch (field.type()) {
            case TEXT, TEXTAREA -> validateText(field, value, errors);
            case INTEGER -> validateInteger(field, value, errors);
            case DECIMAL -> validateDecimal(field, value, errors);
            case BOOLEAN -> requireType(field, value, Boolean.class, errors);
            case DATE -> validateDate(field, value, errors);
            case DATETIME -> validateDateTime(field, value, errors);
            case SELECT -> validateSelect(field, value, errors);
            case MULTI_SELECT -> validateMultiSelect(field, value, errors);
            case FILE_REF -> validateFileRef(field, value, errors);
            case JSON_OBJECT -> validateJsonObject(field, value, errors);
        }
    }

    private void validateText(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof String text)) {
            invalidType(field, errors);
            return;
        }
        if (field.minLength() != null && text.length() < field.minLength()) {
            add(errors, field.key(), "BELOW_MIN_LENGTH", "text is shorter than the configured minimum");
        }
        if (field.maxLength() != null && text.length() > field.maxLength()) {
            add(errors, field.key(), "ABOVE_MAX_LENGTH", "text is longer than the configured maximum");
        }
    }

    private void validateInteger(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        BigDecimal number = number(value);
        if (number == null || number.stripTrailingZeros().scale() > 0) {
            invalidType(field, errors);
            return;
        }
        validateRange(field, number, errors);
    }

    private void validateDecimal(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        BigDecimal number = number(value);
        if (number == null) {
            invalidType(field, errors);
            return;
        }
        if (field.decimalScale() != null && Math.max(number.scale(), 0) > field.decimalScale()) {
            add(errors, field.key(), "INVALID_DECIMAL_SCALE", "decimal scale exceeds the configured limit");
        }
        validateRange(field, number, errors);
    }

    private void validateRange(
            WorkflowFormField field,
            BigDecimal value,
            List<WorkflowFormFieldError> errors
    ) {
        if (field.minimum() != null && value.compareTo(field.minimum()) < 0) {
            add(errors, field.key(), "BELOW_MINIMUM", "number is below the configured minimum");
        }
        if (field.maximum() != null && value.compareTo(field.maximum()) > 0) {
            add(errors, field.key(), "ABOVE_MAXIMUM", "number is above the configured maximum");
        }
    }

    private void validateDate(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof String text)) {
            invalidType(field, errors);
            return;
        }
        try {
            LocalDate.parse(text);
        } catch (DateTimeParseException exception) {
            add(errors, field.key(), "INVALID_DATE", "date must use ISO-8601 format");
        }
    }

    private void validateDateTime(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof String text)) {
            invalidType(field, errors);
            return;
        }
        try {
            OffsetDateTime.parse(text);
        } catch (DateTimeParseException exception) {
            add(errors, field.key(), "INVALID_DATETIME", "datetime must use ISO-8601 offset format");
        }
    }

    private void validateSelect(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof String selected)) {
            invalidType(field, errors);
            return;
        }
        if (!field.options().isEmpty() && !field.options().contains(selected)) {
            add(errors, field.key(), "INVALID_OPTION", "selected value is not configured");
        }
    }

    private void validateMultiSelect(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof List<?> selected) || selected.stream().anyMatch(item -> !(item instanceof String))) {
            invalidType(field, errors);
            return;
        }
        if (!field.options().isEmpty()) {
            for (Object item : selected) {
                if (!field.options().contains(item)) {
                    add(errors, field.key(), "INVALID_OPTION", "selected value is not configured");
                    return;
                }
            }
        }
    }

    private void validateFileRef(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof String reference) || reference.isBlank()) {
            invalidType(field, errors);
        }
    }

    private void validateJsonObject(
            WorkflowFormField field,
            Object value,
            List<WorkflowFormFieldError> errors
    ) {
        if (!(value instanceof Map<?, ?> object) || object.keySet().stream().anyMatch(key -> !(key instanceof String))) {
            invalidType(field, errors);
        }
    }

    private void requireType(
            WorkflowFormField field,
            Object value,
            Class<?> expected,
            List<WorkflowFormFieldError> errors
    ) {
        if (!expected.isInstance(value)) {
            invalidType(field, errors);
        }
    }

    private BigDecimal number(Object value) {
        if (!(value instanceof Number number)) {
            return null;
        }
        try {
            return value instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private boolean conditionsMatch(List<WorkflowFormCondition> conditions, Map<String, Object> data) {
        return conditions.isEmpty() || conditions.stream().allMatch(condition -> matches(condition, data));
    }

    private boolean matches(WorkflowFormCondition condition, Map<String, Object> data) {
        Object actual = data.get(condition.field());
        return switch (condition.operator()) {
            case EQUALS -> java.util.Objects.equals(actual, condition.value());
            case NOT_EQUALS -> !java.util.Objects.equals(actual, condition.value());
            case CONTAINS -> contains(actual, condition.value());
            case NOT_EMPTY -> !isEmpty(actual);
        };
    }

    private boolean contains(Object actual, Object expected) {
        if (actual instanceof String text && expected instanceof String part) {
            return text.contains(part);
        }
        return actual instanceof Collection<?> collection && collection.contains(expected);
    }

    private boolean isEmpty(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String text) {
            return text.isBlank();
        }
        if (value instanceof Collection<?> collection) {
            return collection.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        return false;
    }

    private boolean isBlankOptionalText(WorkflowFormField field, Object value) {
        return (field.type() == WorkflowFormFieldType.TEXT || field.type() == WorkflowFormFieldType.TEXTAREA)
                && value instanceof String text
                && text.isBlank();
    }

    private void invalidType(WorkflowFormField field, List<WorkflowFormFieldError> errors) {
        add(errors, field.key(), "INVALID_TYPE", "value does not match field type " + field.type());
    }

    private void add(List<WorkflowFormFieldError> errors, String field, String code, String message) {
        errors.add(new WorkflowFormFieldError(field, code, message));
    }
}
