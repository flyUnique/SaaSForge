package io.saasforge.reporting.application.release;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Replaces only typed report references with canonical portable artifact references. */
public final class ReportPortableReferenceCodec {

    public static final String DATASET_RESOURCE_TYPE = "BI_DATASET_VERSION";
    public static final String METRIC_RESOURCE_TYPE = "BI_METRIC_VERSION";
    private static final Set<String> WRAPPER_FIELDS = Set.of("schemaVersion", "definition");
    private static final Set<String> REFERENCE_FIELDS = Set.of("portableReference");
    private static final Set<String> ARTIFACT_REF_FIELDS = Set.of(
            "key", "originDomain", "version", "portableDigest");
    private static final Set<String> ARTIFACT_KEY_FIELDS = Set.of(
            "resourceType", "metadataScope", "appCode", "tenantCode", "resourceCode");

    private final ReportCanonicalJson canonicalJson;

    public ReportPortableReferenceCodec(ReportCanonicalJson canonicalJson) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
    }

    public record ReferenceKey(String resourceType, Long localVersionId) {
        public ReferenceKey {
            if (!Set.of(DATASET_RESOURCE_TYPE, METRIC_RESOURCE_TYPE).contains(resourceType)) {
                throw new IllegalArgumentException("unsupported report reference resourceType: " + resourceType);
            }
            if (localVersionId == null || localVersionId <= 0) {
                throw new IllegalArgumentException("localVersionId is required");
            }
        }
    }

    public String export(
            ReportDefinitionPayload payload,
            Map<ReferenceKey, String> referenceTokens
    ) {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(referenceTokens, "referenceTokens");
        ObjectNode definition = (ObjectNode) canonicalJson.tree(payload).deepCopy();
        Set<ReferenceKey> used = new HashSet<>();
        rewriteDefinitionForExport(definition, referenceTokens, used);
        if (!used.equals(referenceTokens.keySet())) {
            throw new IllegalArgumentException("report portable reference tokens must exactly match definition references");
        }
        ObjectNode wrapper = (ObjectNode) canonicalJson.tree(Map.of(
                "schemaVersion", 1,
                "definition", definition)).deepCopy();
        return canonicalJson.write(wrapper);
    }

    public ReportDefinitionPayload materialize(
            String portableJson,
            Map<String, Long> targetIds
    ) {
        Objects.requireNonNull(targetIds, "targetIds");
        JsonNode wrapper = canonicalJson.readTree(portableJson);
        requireAllowed(wrapper, WRAPPER_FIELDS);
        if (wrapper.path("schemaVersion").asInt(-1) != 1) {
            throw new IllegalArgumentException("report portable schemaVersion must be 1");
        }
        if (!wrapper.path("definition").isObject()) {
            throw new IllegalArgumentException("report portable definition is required");
        }
        ObjectNode definition = (ObjectNode) wrapper.path("definition").deepCopy();
        Set<String> used = new HashSet<>();
        rewriteDefinitionForMaterialization(definition, targetIds, used);
        if (!used.equals(targetIds.keySet())) {
            throw new IllegalArgumentException("target reference mappings must exactly match portable references");
        }
        return canonicalJson.readDefinition(definition);
    }

    /** Remaps exact typed references without touching literals or arbitrary payload fields. */
    public ReportDefinitionPayload remap(ReportDefinitionPayload payload, Map<ReferenceKey, Long> targetIds) {
        ObjectNode definition = (ObjectNode) canonicalJson.tree(Objects.requireNonNull(payload)).deepCopy();
        Set<ReferenceKey> used = new HashSet<>();
        for (JsonNode node : requiredArray(definition, "datasets")) {
            ObjectNode dataset = requireObject(node, "dataset");
            remapReference(dataset, "datasetId", "datasetVersionId", DATASET_RESOURCE_TYPE, targetIds, used);
            JsonNode bindings = dataset.path("parameterBindings");
            if (bindings.isObject()) bindings.properties().forEach(entry -> remapExpression(
                    requireObject(entry.getValue(), "expression"), targetIds, used));
        }
        walkDefinitionExpressions(definition, expression -> remapExpression(expression, targetIds, used));
        if (!used.equals(targetIds.keySet())) throw new IllegalArgumentException("exact report reference mappings are required");
        return canonicalJson.readDefinition(definition);
    }

    private void remapExpression(ObjectNode expression, Map<ReferenceKey, Long> targetIds, Set<ReferenceKey> used) {
        walkExpression(expression, nested -> remapExpression(nested, targetIds, used));
        if ("METRIC_REF".equals(type(expression))) {
            remapReference(expression, "metricId", "metricVersionId", METRIC_RESOURCE_TYPE, targetIds, used);
        }
    }

    private static void remapReference(ObjectNode node, String stableField, String versionField, String type,
            Map<ReferenceKey, Long> targetIds, Set<ReferenceKey> used) {
        if (node.hasNonNull(stableField) || !node.hasNonNull(versionField)) {
            throw new IllegalArgumentException("exact " + versionField + " is required");
        }
        ReferenceKey key = new ReferenceKey(type, positiveLong(node.get(versionField), versionField));
        Long target = targetIds.get(key);
        if (target == null || target <= 0) throw new IllegalArgumentException("missing native report reference");
        node.put(versionField, target);
        used.add(key);
    }

    private void rewriteDefinitionForExport(
            ObjectNode definition,
            Map<ReferenceKey, String> tokens,
            Set<ReferenceKey> used
    ) {
        for (JsonNode datasetNode : requiredArray(definition, "datasets")) {
            ObjectNode dataset = requireObject(datasetNode, "dataset");
            if (dataset.hasNonNull("datasetId") || !dataset.hasNonNull("datasetVersionId")) {
                throw new IllegalArgumentException("report export requires exact datasetVersionId references");
            }
            ReferenceKey key = new ReferenceKey(DATASET_RESOURCE_TYPE,
                    positiveLong(dataset.get("datasetVersionId"), "datasetVersionId"));
            dataset.set("datasetVersionId", reference(tokens, key));
            used.add(key);
            JsonNode bindings = dataset.path("parameterBindings");
            if (bindings.isObject()) {
                bindings.properties().forEach(entry -> rewriteExpressionForExport(
                        requireObject(entry.getValue(), "expression"), tokens, used));
            }
        }
        walkDefinitionExpressions(definition, expression ->
                rewriteExpressionForExport(expression, tokens, used));
    }

    private void rewriteDefinitionForMaterialization(
            ObjectNode definition,
            Map<String, Long> targetIds,
            Set<String> used
    ) {
        for (JsonNode datasetNode : requiredArray(definition, "datasets")) {
            ObjectNode dataset = requireObject(datasetNode, "dataset");
            String token = token(dataset.get("datasetVersionId"), DATASET_RESOURCE_TYPE);
            dataset.put("datasetVersionId", target(targetIds, token));
            used.add(token);
            JsonNode bindings = dataset.path("parameterBindings");
            if (bindings.isObject()) {
                bindings.properties().forEach(entry -> rewriteExpressionForMaterialization(
                        requireObject(entry.getValue(), "expression"), targetIds, used));
            }
        }
        walkDefinitionExpressions(definition, expression ->
                rewriteExpressionForMaterialization(expression, targetIds, used));
    }

    private void walkDefinitionExpressions(ObjectNode definition, ExpressionConsumer consumer) {
        JsonNode workbook = definition.path("workbook");
        for (JsonNode sheetNode : requiredArray(workbook, "sheets")) {
            JsonNode cells = sheetNode.path("cells");
            if (cells.isArray()) {
                for (JsonNode cell : cells) {
                    if (cell.hasNonNull("expression")) {
                        consumer.accept(requireObject(cell.get("expression"), "expression"));
                    }
                }
            }
            JsonNode regions = sheetNode.path("repeatRegions");
            if (regions.isArray()) {
                for (JsonNode region : regions) {
                    if (region.hasNonNull("rowFilter")) {
                        consumer.accept(requireObject(region.get("rowFilter"), "rowFilter"));
                    }
                    if (region.hasNonNull("groupByExpression")) {
                        consumer.accept(requireObject(region.get("groupByExpression"), "groupByExpression"));
                    }
                }
            }
        }
    }

    private void rewriteExpressionForExport(
            ObjectNode expression,
            Map<ReferenceKey, String> tokens,
            Set<ReferenceKey> used
    ) {
        walkExpression(expression, nested -> rewriteExpressionForExport(nested, tokens, used));
        if ("METRIC_REF".equals(type(expression))) {
            if (expression.hasNonNull("metricId") || !expression.hasNonNull("metricVersionId")) {
                throw new IllegalArgumentException("report export requires exact metricVersionId references");
            }
            ReferenceKey key = new ReferenceKey(METRIC_RESOURCE_TYPE,
                    positiveLong(expression.get("metricVersionId"), "metricVersionId"));
            expression.set("metricVersionId", reference(tokens, key));
            used.add(key);
        }
    }

    private void rewriteExpressionForMaterialization(
            ObjectNode expression,
            Map<String, Long> targetIds,
            Set<String> used
    ) {
        walkExpression(expression, nested -> rewriteExpressionForMaterialization(nested, targetIds, used));
        if ("METRIC_REF".equals(type(expression))) {
            String token = token(expression.get("metricVersionId"), METRIC_RESOURCE_TYPE);
            expression.put("metricVersionId", target(targetIds, token));
            used.add(token);
        }
    }

    private void walkExpression(ObjectNode expression, ExpressionConsumer consumer) {
        switch (type(expression)) {
            case "LITERAL", "PARAM_REF", "CELL_REF", "ROW_FIELD_REF", "DATASET_FIELD_REF", "METRIC_REF" -> {
            }
            case "UNARY" -> consumer.accept(child(expression, "operand"));
            case "BINARY" -> {
                consumer.accept(child(expression, "left"));
                consumer.accept(child(expression, "right"));
            }
            case "FUNCTION_CALL" -> {
                for (JsonNode argument : requiredArray(expression, "arguments")) {
                    consumer.accept(requireObject(argument, "argument"));
                }
            }
            case "CONDITIONAL" -> {
                consumer.accept(child(expression, "condition"));
                consumer.accept(child(expression, "whenTrue"));
                consumer.accept(child(expression, "whenFalse"));
            }
            case "AGGREGATE" -> consumer.accept(child(expression, "expression"));
            case "LOOKUP" -> {
                consumer.accept(child(expression, "key"));
                if (expression.hasNonNull("defaultValue")) {
                    consumer.accept(child(expression, "defaultValue"));
                }
            }
            case "NODE_REF", "INDEXED_LOOKUP" -> throw new IllegalArgumentException(
                    "compiler-only expression is not allowed in portable report definitions");
            default -> throw new IllegalArgumentException(
                    "unsupported report expression subtype: " + type(expression));
        }
    }

    private ObjectNode reference(Map<ReferenceKey, String> tokens, ReferenceKey key) {
        String token = tokens.get(key);
        if (token == null) {
            throw new IllegalArgumentException("missing portable reference token for " + key);
        }
        JsonNode ref = parseReference(token, key.resourceType());
        ObjectNode result = (ObjectNode) canonicalJson.tree(Map.of("portableReference", ref)).deepCopy();
        return result;
    }

    private String token(JsonNode value, String resourceType) {
        requireAllowed(value, REFERENCE_FIELDS);
        JsonNode ref = value.get("portableReference");
        parseReference(canonicalJson.write(ref), resourceType);
        return canonicalJson.write(ref);
    }

    private JsonNode parseReference(String token, String resourceType) {
        JsonNode ref = canonicalJson.readTree(token);
        requireAllowed(ref, ARTIFACT_REF_FIELDS);
        requireText(ref, "originDomain");
        requireText(ref, "version");
        String digest = requireText(ref, "portableDigest");
        if (!digest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("portableDigest must be a SHA-256 digest");
        }
        JsonNode key = ref.get("key");
        requireAllowed(key, ARTIFACT_KEY_FIELDS);
        if (!resourceType.equals(requireText(key, "resourceType"))) {
            throw new IllegalArgumentException("portable reference resourceType mismatch");
        }
        if (!"APP".equals(requireText(key, "metadataScope"))) {
            throw new IllegalArgumentException("portable report references must use APP scope");
        }
        if (!key.has("tenantCode") || !key.get("tenantCode").isNull())
            throw new IllegalArgumentException("portable APP report references require an explicit null tenantCode");
        requireText(key, "appCode");
        requireText(key, "resourceCode");
        return ref;
    }

    private static long target(Map<String, Long> targetIds, String token) {
        Long value = targetIds.get(token);
        if (value == null || value <= 0) {
            throw new IllegalArgumentException("missing positive target ID for portable reference");
        }
        return value;
    }

    private static ObjectNode child(ObjectNode parent, String field) {
        return requireObject(parent.get(field), field);
    }

    private static Iterable<JsonNode> requiredArray(JsonNode parent, String field) {
        JsonNode value = parent == null ? null : parent.get(field);
        if (value == null || !value.isArray()) {
            throw new IllegalArgumentException(field + " must be an array");
        }
        return value;
    }

    private static ObjectNode requireObject(JsonNode value, String field) {
        if (!(value instanceof ObjectNode object)) {
            throw new IllegalArgumentException(field + " must be an object");
        }
        return object;
    }

    private static void requireAllowed(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("expected JSON object");
        }
        Iterator<String> names = node.propertyNames().iterator();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("unsupported field: " + name);
            }
        }
    }

    private static String type(ObjectNode expression) {
        return requireText(expression, "type");
    }

    private static String requireText(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field) || !node.get(field).isTextual()
                || node.get(field).textValue().isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return node.get(field).textValue();
    }

    private static long positiveLong(JsonNode node, String field) {
        if (node == null || !node.canConvertToLong() || node.longValue() <= 0) {
            throw new IllegalArgumentException(field + " must be a positive integer");
        }
        return node.longValue();
    }

    @FunctionalInterface
    private interface ExpressionConsumer {
        void accept(ObjectNode expression);
    }
}
