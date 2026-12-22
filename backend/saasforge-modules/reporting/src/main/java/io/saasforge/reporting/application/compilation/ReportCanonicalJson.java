package io.saasforge.reporting.application.compilation;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportCanonicalJson {

    private static final Set<String> DEFINITION_FIELDS = Set.of(
            "schemaVersion", "title", "parameters", "datasets", "workbook",
            "resultSlots", "presentation", "zoneId", "locale");
    private static final Set<String> PARAMETER_FIELDS = Set.of(
            "parameterKey", "valueType", "required", "defaultValue");
    private static final Set<String> DATASET_FIELDS = Set.of(
            "datasetKey", "datasetVersionId", "parameterBindings",
            "selectedFields", "orderBy", "uniqueLookupFields", "maximumRows");
    private static final Set<String> ORDER_FIELDS = Set.of("fieldKey", "direction");
    private static final Set<String> WORKBOOK_FIELDS = Set.of("sheets");
    private static final Set<String> SHEET_FIELDS = Set.of(
            "sheetKey", "title", "cells", "columnWidths", "rowHeights", "freeze",
            "mergedRanges", "repeatRegions", "pairedRegions");
    private static final Set<String> FREEZE_FIELDS = Set.of(
            "startRow", "startColumn", "ySplit", "xSplit");
    private static final Set<String> CELL_FIELDS = Set.of(
            "cellKey", "position", "kind", "valueType", "label", "literal",
            "expression", "style");
    private static final Set<String> POSITION_FIELDS = Set.of(
            "sheetKey", "rowIndex", "columnIndex");
    private static final Set<String> STYLE_FIELDS = Set.of(
            "numberFormat", "dateFormat", "bold", "italic", "horizontalAlignment",
            "verticalAlignment", "border", "fill", "visible", "fontSize", "fontColor",
            "borderTop", "borderRight", "borderBottom", "borderLeft");
    private static final Set<String> MERGED_RANGE_FIELDS = Set.of("startCellKey", "endCellKey");
    private static final Set<String> REGION_FIELDS = Set.of(
            "regionKey", "datasetKey", "rowAlias", "rowKeyField", "headerBand",
            "itemBand", "groupByField", "groupHeaderBand", "groupFooterBand",
            "footerBand", "layout", "maximumRows", "overflowPolicy", "rowFilter", "groupByExpression");
    private static final Set<String> BAND_FIELDS = Set.of("startRowIndex", "endRowIndex");
    private static final Set<String> REGION_LAYOUT_FIELDS = Set.of("startColumnIndex", "endColumnIndex");
    private static final Set<String> SLOT_FIELDS = Set.of(
            "slotKey", "type", "datasetKey", "regionKey", "cellKey",
            "sourceSlotKey", "startCellKey", "endCellKey", "chartSpec");
    private static final Set<String> CHART_FIELDS = Set.of(
            "tableSlotKey", "dimensionColumnKey", "measureColumnKeys");
    private static final Set<String> PRESENTATION_FIELDS = Set.of(
            "viewType", "rendererKey", "rendererContractVersion", "rendererConfig");
    private static final Set<String> PLAN_FIELDS = Set.of(
            "compilerVersion", "schemaVersion", "canonicalDefinition", "nodes",
            "layers", "dependencies", "definitionContentDigest", "compiledPlanDigest");
    private static final Set<String> LAYER_FIELDS = Set.of("nodeKeys");
    private static final Set<String> DEPENDENCY_FIELDS = Set.of(
            "dependencyType", "resourceKey", "resourceId", "version", "contentDigest");

    private final ObjectMapper mapper;

    public ReportCanonicalJson() {
        SimpleModule module = new SimpleModule();
        module.addSerializer(ZoneId.class, new tools.jackson.databind.ValueSerializer<>() {
            @Override
            public void serialize(
                    ZoneId value,
                    tools.jackson.core.JsonGenerator generator,
                    tools.jackson.databind.SerializationContext provider
            ) {
                generator.writeString(value.getId());
            }
        });
        module.addSerializer(Locale.class, new tools.jackson.databind.ValueSerializer<>() {
            @Override
            public void serialize(
                    Locale value,
                    tools.jackson.core.JsonGenerator generator,
                    tools.jackson.databind.SerializationContext provider
            ) {
                generator.writeString(value.toLanguageTag());
            }
        });
        module.addSerializer(LocalDate.class, new tools.jackson.databind.ValueSerializer<>() {
            @Override
            public void serialize(
                    LocalDate value,
                    tools.jackson.core.JsonGenerator generator,
                    tools.jackson.databind.SerializationContext provider
            ) {
                generator.writeString(value.toString());
            }
        });
        module.addSerializer(Instant.class, new tools.jackson.databind.ValueSerializer<>() {
            @Override
            public void serialize(
                    Instant value,
                    tools.jackson.core.JsonGenerator generator,
                    tools.jackson.databind.SerializationContext provider
            ) {
                generator.writeString(value.toString());
            }
        });
        module.addDeserializer(ZoneId.class, text(value -> ZoneId.of(value)));
        module.addDeserializer(Locale.class, text(Locale::forLanguageTag));
        module.addDeserializer(LocalDate.class, text(LocalDate::parse));
        module.addDeserializer(Instant.class, text(Instant::parse));
        mapper = tools.jackson.databind.json.JsonMapper.builder()
                .addModule(module)
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .enable(tools.jackson.core.StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    public String write(Object value) {
        try {
            return mapper.writeValueAsString(normalize(mapper.valueToTree(value)));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("cannot serialize canonical JSON", exception);
        }
    }

    public JsonNode tree(Object value) {
        return normalize(mapper.valueToTree(value));
    }

    public JsonNode readTree(String value) {
        try {
            return normalize(mapper.readTree(value));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("cannot parse canonical JSON", exception);
        }
    }

    public ReportDefinitionPayload readDefinition(JsonNode node) {
        validateDefinition(node);
        try {
            return mapper.treeToValue(node, ReportDefinitionPayload.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("invalid report definition JSON", exception);
        }
    }

    public CompiledReportPlan readCompiledPlan(JsonNode node) {
        validateCompiledPlan(node);
        try {
            return mapper.treeToValue(node, CompiledReportPlan.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("invalid compiled report plan JSON", exception);
        }
    }

    public <T> T read(JsonNode node, Class<T> type) {
        try {
            return mapper.treeToValue(Objects.requireNonNull(node, "node"), Objects.requireNonNull(type, "type"));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("cannot parse canonical JSON", exception);
        }
    }

    private static <T> ValueDeserializer<T> text(Parser<T> parser) {
        return new ValueDeserializer<>() {
            @Override
            public T deserialize(
                    JsonParser parserSource,
                    tools.jackson.databind.DeserializationContext context
            ) {
                return parser.parse(parserSource.getValueAsString());
            }
        };
    }

    private void validateDefinition(JsonNode node) {
        requireSchemaVersion(node);
        requireAllowed(node, DEFINITION_FIELDS);
        each(node.get("parameters"), this::validateParameter);
        each(node.get("datasets"), this::validateDataset);
        validateWorkbook(node.get("workbook"));
        each(node.get("resultSlots"), this::validateSlot);
        validatePresentation(node.get("presentation"));
    }

    private void validateCompiledPlan(JsonNode node) {
        requireSchemaVersion(node);
        requireAllowed(node, PLAN_FIELDS);
        validateDefinition(node.get("canonicalDefinition"));
        if (node.has("nodes") && node.get("nodes").isObject()) {
            node.get("nodes").properties().forEach(entry -> validatePlanNode(entry.getValue()));
        }
        each(node.get("layers"), layer -> requireAllowed(layer, LAYER_FIELDS));
        each(node.get("dependencies"), dependency -> requireAllowed(dependency, DEPENDENCY_FIELDS));
    }

    private void validateParameter(JsonNode node) {
        requireAllowed(node, PARAMETER_FIELDS);
        validateNullableScalar(node.get("defaultValue"));
    }

    private void validateDataset(JsonNode node) {
        requireAllowed(node, DATASET_FIELDS);
        if (node.has("parameterBindings") && node.get("parameterBindings").isObject()) {
            node.get("parameterBindings").properties()
                    .forEach(entry -> validateExpression(entry.getValue(), false));
        }
        each(node.get("orderBy"), order -> requireAllowed(order, ORDER_FIELDS));
    }

    private void validateWorkbook(JsonNode node) {
        requireAllowed(node, WORKBOOK_FIELDS);
        each(node.get("sheets"), this::validateSheet);
    }

    private void validateSheet(JsonNode node) {
        requireAllowed(node, SHEET_FIELDS);
        if (node.has("freeze") && !node.get("freeze").isNull()) {
            requireAllowed(node.get("freeze"), FREEZE_FIELDS);
        }
        each(node.get("cells"), this::validateCell);
        each(node.get("mergedRanges"), range -> requireAllowed(range, MERGED_RANGE_FIELDS));
        each(node.get("repeatRegions"), this::validateRegion);
        each(node.get("pairedRegions"), pair -> requireAllowed(pair, Set.of("pairKey", "leftRegionKey", "rightRegionKey")));
    }

    private void validateCell(JsonNode node) {
        requireAllowed(node, CELL_FIELDS);
        requireAllowed(node.get("position"), POSITION_FIELDS);
        validateNullableScalar(node.get("literal"));
        validateNullableExpression(node.get("expression"), false);
        requireAllowed(node.get("style"), STYLE_FIELDS);
    }

    private void validateRegion(JsonNode node) {
        requireAllowed(node, REGION_FIELDS);
        validateNullableExpression(node.get("rowFilter"), false);
        validateNullableExpression(node.get("groupByExpression"), false);
        validateNullableBand(node.get("headerBand"));
        validateNullableBand(node.get("itemBand"));
        validateNullableBand(node.get("groupHeaderBand"));
        validateNullableBand(node.get("groupFooterBand"));
        validateNullableBand(node.get("footerBand"));
        validateNullableRegionLayout(node.get("layout"));
    }

    private void validateNullableBand(JsonNode node) {
        if (node != null && !node.isNull()) {
            requireAllowed(node, BAND_FIELDS);
        }
    }

    private void validateNullableRegionLayout(JsonNode node) {
        if (node != null && !node.isNull()) {
            requireAllowed(node, REGION_LAYOUT_FIELDS);
        }
    }

    private void validateSlot(JsonNode node) {
        requireAllowed(node, SLOT_FIELDS);
        if (node.has("chartSpec") && !node.get("chartSpec").isNull()) {
            requireAllowed(node.get("chartSpec"), CHART_FIELDS);
        }
    }

    private void validatePresentation(JsonNode node) {
        requireAllowed(node, PRESENTATION_FIELDS);
    }

    private void validatePlanNode(JsonNode node) {
        String type = subtype(node);
        switch (type) {
            case "PARAMETER" -> requireAllowed(node,
                    Set.of("type", "nodeKey", "parameterKey", "valueType", "dependencyKeys"));
            case "DATASET" -> requireAllowed(node,
                    Set.of("type", "nodeKey", "datasetKey", "datasetVersionId", "dependencyKeys"));
            case "LOOKUP_INDEX" -> requireAllowed(node,
                    Set.of("type", "nodeKey", "datasetKey", "keyField", "valueField", "dependencyKeys"));
            case "ROW_MAP" -> {
                requireAllowed(node, Set.of("type", "nodeKey", "regionKey", "datasetKey", "dependencyKeys", "rowFilter"));
                validateNullableExpression(node.get("rowFilter"), true);
            }
            case "AGGREGATE" -> {
                requireAllowed(node, Set.of("type", "nodeKey", "operation", "scope", "datasetKey",
                        "regionKey", "expression", "valueType", "dependencyKeys"));
                validateNullableExpression(node.get("expression"), true);
            }
            case "FORMULA" -> {
                requireAllowed(node, Set.of("type", "nodeKey", "cellKey", "expression",
                        "valueType", "dependencyKeys"));
                validateNullableExpression(node.get("expression"), true);
            }
            case "SLOT" -> requireAllowed(node, Set.of("type", "nodeKey", "slotKey", "dependencyKeys"));
            default -> throw new IllegalArgumentException("unsupported plan node subtype: " + type);
        }
    }

    private void validateNullableScalar(JsonNode node) {
        if (node != null && !node.isNull()) {
            validateScalar(node);
        }
    }

    private void validateScalar(JsonNode node) {
        String type = subtype(node);
        switch (type) {
            case "NULL" -> requireAllowed(node, Set.of("type"));
            case "NUMBER", "TEXT", "BOOLEAN", "DATE", "DATETIME" -> requireAllowed(node,
                    Set.of("type", "value"));
            case "ERROR" -> requireAllowed(node, Set.of("type", "code", "message"));
            default -> throw new IllegalArgumentException("unsupported scalar subtype: " + type);
        }
    }

    private void validateNullableExpression(JsonNode node, boolean compiled) {
        if (node != null && !node.isNull()) {
            validateExpression(node, compiled);
        }
    }

    private void validateExpression(JsonNode node, boolean compiled) {
        String type = subtype(node);
        switch (type) {
            case "LITERAL" -> {
                requireAllowed(node, Set.of("type", "value"));
                validateScalar(node.get("value"));
            }
            case "PARAM_REF" -> requireAllowed(node, Set.of("type", "parameterKey"));
            case "CELL_REF" -> requireAllowed(node, Set.of("type", "cellKey"));
            case "ROW_FIELD_REF" -> requireAllowed(node, Set.of("type", "regionKey", "fieldKey"));
            case "DATASET_FIELD_REF" -> requireAllowed(node, Set.of("type", "datasetKey", "fieldKey"));
            case "METRIC_REF" -> requireAllowed(node, Set.of("type", "metricId", "metricVersionId"));
            case "UNARY" -> {
                requireAllowed(node, Set.of("type", "operator", "operand"));
                validateExpression(node.get("operand"), compiled);
            }
            case "BINARY" -> {
                requireAllowed(node, Set.of("type", "operator", "left", "right"));
                validateExpression(node.get("left"), compiled);
                validateExpression(node.get("right"), compiled);
            }
            case "FUNCTION_CALL" -> {
                requireAllowed(node, Set.of("type", "functionKey", "arguments"));
                each(node.get("arguments"), argument -> validateExpression(argument, compiled));
            }
            case "CONDITIONAL" -> {
                requireAllowed(node, Set.of("type", "condition", "whenTrue", "whenFalse"));
                validateExpression(node.get("condition"), compiled);
                validateExpression(node.get("whenTrue"), compiled);
                validateExpression(node.get("whenFalse"), compiled);
            }
            case "AGGREGATE" -> {
                requireAllowed(node, Set.of("type", "operation", "scope", "expression"));
                validateExpression(node.get("expression"), compiled);
            }
            case "LOOKUP" -> {
                requireAllowed(node, Set.of("type", "datasetKey", "keyField", "valueField",
                        "key", "defaultValue"));
                validateExpression(node.get("key"), compiled);
                validateNullableExpression(node.get("defaultValue"), compiled);
            }
            case "NODE_REF" -> {
                if (!compiled) {
                    throw new IllegalArgumentException("compiler-only expression is not allowed: " + type);
                }
                requireAllowed(node, Set.of("type", "nodeKey"));
            }
            case "INDEXED_LOOKUP" -> {
                if (!compiled) {
                    throw new IllegalArgumentException("compiler-only expression is not allowed: " + type);
                }
                requireAllowed(node, Set.of("type", "indexKey", "key", "defaultValue"));
                validateExpression(node.get("key"), true);
                validateNullableExpression(node.get("defaultValue"), true);
            }
            default -> throw new IllegalArgumentException("unsupported expression subtype: " + type);
        }
    }

    private static void requireSchemaVersion(JsonNode node) {
        if (node == null || !node.isObject() || node.path("schemaVersion").asInt(-1) != 1) {
            throw new IllegalArgumentException("schemaVersion must be 1");
        }
    }

    private static String subtype(JsonNode node) {
        if (node == null || !node.isObject() || !node.has("type") || !node.get("type").isTextual()) {
            throw new IllegalArgumentException("typed object requires type");
        }
        return node.get("type").textValue();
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

    private static void each(JsonNode node, java.util.function.Consumer<JsonNode> consumer) {
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("expected JSON array");
        }
        node.forEach(consumer);
    }

    private JsonNode normalize(JsonNode node) {
        if (node.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            node.properties().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> result.set(entry.getKey(),
                            normalizeField(entry.getKey(), entry.getValue())));
            return result;
        }
        if (node.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            node.forEach(item -> result.add(normalize(item)));
            return result;
        }
        if (node.isBigDecimal()) {
            BigDecimal stripped = node.decimalValue().stripTrailingZeros();
            return JsonNodeFactory.instance.numberNode(stripped.signum() == 0
                    ? BigDecimal.ZERO : stripped);
        }
        return node;
    }

    private JsonNode normalizeField(String fieldName, JsonNode value) {
        JsonNode normalized = normalize(value);
        if (!"uniqueLookupFields".equals(fieldName) || !normalized.isArray()) {
            return normalized;
        }
        var elements = new java.util.ArrayList<JsonNode>();
        normalized.iterator().forEachRemaining(elements::add);
        elements.sort(java.util.Comparator.comparing(JsonNode::asText));
        var result = JsonNodeFactory.instance.arrayNode();
        result.addAll(elements);
        return result;
    }

    @FunctionalInterface
    private interface Parser<T> {
        T parse(String value);
    }
}
