package io.saasforge.bi.adapter.persistence.mybatis;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class BiPersistenceJson {

    private final ObjectMapper objectMapper;

    public BiPersistenceJson(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper").rebuild().findAndAddModules()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
                .nodeFactory(JsonNodeFactory.instance).build();
    }

    public String write(Object value, String field) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw invalid(field, exception);
        }
    }

    public <T> T read(String value, Class<T> type, String field) {
        try {
            return objectMapper.readValue(Objects.requireNonNull(value, field), type);
        } catch (RuntimeException exception) {
            throw invalid(field, exception);
        }
    }

    public <T> List<T> readList(String value, TypeReference<List<T>> type, String field) {
        try {
            return List.copyOf(objectMapper.readValue(Objects.requireNonNull(value, field), type));
        } catch (RuntimeException exception) {
            throw invalid(field, exception);
        }
    }

    public String canonicalObject(String value, String field) {
        return canonicalJson(value, field, true);
    }

    public String canonicalArray(String value, String field) {
        return canonicalJson(value, field, false);
    }

    public String validationStatus(BiValidationResult validation) {
        return validation == null ? null : validation.valid() ? "VALID" : "INVALID";
    }

    public String validationPayload(BiValidationResult validation) {
        return validation == null ? null : write(new ValidationPayload(validation.issues()),
                "validationSummaryPayload");
    }

    public BiValidationResult validation(
            String status,
            String digest,
            String payload,
            Instant validatedAt
    ) {
        if (status == null && digest == null && payload == null && validatedAt == null) {
            return null;
        }
        if (status == null || digest == null || payload == null || validatedAt == null) {
            throw new IllegalArgumentException("validation tuple must be complete or absent");
        }
        boolean valid = switch (status) {
            case "VALID" -> true;
            case "INVALID" -> false;
            default -> throw new IllegalArgumentException("validationStatus contains unknown value");
        };
        ValidationPayload summary = read(payload, ValidationPayload.class,
                "validationSummaryPayload");
        return new BiValidationResult(valid, digest, summary.issues(), validatedAt);
    }

    public ScalarPayload scalarPayload(BiScalar scalar) {
        if (scalar == null) {
            return null;
        }
        String value = switch (scalar.type()) {
            case NULL -> null;
            case STRING -> (String) scalar.value();
            case BOOLEAN -> scalar.value().toString();
            case INTEGER -> scalar.value().toString();
            case DECIMAL -> ((BigDecimal) scalar.value()).toPlainString();
            case DATE -> scalar.value().toString();
            case INSTANT -> scalar.value().toString();
        };
        return new ScalarPayload(scalar.type().name(), value);
    }

    public BiScalar scalar(ScalarPayload payload, String field) {
        if (payload == null) {
            return null;
        }
        try {
            BiScalarType type = BiScalarType.valueOf(payload.type());
            Object value = switch (type) {
                case NULL -> null;
                case STRING -> payload.value();
                case BOOLEAN -> parseBoolean(payload.value());
                case INTEGER -> Long.valueOf(payload.value());
                case DECIMAL -> new BigDecimal(payload.value());
                case DATE -> LocalDate.parse(payload.value());
                case INSTANT -> Instant.parse(payload.value());
            };
            return new BiScalar(type, value);
        } catch (RuntimeException exception) {
            throw invalid(field, exception);
        }
    }

    public <E extends Enum<E>> E enumeration(String value, Class<E> type, String field) {
        try {
            return Enum.valueOf(type, Objects.requireNonNull(value, field));
        } catch (RuntimeException exception) {
            throw invalid(field, exception);
        }
    }

    private static Boolean parseBoolean(String value) {
        if (!"true".equals(value) && !"false".equals(value)) {
            throw new IllegalArgumentException("boolean scalar must be true or false");
        }
        return Boolean.valueOf(value);
    }

    private String canonicalJson(String value, String field, boolean object) {
        try {
            JsonNode root = objectMapper.readTree(Objects.requireNonNull(value, field));
            if (root == null || (object ? !root.isObject() : !root.isArray())) {
                throw new IllegalArgumentException(
                        field + (object ? " must be a JSON object" : " must be a JSON array"));
            }
            return objectMapper.writeValueAsString(sortRecursively(root));
        } catch (RuntimeException exception) {
            throw invalid(field, exception);
        }
    }

    private JsonNode sortRecursively(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = objectMapper.createObjectNode();
            List<String> names = new ArrayList<>();
            node.propertyNames().iterator().forEachRemaining(names::add);
            names.sort(Comparator.naturalOrder());
            for (String name : names) {
                sorted.set(name, sortRecursively(node.get(name)));
            }
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode sorted = objectMapper.createArrayNode();
            node.forEach(value -> sorted.add(sortRecursively(value)));
            return sorted;
        }
        if (node.isNumber()) {
            BigDecimal value = node.isIntegralNumber()
                    ? new BigDecimal(node.bigIntegerValue())
                    : node.decimalValue();
            value = value.stripTrailingZeros();
            if (value.signum() == 0) {
                value = BigDecimal.ZERO;
            }
            return objectMapper.getNodeFactory().numberNode(value);
        }
        return node.deepCopy();
    }

    private static IllegalArgumentException invalid(String field, Exception exception) {
        return new IllegalArgumentException(field + " is malformed or unsupported", exception);
    }

    public record ValidationPayload(List<BiValidationIssue> issues) {
        public ValidationPayload {
            issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
        }
    }

    public record ScalarPayload(String type, String value) {
        public ScalarPayload {
            Objects.requireNonNull(type, "type");
        }
    }
}
