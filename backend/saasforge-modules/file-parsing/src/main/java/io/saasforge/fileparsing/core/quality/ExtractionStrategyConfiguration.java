package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.common.json.JsonValues;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.EnumSet;

public final class ExtractionStrategyConfiguration {
    public static final String STRATEGY_PROCESSOR = "document.strategy-extract";
    public static final String ATTEMPT_PROCESSOR = "document.extraction-attempt";
    public static final String DECISION_KEY = "_fileParseExtractionDecision";
    private static final Set<String> RECURSIVE_PROCESSORS = Set.of(STRATEGY_PROCESSOR, ATTEMPT_PROCESSOR, "document.routed-extract");

    private ExtractionStrategyConfiguration() { }

    public static List<Strategy> parse(Map<String, Object> parameters, ObjectMapper mapper) {
        JsonNode root = mapper.valueToTree(parameters);
        QualityJsonBounds.requireBounded(root, 24, 10_000, 65_536);
        QualityJsonBounds.requireObject(root, Set.of("strategies"));
        JsonNode strategies = root.path("strategies");
        if (!strategies.isArray() || strategies.isEmpty() || strategies.size() > 4) throw new IllegalArgumentException("strategies must contain one to four entries");
        Set<String> codes = new HashSet<>();
        List<Strategy> result = new ArrayList<>();
        for (JsonNode entry : strategies) {
            QualityJsonBounds.requireObject(entry, Set.of("code", "processorCode", "processorVersion", "parameters", "quality", "onContentFailure", "inputRecipe"));
            String code = text(entry, "code", "[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
            String processor = text(entry, "processorCode", "[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
            String version = text(entry, "processorVersion", "[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
            if (!codes.add(code) || RECURSIVE_PROCESSORS.contains(processor)) throw new IllegalArgumentException("strategy codes must be distinct and delegates cannot recurse");
            JsonNode delegateParameters = entry.get("parameters");
            if (delegateParameters == null || !delegateParameters.isObject()) throw new IllegalArgumentException("strategy parameters must be an explicit object");
            ExtractionQualityPolicy quality = ExtractionQualityPolicy.fromJson(entry.get("quality"));
            Set<FileParseContentFailureReason> onFailure = contentPolicy(entry.path("onContentFailure"));
            if (!onFailure.isEmpty() && result.size() == strategies.size() - 1)
                throw new IllegalArgumentException("content failure continuation requires a following strategy");
            result.add(new Strategy(code, processor, version,
                    mapper.convertValue(delegateParameters, new TypeReference<Map<String, Object>>() { }), quality,
                    mapper.convertValue(entry.get("quality"), new TypeReference<Map<String, Object>>() { }), onFailure, io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.parse(entry.get("inputRecipe"), mapper)));
        }
        return List.copyOf(result);
    }

    /** Called only after the persisted root and its exact context have been validated. Public parameters remain strict. */
    public static List<Strategy> parseFrozenRoot(FileParseUnitPlan root, ObjectMapper mapper) {
        if (root.parentUnitCode() != null || !STRATEGY_PROCESSOR.equals(root.processorCode()) || !"1".equals(root.processorVersion())) {
            throw new IllegalArgumentException("strategy configuration requires its frozen root processor binding");
        }
        JsonNode parameters = mapper.valueToTree(root.parameters());
        QualityJsonBounds.requireBounded(parameters, 24, 10_000, 65_536);
        QualityJsonBounds.requireObject(parameters, Set.of("strategies", "_fileParseDecision"));
        if (parameters.has("_fileParseDecision")) {
            JsonNode decision = parameters.get("_fileParseDecision");
            QualityJsonBounds.requireBounded(decision, 2, 8, 2_048);
            QualityJsonBounds.requireObject(decision, Set.of("routeCode", "profileContentHash", "evidenceDigest"));
            JsonNode route = decision.get("routeCode");
            if (decision.size() != 3 || route == null || !route.isTextual() || route.textValue().isBlank()
                    || !route.textValue().equals(route.textValue().trim()) || route.textValue().length() > 1_024
                    || route.textValue().chars().anyMatch(Character::isISOControl)
                    || !digest(decision.get("profileContentHash")) || !digest(decision.get("evidenceDigest"))) {
                throw new IllegalArgumentException("frozen strategy routing metadata is invalid");
            }
        }
        Map<String, Object> business = new LinkedHashMap<>(root.parameters());
        business.remove("_fileParseDecision");
        return parse(business, mapper);
    }

    private static boolean digest(JsonNode node) {
        return node != null && node.isTextual() && node.textValue().matches("[0-9a-f]{64}");
    }

    public static boolean recursive(String code) { return RECURSIVE_PROCESSORS.contains(code); }

    public static FileParseUnitPlan childPlan(FileParseUnitPlan root, Strategy strategy, ObjectMapper mapper) {
        String code = "attempt-" + CanonicalJson.sha256Hex(mapper.valueToTree(List.of(root.unitCode(), strategy.code())));
        Map<String, Object> parameters = new LinkedHashMap<>(Map.of("parentUnitCode", root.unitCode(), "strategyCode", strategy.code(),
                "delegate", Map.of("processorCode", strategy.processorCode(), "processorVersion", strategy.processorVersion(), "parameters", strategy.parameters()),
                "quality", strategy.qualityParameters()));
        if (!strategy.onContentFailure().isEmpty())
            parameters.put("onContentFailure", strategy.onContentFailure().stream().sorted().map(FileParseContentFailureReason::name).toList());
        return new FileParseUnitPlan(code, root.groupId(), root.artifactIds(), root.profileVersionId(), root.businessHandlerCode(),
                ATTEMPT_PROCESSOR, "1", parameters, root.inputDigest(), root.unitCode(), FileParseUnitKind.STRATEGY, null);
    }

    public static JsonNode schema(ObjectMapper mapper) {
        ObjectNode schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        schema.putArray("required").add("strategies");
        ObjectNode entries = schema.putObject("properties").putObject("strategies").put("type", "array").put("minItems", 1).put("maxItems", 4).putObject("items");
        entries.put("type", "object").put("additionalProperties", false);
        entries.putArray("required").add("code").add("processorCode").add("processorVersion").add("parameters").add("quality");
        ObjectNode fields = entries.putObject("properties");
        fields.putObject("code").put("type", "string").put("pattern", "^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
        fields.putObject("processorCode").put("type", "string").put("maxLength", 128);
        fields.putObject("processorVersion").put("type", "string").put("maxLength", 64);
        fields.putObject("parameters").put("type", "object");
        fields.set("onContentFailure", contentPolicySchema(mapper));
        fields.set("inputRecipe", io.saasforge.fileparsing.core.preprocess.FileParseInputRecipe.schema(mapper));
        ObjectNode quality = fields.putObject("quality").put("type", "object").put("additionalProperties", false).put("minProperties", 1);
        ObjectNode predicates = quality.putObject("properties");
        ObjectNode paths = predicates.putObject("requiredPaths").put("type", "array").put("minItems", 1).put("maxItems", 32).put("uniqueItems", true);
        paths.putObject("items").put("type", "string").put("maxLength", 256).put("pattern", "^/(?:[^~\\x00-\\x1F]|~[01])*$");
        predicates.putObject("minimumFieldCount").put("type", "integer").put("minimum", 0).put("maximum", 10_000);
        predicates.putObject("minimumTextChars").put("type", "integer").put("minimum", 0).put("maximum", 1_000_000);
        predicates.putObject("minimumConfidence").put("type", "number").put("minimum", 0).put("maximum", 1);
        return schema;
    }

    private static String text(JsonNode entry, String key, String pattern) {
        JsonNode value = entry.get(key);
        if (value == null || !value.isTextual() || !value.textValue().matches(pattern)) throw new IllegalArgumentException("strategy " + key + " must be explicit and bounded");
        return value.textValue();
    }

    public record Strategy(String code, String processorCode, String processorVersion, Map<String, Object> parameters,
            ExtractionQualityPolicy quality, Map<String, Object> qualityParameters, Set<FileParseContentFailureReason> onContentFailure, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe inputRecipe) {
        public Strategy {
            parameters = JsonValues.immutableJsonMap(parameters, "strategy delegate parameters");
            qualityParameters = JsonValues.immutableJsonMap(qualityParameters, "strategy quality parameters");
            onContentFailure = Set.copyOf(onContentFailure);
        }
    }

    public static Set<FileParseContentFailureReason> contentPolicy(JsonNode node) {
        if (node.isMissingNode()) return Set.of();
        if (!node.isArray() || node.isEmpty() || node.size() > 2) throw new IllegalArgumentException("content failure policy must declare one or two reasons");
        var result = EnumSet.noneOf(FileParseContentFailureReason.class);
        for (var value : node) {
            if (!value.isString()) throw new IllegalArgumentException("content failure reason must be explicit");
            FileParseContentFailureReason reason = FileParseContentFailureReason.valueOf(value.stringValue());
            if (!result.add(reason)) throw new IllegalArgumentException("content failure reasons must be distinct");
        }
        return Set.copyOf(result);
    }

    public static JsonNode contentPolicySchema(ObjectMapper mapper) {
        var schema = mapper.createObjectNode().put("type", "array").put("minItems", 1).put("maxItems", 2).put("uniqueItems", true);
        var item = schema.putObject("items").put("type", "string");
        item.putArray("enum").add("FIELD_MISSING").add("AMBIGUOUS_LAYOUT");
        return schema;
    }
}
