package io.saasforge.fileparsing.application.debug;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FileParseDebugDemoProfileDefinitionFactory {

    public static final String PROFILE_CODE = "demo-batch-document";
    public static final String DISPLAY_NAME = "文件解析 Flow 参考示例";
    public static final int VERSION_NO = 12;

    public FileParseProfileDefinition definition(Long appId) {
        if (appId == null) {
            throw new IllegalArgumentException("appId must not be null");
        }
        return new FileParseProfileDefinition(
                appId,
                PROFILE_CODE,
                DISPLAY_NAME,
                VERSION_NO,
                DemoFileParseBusinessHandler.HANDLER_CODE,
                new FileParseProfileDefinition.InputPolicy(
                        Set.of("application/pdf", "application/zip", "text/plain", "application/json", "text/csv"),
                        20L * 1024L * 1024L,
                        20,
                        40_000_000L
                ),
                List.of(
                        stage(FileParseStageCode.INPUT_VALIDATE, "builtin.input-validate", "local-only-v1", 10, Map.of()),
                        stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", "local-only-v1", 20, Map.of(
                                "groupingMode", "PER_REQUEST",
                                "groupType", "document",
                                "localPdfRenderingEnabled", true,
                                "checkpointTypes", List.of("GROUP_CONFIRMATION"),
                                "checkpointRejectionStatus", "FAILED",
                                "checkpointDeadlineSeconds", 900
                        )),
                        stage(FileParseStageCode.EXTRACT, "flow.extract", "local-only-v1", 30,
                                Map.of("flow", FileParseDebugDemoFlows.extraction())),
                        stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "local-only-v1", 15, Map.of()),
                        stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "local-only-v1", 5, Map.of()),
                        stage(FileParseStageCode.BUSINESS_VALIDATE, "business-handler.validate", "local-only-v1", 10, Map.of()),
                        stage(FileParseStageCode.BUILD_CANDIDATE, "builtin.build-candidate", "local-only-v1", 10, Map.of())
                ),
                outputSchema(),
                new FileParseProfileDefinition.QualityPolicy(0),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
    }

    private static FileParseProfileDefinition.StageDefinition stage(
            FileParseStageCode stageCode,
            String processorCode,
            String routePolicyCode,
            int weight,
            Map<String, Object> safeParameters
    ) {
        return new FileParseProfileDefinition.StageDefinition(
                stageCode,
                processorCode,
                stageCode == FileParseStageCode.BUSINESS_MATCH ? "2" : "1",
                routePolicyCode,
                weight,
                false,
                safeParameters
        );
    }

    private static JsonNode outputSchema() {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("type", "object");
        root.put("additionalProperties", true);
        ObjectNode page = JsonNodeFactory.instance.objectNode();
        page.put("type", "object");
        page.putArray("required").add("text").add("fields").add("tables").add("sourceReferences");
        ObjectNode fields = page.putObject("properties");
        fields.putObject("text").put("type", "string").put("minLength", 1).put("pattern", "\\S");
        fields.putObject("fields").put("type", "object");
        fields.putObject("tables").put("type", "array");
        fields.putObject("sourceReferences").put("type", "array").put("minItems", 1);
        var alternatives = root.putArray("oneOf");
        alternatives.add(page);
        ObjectNode multiple = alternatives.addObject();
        multiple.put("type", "object");
        multiple.putArray("required").add("pages");
        multiple.putObject("properties").putObject("pages").put("type", "array")
                .put("minItems", 2).put("maxItems", 20).set("items", page.deepCopy());
        return root;
    }
}
