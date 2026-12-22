package io.saasforge.workflow.core.template;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowDataContractSnapshot;
import io.saasforge.workflow.core.graph.WorkflowValueShape;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

public final class WorkflowTemplateContentHasher {

    private static final int MAX_DEPTH = 64;
    private static final Pattern SHA_256 = Pattern.compile("^sha256:[0-9a-f]{64}$");
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public WorkflowTemplateContentHasher(ObjectMapper objectMapper) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public WorkflowTemplateContentHasher() {
    }

    public String authoringDigest(WorkflowTemplate template) {
        return digest(authoringValue(template));
    }

    /** Full editor revision; release hashing deliberately remains independent of layout and display metadata. */
    public String revisionDigest(WorkflowTemplate template) {
        Map<String, Object> revision = new LinkedHashMap<>();
        revision.put("authoring", authoringValue(template));
        revision.put("flowName", template.flowName());
        revision.put("description", template.description());
        revision.put("designer", template.graphDefinition().designerPayload());
        return digest(revision);
    }

    /** Read-only shallow authoring projection; identity and non-execution metadata remain excluded. */
    public Map<String, Object> authoringValue(WorkflowTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        Map<String, Object> authoring = new LinkedHashMap<>();
        authoring.put("flowMode", template.flowMode().name());
        authoring.put("serviceScope", template.serviceScope());
        authoring.put("nodes", template.nodes().stream().map(this::nodeValue).toList());
        authoring.put("templateConfig", template.templateConfig());

        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("edges", template.graphDefinition().edges().stream().map(this::edgeValue).toList());
        graph.put("limits", template.graphDefinition().limits());
        authoring.put("graph", Collections.unmodifiableMap(graph));
        return Collections.unmodifiableMap(authoring);
    }

    public String inputContractDigest(String contractKey, String contractVersion) {
        return digest(Map.of("contractKey", Objects.requireNonNull(contractKey, "contractKey"),
                "contractVersion", Objects.requireNonNull(contractVersion, "contractVersion")));
    }

    public String graphDigest(Map<String, Object> graphWithoutDigest) {
        Objects.requireNonNull(graphWithoutDigest, "graphWithoutDigest");
        if (graphWithoutDigest.containsKey("graphDigest")) {
            throw new IllegalArgumentException("Graph digest input must not contain its digest");
        }
        return digest(graphWithoutDigest);
    }

    public String releaseHash(String authoringDigest, Map<String, Object> compiledPayload) {
        if (authoringDigest == null || !SHA_256.matcher(authoringDigest).matches()) {
            throw new IllegalArgumentException("authoringDigest must be a lowercase SHA-256 digest");
        }
        Map<String, Object> requiredPayload = Objects.requireNonNull(
                compiledPayload,
                "compiledPayload must not be null"
        );
        Object payloadAuthoringDigest = requiredObject(requiredPayload, "release").get("authoringDigest");
        if (!authoringDigest.equals(payloadAuthoringDigest)) {
            throw new IllegalArgumentException("authoringDigest must match release.authoringDigest");
        }
        Map<String, Object> releaseContent = new LinkedHashMap<>();
        releaseContent.put("authoringDigest", authoringDigest);
        releaseContent.put("graph", requiredObject(requiredPayload, "graph"));
        releaseContent.put("conditions", requiredObject(requiredPayload, "conditions"));
        releaseContent.put("edgeInputMappings", requiredObject(requiredPayload, "edgeInputMappings"));
        return digest(releaseContent);
    }

    private Map<String, Object> nodeValue(WorkflowNodeTemplate node) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("nodeKey", node.nodeKey());
        value.put("nodeName", node.nodeName());
        value.put("nodeType", node.nodeType().name());
        value.put("ownerType", node.ownerType().name());
        value.put("viewCode", node.viewCode());
        value.put("sortNo", node.sortNo());
        value.put("required", node.required());
        value.put("nextRules", node.nextRules());
        value.put("actionSchema", node.actionSchema());
        value.put("config", node.config());
        value.put("extension", node.extension());
        return Collections.unmodifiableMap(value);
    }

    private Map<String, Object> edgeValue(WorkflowGraphEdge edge) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("edgeKey", edge.edgeKey());
        value.put("sourceNodeKey", edge.sourceNodeKey());
        value.put("sourcePort", edge.sourcePort());
        value.put("targetNodeKey", edge.targetNodeKey());
        value.put("inputMapping", edge.inputMapping());
        return Collections.unmodifiableMap(value);
    }

    private Map<?, ?> requiredObject(Map<String, Object> payload, String section) {
        Object value = payload.get(section);
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(section + " must be an object");
        }
        return map;
    }

    public byte[] canonicalJsonBytes(Object value) {
        StringBuilder canonical = new StringBuilder();
        appendCanonical(value, 0, new IdentityHashMap<>(), canonical);
        return canonical.toString().getBytes(StandardCharsets.UTF_8);
    }

    public String canonicalJsonDigest(Object value) {
        return digest(value);
    }

    public String valueShapeDigest(WorkflowValueShape shape) {
        return canonicalJsonDigest(WorkflowValueShape.canonicalValue(shape));
    }

    public String dataContractVersion(WorkflowDataContractSnapshot.VersionInput input) {
        return canonicalJsonDigest(Objects.requireNonNull(input, "input must not be null").canonicalValue());
    }

    private String digest(Object value) {
        return "sha256:" + java.util.HexFormat.of().formatHex(sha256(canonicalJsonBytes(value)));
    }

    private void appendCanonical(
            Object value,
            int depth,
            IdentityHashMap<Object, Boolean> active,
            StringBuilder canonical
    ) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("Workflow content exceeds maximum depth");
        }
        if (value == null) {
            canonical.append("null");
            return;
        }
        if (value.getClass() == String.class) {
            appendJsonString((String) value, "Workflow string value", canonical);
            return;
        }
        if (value.getClass() == Boolean.class) {
            canonical.append(value);
            return;
        }
        if (isSupportedNumber(value)) {
            canonical.append(canonicalNumber((Number) value));
            return;
        }
        if (value instanceof Map<?, ?> map) {
            enterContainer(value, active);
            try {
                TreeMap<String, Object> sorted = new TreeMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String stringKey)) {
                        throw new IllegalArgumentException("JSON object keys must be strings");
                    }
                    sorted.put(JsonValues.requireValidUtf16(
                            stringKey,
                            "Workflow object key"
                    ), entry.getValue());
                }
                canonical.append('{');
                boolean first = true;
                for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                    if (!first) {
                        canonical.append(',');
                    }
                    first = false;
                    appendJsonString(entry.getKey(), "Workflow object key", canonical);
                    canonical.append(':');
                    appendCanonical(entry.getValue(), depth + 1, active, canonical);
                }
                canonical.append('}');
                return;
            } finally {
                active.remove(value);
            }
        }
        if (value instanceof List<?> list) {
            enterContainer(value, active);
            try {
                canonical.append('[');
                for (int index = 0; index < list.size(); index++) {
                    if (index > 0) {
                        canonical.append(',');
                    }
                    appendCanonical(list.get(index), depth + 1, active, canonical);
                }
                canonical.append(']');
                return;
            } finally {
                active.remove(value);
            }
        }
        throw new IllegalArgumentException("Unsupported workflow JSON value: " + value.getClass().getName());
    }

    private void appendJsonString(String value, String name, StringBuilder canonical) {
        String valid = JsonValues.requireValidUtf16(value, name);
        canonical.append('"');
        for (int index = 0; index < valid.length(); index++) {
            char current = valid.charAt(index);
            switch (current) {
                case '"' -> canonical.append("\\\"");
                case '\\' -> canonical.append("\\\\");
                case '\b' -> canonical.append("\\b");
                case '\f' -> canonical.append("\\f");
                case '\n' -> canonical.append("\\n");
                case '\r' -> canonical.append("\\r");
                case '\t' -> canonical.append("\\t");
                default -> {
                    if (current < 0x20) {
                        canonical.append("\\u00")
                                .append(HEX[(current >>> 4) & 0x0f])
                                .append(HEX[current & 0x0f]);
                    } else {
                        canonical.append(current);
                    }
                }
            }
        }
        canonical.append('"');
    }

    private void enterContainer(Object value, IdentityHashMap<Object, Boolean> active) {
        if (active.put(value, Boolean.TRUE) != null) {
            throw new IllegalArgumentException("Workflow content must not contain cycles");
        }
    }

    private boolean isSupportedNumber(Object value) {
        Class<?> type = value.getClass();
        return type == Byte.class
                || type == Short.class
                || type == Integer.class
                || type == Long.class
                || type == BigInteger.class
                || type == BigDecimal.class
                || type == Float.class
                || type == Double.class;
    }

    private String canonicalNumber(Number number) {
        BigDecimal decimal;
        if (number instanceof BigDecimal bigDecimal) {
            decimal = bigDecimal;
        } else if (number instanceof BigInteger bigInteger) {
            decimal = new BigDecimal(bigInteger);
        } else if (number instanceof Double doubleValue) {
            if (!Double.isFinite(doubleValue)) {
                throw new IllegalArgumentException("Workflow numbers must be finite");
            }
            decimal = BigDecimal.valueOf(doubleValue);
        } else if (number instanceof Float floatValue) {
            if (!Float.isFinite(floatValue)) {
                throw new IllegalArgumentException("Workflow numbers must be finite");
            }
            decimal = new BigDecimal(Float.toString(floatValue));
        } else {
            decimal = BigDecimal.valueOf(number.longValue());
        }
        if (decimal.signum() == 0) {
            return "0";
        }
        return decimal.stripTrailingZeros().toString();
    }

    private byte[] sha256(byte[] value) {
        return Sha256Digests.rawBytes(value);
    }
}
