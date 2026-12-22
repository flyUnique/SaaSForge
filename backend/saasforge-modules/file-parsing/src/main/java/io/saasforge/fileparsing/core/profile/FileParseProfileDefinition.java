package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.JsonNode;
import io.saasforge.common.json.JsonValues;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record FileParseProfileDefinition(
        Long appId,
        String profileCode,
        String displayName,
        int versionNo,
        String businessHandlerCode,
        InputPolicy inputPolicy,
        List<StageDefinition> stages,
        JsonNode outputSchema,
        QualityPolicy qualityPolicy,
        ReviewPolicy reviewPolicy,
        RetentionPolicy retentionPolicy
) {

    public FileParseProfileDefinition {
        if (appId == null) {
            throw new IllegalArgumentException("appId must not be null");
        }
        requireText(profileCode, "profileCode must not be blank");
        requireText(displayName, "displayName must not be blank");
        requireText(businessHandlerCode, "businessHandlerCode must not be blank");
        if (versionNo < 1) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        if (inputPolicy == null) {
            throw new IllegalArgumentException("inputPolicy must not be null");
        }
        stages = stages == null ? List.of() : List.copyOf(stages);
        outputSchema = outputSchema == null ? null : outputSchema.deepCopy();
        if (qualityPolicy == null) {
            throw new IllegalArgumentException("qualityPolicy must not be null");
        }
        if (reviewPolicy == null) {
            throw new IllegalArgumentException("reviewPolicy must not be null");
        }
        if (retentionPolicy == null) {
            throw new IllegalArgumentException("retentionPolicy must not be null");
        }
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema == null ? null : outputSchema.deepCopy();
    }

    public FileParseProfileDefinition withBusinessHandlerCode(String nextBusinessHandlerCode) {
        return new FileParseProfileDefinition(
                appId,
                profileCode,
                displayName,
                versionNo,
                nextBusinessHandlerCode,
                inputPolicy,
                stages,
                outputSchema,
                qualityPolicy,
                reviewPolicy,
                retentionPolicy
        );
    }

    public FileParseProfileDefinition withStage(int index, StageDefinition stage) {
        List<StageDefinition> nextStages = new ArrayList<>(stages);
        nextStages.set(index, stage);
        return new FileParseProfileDefinition(
                appId,
                profileCode,
                displayName,
                versionNo,
                businessHandlerCode,
                inputPolicy,
                nextStages,
                outputSchema,
                qualityPolicy,
                reviewPolicy,
                retentionPolicy
        );
    }

    public FileParseProfileDefinition withReviewPolicy(ReviewPolicy nextReviewPolicy) {
        return new FileParseProfileDefinition(
                appId,
                profileCode,
                displayName,
                versionNo,
                businessHandlerCode,
                inputPolicy,
                stages,
                outputSchema,
                qualityPolicy,
                nextReviewPolicy,
                retentionPolicy
        );
    }

    public JsonNode toSnapshotJson(ObjectMapper objectMapper) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("appId", appId);
        root.put("profileCode", profileCode);
        root.put("displayName", displayName);
        root.put("versionNo", versionNo);
        root.put("businessHandlerCode", businessHandlerCode);
        root.set("inputPolicy", inputPolicy.toJson(objectMapper));
        ArrayNode stageArray = objectMapper.createArrayNode();
        for (StageDefinition stage : stages) {
            stageArray.add(stage.toJson(objectMapper));
        }
        root.set("stages", stageArray);
        root.set("outputSchema", outputSchema == null ? objectMapper.createObjectNode() : outputSchema.deepCopy());
        root.set("qualityPolicy", qualityPolicy.toJson(objectMapper));
        root.set("reviewPolicy", reviewPolicy.toJson(objectMapper));
        root.set("retentionPolicy", retentionPolicy.toJson(objectMapper));
        return root;
    }

    public record InputPolicy(
            Set<String> allowedContentTypes,
            long maxBytes,
            int maxPages,
            long maxPixelsPerPage
    ) {

        public InputPolicy {
            if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
                throw new IllegalArgumentException("allowedContentTypes must not be empty");
            }
            allowedContentTypes.forEach(contentType -> requireText(contentType, "allowed content type must not be blank"));
            allowedContentTypes = Set.copyOf(allowedContentTypes);
            if (maxBytes < 1) {
                throw new IllegalArgumentException("maxBytes must be positive");
            }
            if (maxPages < 1) {
                throw new IllegalArgumentException("maxPages must be positive");
            }
            if (maxPixelsPerPage < 1) {
                throw new IllegalArgumentException("maxPixelsPerPage must be positive");
            }
        }

        private JsonNode toJson(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            ArrayNode contentTypes = objectMapper.createArrayNode();
            allowedContentTypes.stream()
                    .sorted(Comparator.naturalOrder())
                    .forEach(contentTypes::add);
            node.set("allowedContentTypes", contentTypes);
            node.put("maxBytes", maxBytes);
            node.put("maxPages", maxPages);
            node.put("maxPixelsPerPage", maxPixelsPerPage);
            return node;
        }
    }

    public record StageDefinition(
            FileParseStageCode stageCode,
            String processorCode,
            String processorVersion,
            String routePolicyCode,
            int weight,
            boolean skipped,
            Map<String, Object> safeParameters,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            io.saasforge.fileparsing.core.transform.FileParseTransformBinding frozenTransform,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding frozenFlow
    ) {
        public StageDefinition(FileParseStageCode stageCode, String processorCode, String processorVersion, String routePolicyCode,
                int weight, boolean skipped, Map<String, Object> safeParameters) {
            this(stageCode, processorCode, processorVersion, routePolicyCode, weight, skipped, safeParameters, null, null);
        }

        public StageDefinition(FileParseStageCode stageCode, String processorCode, String processorVersion, String routePolicyCode,
                int weight, boolean skipped, Map<String, Object> safeParameters,
                io.saasforge.fileparsing.core.transform.FileParseTransformBinding frozenTransform) {
            this(stageCode, processorCode, processorVersion, routePolicyCode, weight, skipped, safeParameters, frozenTransform, null);
        }

        public StageDefinition {
            if (stageCode == null) {
                throw new IllegalArgumentException("stageCode must not be null");
            }
            requireText(processorCode, "processorCode must not be blank");
            requireText(processorVersion, "processorVersion must not be blank");
            requireText(routePolicyCode, "routePolicyCode must not be blank");
            if (weight < 0) {
                throw new IllegalArgumentException("weight must not be negative");
            }
            safeParameters = safeParameters == null ? Map.of() : JsonValues.immutableJsonMap(safeParameters, "safeParameters");
        }

        private JsonNode toJson(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("stageCode", stageCode.name());
            node.put("processorCode", processorCode);
            node.put("processorVersion", processorVersion);
            node.put("routePolicyCode", routePolicyCode);
            node.put("weight", weight);
            node.put("skipped", skipped);
            node.set("safeParameters", objectMapper.valueToTree(safeParameters));
            if (frozenTransform != null) node.set("frozenTransform", objectMapper.valueToTree(frozenTransform));
            if (frozenFlow != null) node.set("frozenFlow", objectMapper.valueToTree(frozenFlow));
            return node;
        }
    }

    public record QualityPolicy(int minQualityScore) {

        public QualityPolicy {
            if (minQualityScore < 0 || minQualityScore > 100) {
                throw new IllegalArgumentException("minQualityScore must be between 0 and 100");
            }
        }

        private JsonNode toJson(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("minQualityScore", minQualityScore);
            return node;
        }
    }

    public record ReviewPolicy(boolean required) {

        private JsonNode toJson(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("required", required);
            return node;
        }
    }

    public record RetentionPolicy(int intermediateDays) {

        public RetentionPolicy {
            if (intermediateDays < 1) {
                throw new IllegalArgumentException("intermediateDays must be positive");
            }
        }

        private JsonNode toJson(ObjectMapper objectMapper) {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("intermediateDays", intermediateDays);
            return node;
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
