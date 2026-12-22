package io.saasforge.expression.application;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ExpressionContextSanitizer {
    private final ExpressionHardLimits limits;
    private final ExpressionDigestService digests;

    public ExpressionContextSanitizer() {
        this(ExpressionHardLimits.defaults(), new ExpressionDigestService());
    }

    public ExpressionContextSanitizer(ExpressionHardLimits limits, ExpressionDigestService digests) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.digests = Objects.requireNonNull(digests, "digests");
    }

    public Map<String, Object> sanitize(Map<String, Object> context, ExpressionContextSchema schema) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(schema, "schema");
        Map<String, Object> copied = copyMap(context, 0);
        validateSchema(copied, schema);
        try {
            if (digests.canonicalJson(copied).getBytes(StandardCharsets.UTF_8).length > limits.contextBytes()) {
                throw inputLimitExceeded();
            }
        } catch (IllegalArgumentException exception) {
            throw contextInvalid();
        }
        return copied;
    }

    private Map<String, Object> copyMap(Map<?, ?> source, int depth) {
        ensureDepth(depth);
        ensureEntries(source.size());
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw contextInvalid();
            }
            copied.put(key, copyValue(entry.getValue(), depth + 1));
        }
        return Collections.unmodifiableMap(copied);
    }

    private List<Object> copyList(List<?> source, int depth) {
        ensureDepth(depth);
        ensureEntries(source.size());
        List<Object> copied = new ArrayList<>(source.size());
        for (Object value : source) {
            copied.add(copyValue(value, depth + 1));
        }
        return Collections.unmodifiableList(copied);
    }

    private Object copyValue(Object value, int depth) {
        if (value == null || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number number) {
            return normalizeNumber(number);
        }
        if (value instanceof String stringValue) {
            if (stringValue.getBytes(StandardCharsets.UTF_8).length > limits.stringBytes()) {
                throw inputLimitExceeded();
            }
            return stringValue;
        }
        if (value instanceof Map<?, ?> map) {
            return copyMap(map, depth);
        }
        if (value instanceof List<?> list) {
            return copyList(list, depth);
        }
        throw contextInvalid();
    }

    private BigDecimal normalizeNumber(Number number) {
        try {
            BigDecimal normalized = JsonNumberNormalizer.normalize(number);
            if (ExpressionDigestService.plainNumberLength(normalized) > limits.contextBytes()) {
                throw inputLimitExceeded();
            }
            return normalized;
        } catch (IllegalArgumentException exception) {
            throw contextInvalid();
        }
    }

    private void validateSchema(Map<String, Object> context, ExpressionContextSchema schema) {
        for (ExpressionSchemaField field : schema.fields()) {
            Object value = valueAt(context, field.path());
            if (value == Missing.VALUE) {
                if (field.required()) {
                    throw contextInvalid();
                }
                continue;
            }
            if (value == null) {
                if (!field.nullable()) {
                    throw contextInvalid();
                }
                continue;
            }
            if (!matches(field, value)) {
                throw contextInvalid();
            }
        }
    }

    private Object valueAt(Map<String, Object> context, String path) {
        Object current = context;
        String normalized = path.startsWith("/") ? path.substring(1).replace('/', '.') : path;
        for (String segment : normalized.split("\\.")) {
            if (!(current instanceof Map<?, ?> map) || !map.containsKey(segment)) {
                return Missing.VALUE;
            }
            current = map.get(segment);
        }
        return current;
    }

    private boolean matches(ExpressionSchemaField field, Object value) {
        return switch (field.type()) {
            case NULL -> value == null;
            case BOOLEAN -> value instanceof Boolean;
            case NUMBER -> value instanceof BigDecimal;
            case STRING -> value instanceof String;
            case LIST -> value instanceof List<?> list
                    && list.stream().allMatch(element -> element != null
                    && matchesScalar(field.elementType(), element));
            case OBJECT -> value instanceof Map<?, ?>;
        };
    }

    private boolean matchesScalar(ExpressionValueType type, Object value) {
        return switch (type) {
            case BOOLEAN -> value instanceof Boolean;
            case NUMBER -> value instanceof BigDecimal;
            case STRING -> value instanceof String;
            default -> false;
        };
    }

    private void ensureDepth(int depth) {
        if (depth > limits.contextDepth()) {
            throw inputLimitExceeded();
        }
    }

    private void ensureEntries(int size) {
        if (size > limits.collectionEntries()) {
            throw inputLimitExceeded();
        }
    }

    private static ExpressionException contextInvalid() {
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID,
                "Expression context is invalid");
    }

    private static ExpressionException inputLimitExceeded() {
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_INPUT_LIMIT_EXCEEDED,
                "Expression input limit exceeded");
    }

    private enum Missing {
        VALUE
    }
}
