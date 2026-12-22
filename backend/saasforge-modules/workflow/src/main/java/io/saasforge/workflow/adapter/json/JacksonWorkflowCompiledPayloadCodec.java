package io.saasforge.workflow.adapter.json;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.graph.WorkflowCompiledWire;
import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class JacksonWorkflowCompiledPayloadCodec implements WorkflowCompiledPayloadCodec {

    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_DEPTH = 64;
    private static final Pattern SHA_256 = Pattern.compile("^sha256:[0-9a-f]{64}$");
    private static final Set<String> REQUIRED_EXECUTION_SECTIONS = Set.of(
            "graph",
            "conditions",
            "edgeInputMappings"
    );
    private static final Set<String> GRAPH_DIGEST_FIELDS = Set.of("graphDigest");
    private static final Set<String> CONDITION_DIGEST_FIELDS = Set.of(
            "normalizedExpressionDigest",
            "functionRegistryDigest",
            "contextSchemaDigest",
            "policyDigest",
            "sourceDigest"
    );
    private static final Set<String> RELEASE_DIGEST_FIELDS = Set.of(
            "authoringDigest",
            "contentHash"
    );
    private static final Set<String> FORBIDDEN_KEYS = Set.of(
            "@class",
            "@type",
            "$type",
            "class",
            "classname",
            "javaclass",
            "bean",
            "beanname",
            "providerclass"
    );

    private final WorkflowTemplateContentHasher contentHasher;

    public JacksonWorkflowCompiledPayloadCodec(
            ObjectMapper objectMapper,
            WorkflowTemplateContentHasher contentHasher
    ) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.contentHasher = Objects.requireNonNull(contentHasher, "contentHasher must not be null");
    }

    @Override
    public Map<String, Object> encode(CompiledWorkflowRelease release) {
        try {
            return encodeValidated(release);
        } catch (RuntimeException ignored) {
            throw WorkflowCompiledWire.invalid();
        }
    }

    private Map<String, Object> encodeValidated(CompiledWorkflowRelease release) {
        Objects.requireNonNull(release, "release must not be null");
        Map<String, Object> raw = release.compiledPayload();
        validateJson(raw);
        validateRawStructure(raw);
        validateDigest(release.contentHash(), "contentHash");

        String authoringDigest = authoringDigest(raw);
        String expectedHash = contentHasher.releaseHash(authoringDigest, raw);
        if (!expectedHash.equals(release.contentHash())) {
            throw new IllegalArgumentException("Compiled workflow release contentHash does not match its payload");
        }

        Map<String, Object> encoded = mutableObject(raw);
        encoded.put("schemaVersion", SCHEMA_VERSION);
        Map<String, Object> releaseMetadata = mutableObject(requiredObject(raw, "release"));
        releaseMetadata.put("contentHash", release.contentHash());
        encoded.put("release", releaseMetadata);
        validateJson(encoded);
        return immutableObject(encoded);
    }

    @Override
    public CompiledWorkflowRelease decodePublished(Map<String, Object> compiledPayload) {
        try {
            return decodeValidated(compiledPayload);
        } catch (RuntimeException ignored) {
            throw WorkflowCompiledWire.invalid();
        }
    }

    private CompiledWorkflowRelease decodeValidated(Map<String, Object> compiledPayload) {
        Map<String, Object> envelope = JsonValues.immutableJsonMap(
                Objects.requireNonNull(compiledPayload, "compiledPayload must not be null"),
                "compiledPayload"
        );
        validateJson(envelope);
        if (envelope.isEmpty()) {
            throw new IllegalArgumentException("compiledPayload must not be empty");
        }
        validateSchemaVersion(envelope.get("schemaVersion"));
        REQUIRED_EXECUTION_SECTIONS.forEach(section -> requiredObject(envelope, section));

        Map<?, ?> releaseMetadata = requiredObject(envelope, "release");
        if (!releaseMetadata.keySet().equals(Set.of("authoringDigest", "contentHash"))) {
            throw new IllegalArgumentException("release metadata contains unsupported fields");
        }
        String authoringDigest = stringDigest(releaseMetadata.get("authoringDigest"), "release.authoringDigest");
        String contentHash = stringDigest(releaseMetadata.get("contentHash"), "release.contentHash");

        Map<String, Object> raw = mutableObject(envelope);
        raw.remove("schemaVersion");
        raw.put("release", Map.of("authoringDigest", authoringDigest));
        validateRawStructure(raw);
        String expectedHash = contentHasher.releaseHash(authoringDigest, raw);
        if (!expectedHash.equals(contentHash)) {
            throw new IllegalArgumentException("Published workflow contentHash does not match its payload");
        }
        return new CompiledWorkflowRelease(raw, contentHash);
    }

    private void validateRawStructure(Map<String, Object> raw) {
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("compiledPayload must not be empty");
        }
        if (raw.containsKey("schemaVersion")) {
            throw new IllegalArgumentException("raw compiledPayload must not contain schemaVersion");
        }
        REQUIRED_EXECUTION_SECTIONS.forEach(section -> requiredObject(raw, section));
        Map<?, ?> releaseMetadata = requiredObject(raw, "release");
        if (!releaseMetadata.keySet().equals(Set.of("authoringDigest"))) {
            throw new IllegalArgumentException("raw release metadata must contain only authoringDigest");
        }
        stringDigest(releaseMetadata.get("authoringDigest"), "release.authoringDigest");
        new WorkflowCompiledWire(contentHasher).read(raw);
    }

    private void validateSchemaVersion(Object value) {
        if (WorkflowConditionValues.integer(value) != 1) {
            throw new IllegalArgumentException("Unsupported compiled workflow schemaVersion");
        }
    }

    private String authoringDigest(Map<String, Object> raw) {
        return stringDigest(
                requiredObject(raw, "release").get("authoringDigest"),
                "release.authoringDigest"
        );
    }

    private String stringDigest(Object value, String name) {
        if (!(value instanceof String digest)) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 digest");
        }
        validateDigest(digest, name);
        return digest;
    }

    private void validateDigest(String value, String name) {
        if (value == null || !SHA_256.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 digest");
        }
    }

    private Map<?, ?> requiredObject(Map<String, Object> value, String key) {
        Object section = value.get(key);
        if (!(section instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " must be an object");
        }
        return map;
    }

    private void validateJson(Object value) {
        validateJson(value, 0, null, null, new IdentityHashMap<>());
    }

    private void validateJson(
            Object value,
            int depth,
            String containingSection,
            String parentKey,
            IdentityHashMap<Object, Boolean> active
    ) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("compiledPayload exceeds maximum depth");
        }
        if (value == null || value.getClass() == String.class || value.getClass() == Boolean.class) {
            return;
        }
        if (value instanceof Number number) {
            if (!isSupportedNumber(number)) {
                throw new IllegalArgumentException("Unsupported JSON number type: " + value.getClass().getName());
            }
            exactNumber(number);
            return;
        }
        if (value instanceof Map<?, ?> map) {
            enterContainer(value, active);
            try {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String key)) {
                        throw new IllegalArgumentException("JSON object keys must be strings");
                    }
                    validateKey(key);
                    validateDigestField(containingSection, depth, parentKey, key, entry.getValue());
                    String section = depth == 0 ? key : containingSection;
                    validateJson(entry.getValue(), depth + 1, section, key, active);
                }
                return;
            } finally {
                active.remove(value);
            }
        }
        if (value instanceof List<?> list) {
            enterContainer(value, active);
            try {
                for (Object item : list) {
                    validateJson(item, depth + 1, containingSection, parentKey, active);
                }
                return;
            } finally {
                active.remove(value);
            }
        }
        throw new IllegalArgumentException("Unsupported workflow JSON value: " + value.getClass().getName());
    }

    private void validateKey(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        if (FORBIDDEN_KEYS.contains(normalized) || normalized.contains("serializ")) {
            throw new IllegalArgumentException("Forbidden workflow metadata key: " + key);
        }
    }

    private void validateDigestField(
            String containingSection,
            int depth,
            String parentKey,
            String key,
            Object value
    ) {
        boolean digestField = switch (containingSection) {
            case "graph" -> depth == 1 && GRAPH_DIGEST_FIELDS.contains(key);
            case "conditions" -> isConditionPlanPosition(depth, parentKey)
                    && CONDITION_DIGEST_FIELDS.contains(key);
            case "release" -> depth == 1 && RELEASE_DIGEST_FIELDS.contains(key);
            case null, default -> false;
        };
        if (digestField) {
            stringDigest(value, key);
        }
    }

    private boolean isConditionPlanPosition(int depth, String parentKey) {
        return depth == 2 || (depth == 4 && "rules".equals(parentKey));
    }

    private void enterContainer(Object value, IdentityHashMap<Object, Boolean> active) {
        if (active.put(value, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("compiledPayload must not contain cycles");
        }
    }

    private boolean isSupportedNumber(Number number) {
        Class<?> type = number.getClass();
        return type == Byte.class
                || type == Short.class
                || type == Integer.class
                || type == Long.class
                || type == BigInteger.class
                || type == BigDecimal.class
                || type == Float.class
                || type == Double.class;
    }

    private BigDecimal exactNumber(Number number) {
        if (number instanceof BigDecimal decimal) {
            return decimal;
        }
        if (number instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (number instanceof Double doubleValue) {
            if (!Double.isFinite(doubleValue)) {
                throw new IllegalArgumentException("JSON numbers must be finite");
            }
            return BigDecimal.valueOf(doubleValue);
        }
        if (number instanceof Float floatValue) {
            if (!Float.isFinite(floatValue)) {
                throw new IllegalArgumentException("JSON numbers must be finite");
            }
            return new BigDecimal(Float.toString(floatValue));
        }
        return BigDecimal.valueOf(number.longValue());
    }

    private Map<String, Object> mutableObject(Map<?, ?> value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : value.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("JSON object keys must be strings");
            }
            copy.put(key, mutableValue(entry.getValue()));
        }
        return copy;
    }

    private Object mutableValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return mutableObject(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            list.forEach(item -> copy.add(mutableValue(item)));
            return copy;
        }
        return value;
    }

    private Map<String, Object> immutableObject(Map<?, ?> value) {
        Map<String, Object> copy = mutableObject(value);
        copy.replaceAll((key, item) -> immutableValue(item));
        return Collections.unmodifiableMap(copy);
    }

    private Object immutableValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return immutableObject(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            list.forEach(item -> copy.add(immutableValue(item)));
            return Collections.unmodifiableList(copy);
        }
        return value;
    }
}
