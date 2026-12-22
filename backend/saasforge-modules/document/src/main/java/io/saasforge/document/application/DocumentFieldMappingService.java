package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentValueTransform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.TemporalAccessor;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class DocumentFieldMappingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentFieldMappingService.class);
    private static final Pattern PATH_SEGMENT = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)(?:\\[(\\d+)])?");

    public DocumentFieldMappingResult map(
            DocumentTemplateMappingDefinition definition,
            Map<String, Object> businessData
    ) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(businessData, "businessData must not be null");
        if (definition.fields().isEmpty()) {
            return directFields(businessData);
        }
        Map<String, String> fields = new LinkedHashMap<>();
        Set<String> requiredFields = new LinkedHashSet<>();
        for (DocumentFieldMappingRule rule : definition.fields()) {
            if (rule.required()) {
                requiredFields.add(rule.targetField());
            }
            Optional<Object> sourceValue = readPath(businessData, rule.sourcePath());
            Object value = sourceValue.orElse(rule.defaultValue());
            if (value == null || isBlank(value)) {
                requireValue(rule);
                continue;
            }
            fields.put(rule.targetField(), mapValue(rule, value));
        }
        DocumentFieldMappingResult result = new DocumentFieldMappingResult(fields, requiredFields);
        log.info("documentFieldsMapped ruleCount={} mappedFieldCount={} requiredFieldCount={}",
                definition.fields().size(), result.fields().size(), result.requiredFields().size());
        return result;
    }

    private static DocumentFieldMappingResult directFields(Map<String, Object> businessData) {
        Map<String, String> fields = new LinkedHashMap<>();
        businessData.forEach((key, value) -> {
            if (key != null && !key.isBlank() && isDirectFieldValue(value)) {
                fields.put(key, String.valueOf(value));
            }
        });
        DocumentFieldMappingResult result = new DocumentFieldMappingResult(fields, Set.of());
        log.info("documentFieldsMapped ruleCount={} mappedFieldCount={} requiredFieldCount={}",
                0, result.fields().size(), result.requiredFields().size());
        return result;
    }

    private static boolean isDirectFieldValue(Object value) {
        return value instanceof CharSequence
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof TemporalAccessor;
    }

    private static String mapValue(DocumentFieldMappingRule rule, Object value) {
        if (rule.type() == DocumentFieldMappingType.CHECKBOX) {
            boolean selected = booleanValue(value, rule.sourcePath());
            if (rule.invertBoolean()) {
                selected = !selected;
            }
            return selected ? rule.onValue() : rule.offValue();
        }
        return applyTransforms(value, rule.transforms());
    }

    private static String applyTransforms(Object value, List<DocumentValueTransform> transforms) {
        Object current = value;
        for (DocumentValueTransform transform : transforms) {
            current = switch (transform) {
                case JOIN -> join(current);
                case TRIM -> String.valueOf(current).trim();
                case UPPERCASE -> String.valueOf(current).toUpperCase(Locale.ROOT);
                case DECIMAL -> decimal(current);
                case DATE -> date(current);
            };
        }
        return String.valueOf(current);
    }

    private static String join(Object value) {
        if (value instanceof Collection<?> collection) {
            return collection.stream()
                    .filter(Objects::nonNull)
                    .map(String::valueOf)
                    .collect(Collectors.joining(", "));
        }
        return String.valueOf(value);
    }

    private static String decimal(Object value) {
        return new BigDecimal(String.valueOf(value).trim()).toPlainString();
    }

    private static String date(Object value) {
        if (value instanceof LocalDate localDate) {
            return localDate.toString();
        }
        if (value instanceof TemporalAccessor temporal) {
            return LocalDate.from(temporal).toString();
        }
        return LocalDate.parse(String.valueOf(value).trim()).toString();
    }

    private static boolean booleanValue(Object value, String sourcePath) {
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        String normalized = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "true", "yes", "1", "on" -> true;
            case "false", "no", "0", "off" -> false;
            default -> throw new IllegalArgumentException(
                    "invalid checkbox value at sourcePath=%s: %s".formatted(sourcePath, value)
            );
        };
    }

    private static Optional<Object> readPath(Map<String, Object> source, String path) {
        Object current = source;
        for (String segment : path.split("\\.", -1)) {
            Matcher matcher = PATH_SEGMENT.matcher(segment);
            if (!matcher.matches()) {
                throw new IllegalArgumentException("invalid business data path: " + path);
            }
            if (!(current instanceof Map<?, ?> map)) {
                return Optional.empty();
            }
            current = map.get(matcher.group(1));
            if (current == null) {
                return Optional.empty();
            }
            String index = matcher.group(2);
            if (index != null) {
                if (!(current instanceof List<?> list)) {
                    return Optional.empty();
                }
                int position = Integer.parseInt(index);
                if (position >= list.size()) {
                    return Optional.empty();
                }
                current = list.get(position);
                if (current == null) {
                    return Optional.empty();
                }
            }
        }
        return Optional.of(current);
    }

    private static boolean isBlank(Object value) {
        return value instanceof String text && text.isBlank();
    }

    private static void requireValue(DocumentFieldMappingRule rule) {
        if (rule.required()) {
            throw new IllegalArgumentException(
                    "required document mapping value is missing: targetField=%s, sourcePath=%s".formatted(
                            rule.targetField(),
                            rule.sourcePath()
                    )
            );
        }
    }
}
