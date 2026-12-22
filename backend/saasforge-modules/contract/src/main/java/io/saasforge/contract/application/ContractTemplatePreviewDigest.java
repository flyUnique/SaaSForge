package io.saasforge.contract.application;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.esign.domain.EsignSignFieldPositionType;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ContractTemplatePreviewDigest {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    private ContractTemplatePreviewDigest() {
    }

    public static String calculate(
            Long appId,
            Long templateId,
            Long versionId,
            Long documentTemplateId,
            Long documentRevisionId,
            Long documentMappingId,
            Map<String, Object> sampleData,
            List<ContractSignFieldDefinition> signFields
    ) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("appId", positiveId(appId, "appId"));
        root.put("templateId", positiveId(templateId, "templateId"));
        root.put("versionId", positiveId(versionId, "versionId"));
        root.put("documentTemplateId", positiveId(documentTemplateId, "documentTemplateId"));
        root.put("documentRevisionId", positiveId(documentRevisionId, "documentRevisionId"));
        root.put("documentMappingId", positiveId(documentMappingId, "documentMappingId"));
        root.put("sampleData", Objects.requireNonNull(sampleData, "sampleData must not be null"));

        List<Map<String, Object>> placements = new ArrayList<>();
        for (ContractSignFieldDefinition field : List.copyOf(Objects.requireNonNull(
                signFields, "signFields must not be null"))) {
            Objects.requireNonNull(field, "signField must not be null");
            if (field.positionType() != EsignSignFieldPositionType.KEYWORD) {
                continue;
            }
            Map<String, Object> placement = new LinkedHashMap<>();
            placement.put("fieldKey", requireText(field.fieldKey(), "fieldKey"));
            placement.put("keyword", requireText(field.keyword(), "keyword"));
            placement.put("keywordOffsetX", canonicalOptionalDecimal(field.keywordOffsetX()));
            placement.put("keywordOffsetY", canonicalOptionalDecimal(field.keywordOffsetY()));
            Integer occurrence = field.keywordOccurrence();
            if (occurrence == null || occurrence < 1) {
                throw new IllegalArgumentException("keywordOccurrence must be positive");
            }
            placement.put("keywordOccurrence", occurrence);
            placements.add(placement);
        }
        root.put("keywordPlacements", placements);
        return sha256(canonicalJson(root));
    }

    private static long positiveId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String canonicalOptionalDecimal(String value) {
        if (value == null) {
            return null;
        }
        if (value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw new IllegalArgumentException("keyword offset exceeds the decimal input limit");
        }
        if (value.isBlank()) {
            return null;
        }
        try {
            return canonicalNumber(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("keyword offset must be a decimal", exception);
        }
    }

    private static String canonicalJson(Object value) {
        StringBuilder output = new StringBuilder();
        appendCanonical(output, value);
        return output.toString();
    }

    private static void appendCanonical(StringBuilder output, Object value) {
        if (value == null) {
            output.append("null");
        } else if (value instanceof CharSequence text) {
            output.append(quoted(text.toString()));
        } else if (value instanceof Boolean bool) {
            output.append(bool);
        } else if (value instanceof Number number) {
            output.append(canonicalNumber(number));
        } else if (value instanceof Map<?, ?> map) {
            appendMap(output, map);
        } else if (value instanceof List<?> list) {
            appendIterable(output, list);
        } else if (value.getClass().isArray()) {
            appendArray(output, value);
        } else if (value instanceof Enum<?> enumValue) {
            output.append(quoted(enumValue.name()));
        } else {
            throw new IllegalArgumentException("sampleData contains a non-JSON value");
        }
    }

    private static void appendMap(StringBuilder output, Map<?, ?> map) {
        TreeMap<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("JSON object keys must be strings");
            }
            sorted.put(key, entry.getValue());
        }
        output.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : sorted.entrySet()) {
            if (!first) {
                output.append(',');
            }
            first = false;
            output.append(quoted(entry.getKey())).append(':');
            appendCanonical(output, entry.getValue());
        }
        output.append('}');
    }

    private static void appendIterable(StringBuilder output, Iterable<?> values) {
        output.append('[');
        boolean first = true;
        for (Object value : values) {
            if (!first) {
                output.append(',');
            }
            first = false;
            appendCanonical(output, value);
        }
        output.append(']');
    }

    private static void appendArray(StringBuilder output, Object values) {
        output.append('[');
        for (int index = 0; index < Array.getLength(values); index++) {
            if (index > 0) {
                output.append(',');
            }
            appendCanonical(output, Array.get(values, index));
        }
        output.append(']');
    }

    private static String canonicalNumber(Number value) {
        if ((value instanceof Double doubleValue && !Double.isFinite(doubleValue))
                || (value instanceof Float floatValue && !Float.isFinite(floatValue))) {
            throw new IllegalArgumentException("JSON numbers must be finite");
        }
        if (value instanceof BigDecimal decimal) {
            return canonicalNumber(decimal);
        }
        String input = value.toString();
        if (input.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw new IllegalArgumentException("JSON number exceeds the decimal input limit");
        }
        try {
            return canonicalNumber(new BigDecimal(input));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("JSON number is invalid", exception);
        }
    }

    private static String canonicalNumber(BigDecimal value) {
        BigDecimal checked = bounded(value);
        if (checked.signum() == 0) {
            return "0";
        }
        BigDecimal stripped = bounded(checked.stripTrailingZeros());
        return stripped.toPlainString();
    }

    private static BigDecimal bounded(BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw new IllegalArgumentException("decimal exceeds the normalization limit");
        }
        return value;
    }

    private static String quoted(String value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("JSON string is invalid", exception);
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
