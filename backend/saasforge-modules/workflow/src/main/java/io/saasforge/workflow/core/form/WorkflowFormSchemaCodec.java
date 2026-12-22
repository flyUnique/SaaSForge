package io.saasforge.workflow.core.form;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class WorkflowFormSchemaCodec {

    private WorkflowFormSchemaCodec() {
    }

    public static Optional<WorkflowFormSchema> decodeFromNodeConfig(Map<String, Object> config) {
        Object rawForm = config.get("form");
        if (rawForm == null) {
            return Optional.empty();
        }
        Map<String, Object> form = requireStringObjectMap(rawForm, "config.form");
        return Optional.of(new WorkflowFormSchema(
                requireText(form.get("formCode"), "formCode"),
                requirePositiveInt(form.get("schemaVersion"), "schemaVersion"),
                decodeFields(form.get("fields"))
        ));
    }

    public static Map<String, Object> encode(WorkflowFormSchema schema) {
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("formCode", schema.formCode());
        form.put("schemaVersion", schema.schemaVersion());
        form.put("fields", schema.fields().stream().map(WorkflowFormSchemaCodec::encodeField).toList());
        return Collections.unmodifiableMap(form);
    }

    private static List<WorkflowFormField> decodeFields(Object rawFields) {
        List<?> fields = requireList(rawFields, "fields");
        List<WorkflowFormField> decoded = new ArrayList<>();
        for (int index = 0; index < fields.size(); index++) {
            String path = "fields[" + index + "]";
            Map<String, Object> field = requireStringObjectMap(fields.get(index), path);
            decoded.add(new WorkflowFormField(
                    requireText(field.get("key"), path + ".key"),
                    requireEnum(field.get("type"), WorkflowFormFieldType.class, path + ".type"),
                    requireEnum(field.get("storage"), WorkflowFormStorage.class, path + ".storage"),
                    requireText(field.get("label"), path + ".label"),
                    optionalBoolean(field.get("required"), path + ".required", false),
                    requireEnum(field.get("sensitivity"), WorkflowFormSensitivity.class, path + ".sensitivity"),
                    optionalInt(field.get("minLength"), path + ".minLength"),
                    optionalInt(field.get("maxLength"), path + ".maxLength"),
                    optionalDecimal(field.get("minimum"), path + ".minimum"),
                    optionalDecimal(field.get("maximum"), path + ".maximum"),
                    optionalInt(field.get("decimalScale"), path + ".decimalScale"),
                    optionalText(field.get("formatCode"), path + ".formatCode"),
                    optionalText(field.get("dictionaryCode"), path + ".dictionaryCode"),
                    optionalStringList(field.get("options"), path + ".options"),
                    WorkflowFormValues.immutableCopy(field.get("defaultValue")),
                    decodeConditions(field.get("visibleWhen"), path + ".visibleWhen"),
                    decodeConditions(field.get("requiredWhen"), path + ".requiredWhen")
            ));
        }
        return List.copyOf(decoded);
    }

    private static List<WorkflowFormCondition> decodeConditions(Object rawConditions, String path) {
        if (rawConditions == null) {
            return List.of();
        }
        List<?> conditions = requireList(rawConditions, path);
        List<WorkflowFormCondition> decoded = new ArrayList<>();
        for (int index = 0; index < conditions.size(); index++) {
            String conditionPath = path + "[" + index + "]";
            Map<String, Object> condition = requireStringObjectMap(conditions.get(index), conditionPath);
            decoded.add(new WorkflowFormCondition(
                    requireText(condition.get("field"), conditionPath + ".field"),
                    requireEnum(
                            condition.get("operator"),
                            WorkflowFormConditionOperator.class,
                            conditionPath + ".operator"
                    ),
                    WorkflowFormValues.immutableCopy(condition.get("value"))
            ));
        }
        return List.copyOf(decoded);
    }

    private static Map<String, Object> encodeField(WorkflowFormField field) {
        Map<String, Object> encoded = new LinkedHashMap<>();
        encoded.put("key", field.key());
        encoded.put("type", field.type().name());
        encoded.put("storage", field.storage().name());
        encoded.put("label", field.label());
        encoded.put("required", field.required());
        encoded.put("sensitivity", field.sensitivity().name());
        putIfNotNull(encoded, "minLength", field.minLength());
        putIfNotNull(encoded, "maxLength", field.maxLength());
        putIfNotNull(encoded, "minimum", field.minimum());
        putIfNotNull(encoded, "maximum", field.maximum());
        putIfNotNull(encoded, "decimalScale", field.decimalScale());
        putIfNotNull(encoded, "formatCode", field.formatCode());
        putIfNotNull(encoded, "dictionaryCode", field.dictionaryCode());
        encoded.put("options", field.options());
        putIfNotNull(encoded, "defaultValue", field.defaultValue());
        encoded.put("visibleWhen", field.visibleWhen().stream()
                .map(WorkflowFormSchemaCodec::encodeCondition)
                .toList());
        encoded.put("requiredWhen", field.requiredWhen().stream()
                .map(WorkflowFormSchemaCodec::encodeCondition)
                .toList());
        return Collections.unmodifiableMap(encoded);
    }

    private static Map<String, Object> encodeCondition(WorkflowFormCondition condition) {
        Map<String, Object> encoded = new LinkedHashMap<>();
        encoded.put("field", condition.field());
        encoded.put("operator", condition.operator().name());
        putIfNotNull(encoded, "value", condition.value());
        return Collections.unmodifiableMap(encoded);
    }

    private static Map<String, Object> requireStringObjectMap(Object raw, String path) {
        if (!(raw instanceof Map<?, ?> rawMap)) {
            throw invalidSchema(path, "must be an object");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        rawMap.forEach((key, value) -> {
            if (!(key instanceof String stringKey)) {
                throw invalidSchema(path, "must contain only string keys");
            }
            result.put(stringKey, value);
        });
        return result;
    }

    private static List<?> requireList(Object raw, String path) {
        if (!(raw instanceof List<?> list)) {
            throw invalidSchema(path, "must be an array");
        }
        return list;
    }

    private static String requireText(Object raw, String path) {
        if (!(raw instanceof String value) || value.isBlank()) {
            throw invalidSchema(path, "must be non-blank text");
        }
        return value;
    }

    private static String optionalText(Object raw, String path) {
        if (raw == null) {
            return null;
        }
        return requireText(raw, path);
    }

    private static int requirePositiveInt(Object raw, String path) {
        Integer value = optionalInt(raw, path);
        if (value == null || value <= 0) {
            throw invalidSchema(path, "must be a positive integer");
        }
        return value;
    }

    private static Integer optionalInt(Object raw, String path) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number number)) {
            throw invalidSchema(path, "must be an integer");
        }
        long longValue = number.longValue();
        if (number.doubleValue() != longValue || longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
            throw invalidSchema(path, "must be an integer");
        }
        return (int) longValue;
    }

    private static BigDecimal optionalDecimal(Object raw, String path) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Number number)) {
            throw invalidSchema(path, "must be numeric");
        }
        try {
            return raw instanceof BigDecimal decimal ? decimal : new BigDecimal(number.toString());
        } catch (NumberFormatException exception) {
            throw invalidSchema(path, "must be numeric");
        }
    }

    private static boolean optionalBoolean(Object raw, String path, boolean defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        if (!(raw instanceof Boolean value)) {
            throw invalidSchema(path, "must be boolean");
        }
        return value;
    }

    private static List<String> optionalStringList(Object raw, String path) {
        if (raw == null) {
            return List.of();
        }
        List<?> values = requireList(raw, path);
        List<String> result = new ArrayList<>();
        for (int index = 0; index < values.size(); index++) {
            Object value = values.get(index);
            if (!(value instanceof String stringValue) || stringValue.isBlank()) {
                throw invalidSchema(path + "[" + index + "]", "must be non-blank text");
            }
            result.add(stringValue);
        }
        return List.copyOf(result);
    }

    private static <E extends Enum<E>> E requireEnum(Object raw, Class<E> type, String path) {
        String value = requireText(raw, path);
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw invalidSchema(path, "contains an unsupported value");
        }
    }

    private static void putIfNotNull(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    private static WorkflowFormException invalidSchema(String path, String message) {
        return WorkflowFormException.validationFailed(List.of(
                new WorkflowFormFieldError(path, "INVALID_SCHEMA", message)
        ));
    }
}
