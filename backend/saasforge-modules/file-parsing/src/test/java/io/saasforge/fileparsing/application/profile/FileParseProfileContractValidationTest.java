package io.saasforge.fileparsing.application.profile;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class FileParseProfileContractValidationTest {

    @Test
    void publicationAllowsACompletePipelineWithoutUnneededOptionalStages() {
        assertThatCode(() -> validator(List.of()).validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 10, false, Map.of()),
                stage(FileParseStageCode.EXTRACT, "extract", 60, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 20, false, Map.of())
        ))).doesNotThrowAnyException();
    }

    @Test
    void publicationRejectsRepeatedStagesEvenWhenWeightsAndProcessorsAreValid() {
        assertThatThrownBy(() -> validator(List.of()).validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 10, false, Map.of()),
                stage(FileParseStageCode.EXTRACT, "extract", 30, false, Map.of()),
                stage(FileParseStageCode.EXTRACT, "extract", 30, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 20, false, Map.of())
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate stage");
    }

    @Test void routedExtractionRequiresRouteAndAggregationAndRejectsWholeCandidateNormalize() {
        var routed = processor(descriptor("document.routed-extract", FileParseStageCode.EXTRACT)
                .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build());
        assertThatThrownBy(() -> validator(List.of(routed)).validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 10, false, Map.of()),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", 60, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 20, false, Map.of())
        ))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ROUTE");
    }

    @Test
    void fixedDocumentRouteCanOmitPreparseButFeatureDependentRoutesStillRequireIt() {
        var validator = validator(List.of(
                processor(descriptor("initialize", FileParseStageCode.INITIALIZE).build()),
                processor(descriptor("document.route", FileParseStageCode.ROUTE).build()),
                processor(descriptor("document.routed-extract", FileParseStageCode.EXTRACT).build()),
                processor(descriptor("builtin.aggregate", FileParseStageCode.AGGREGATE).build())));
        Map<String, Object> fixed = Map.of("routeCode", "fixed", "profileCode", "target", "profileVersionNo", 1,
                "granularity", "PAGE", "fallback", true);
        assertThatCode(() -> validator.validate(routedProfileWithoutPreparse(fixed))).doesNotThrowAnyException();
        var conditional = new java.util.LinkedHashMap<>(fixed);
        conditional.remove("fallback");
        conditional.put("when", Map.of("pointer", "/probe/documentType", "equals", "pdf"));
        assertThatThrownBy(() -> validator.validate(routedProfileWithoutPreparse(conditional)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PREPARSE");
        var minimumConfidence = new java.util.LinkedHashMap<>(fixed);
        minimumConfidence.put("minimumConfidence", 0.8);
        assertThatThrownBy(() -> validator.validate(routedProfileWithoutPreparse(minimumConfidence)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PREPARSE");
    }

    private FileParseProfileDefinition routedProfileWithoutPreparse(Map<String, Object> route) {
        return profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 10, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess", 10, false, Map.of()),
                stage(FileParseStageCode.INITIALIZE, "initialize", 10, false, Map.of()),
                stage(FileParseStageCode.ROUTE, "document.route", 10, false, Map.of("routes", List.of(route))),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", 30, false, Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 10, false, Map.of()));
    }

    @Test
    void publicationChecksEveryDeclaredRouteAndNeverManufacturesARuntimeRequest() {
        var routing = new FileParseExecutionPolicy() {
            @Override public String policyCode() { return "local-only-v1"; }
            @Override public Set<FileParseExecutionTarget> targetsForDefinition(
                    io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition) {
                return Set.of(FileParseExecutionTarget.IN_PROCESS, FileParseExecutionTarget.MANAGED_FUNCTION);
            }
            @Override public FileParseExecutionPlan resolve(FileParseProcessorContext context) {
                throw new AssertionError("Configuration validation must not call runtime routing");
            }
        };
        assertThatThrownBy(() -> validator(List.of(), routing).validate(profileWithExtract("extract", Map.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not support route target MANAGED_FUNCTION");
    }

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void publishRejectsStageWhenProcessorRequiresArtifactRoleThatPreviousStagesDoNotProduce() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.requires-page", FileParseStageCode.EXTRACT)
                        .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                        .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 5, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess", 0, true, Map.of()),
                stage(FileParseStageCode.EXTRACT, "extract.requires-page", 45, false, Map.of()),
                stage(FileParseStageCode.NORMALIZE, "normalize", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "match", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 20, false, Map.of())
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("input artifact role PREPROCESS_PAGE is not produced");
    }

    @Test
    void publishRejectsSafeParametersOutsideProcessorSchema() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.with-timeout", FileParseStageCode.EXTRACT)
                        .safeParameters(objectMapper.createObjectNode()
                                .put("type", "object")
                                .put("additionalProperties", false)
                                .set("properties", objectMapper.createObjectNode()
                                        .set("timeoutSeconds", objectMapper.createObjectNode()
                                                .put("type", "integer")
                                                .put("maximum", 60))))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profileWithExtract(
                "extract.with-timeout", Map.of("timeoutSeconds", 9999)
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("safeParameters");
    }

    @Test
    void publishRejectsMissingRequiredSafeParameter() {
        ObjectNode schema = objectMapper.createObjectNode()
                .put("type", "object")
                .put("additionalProperties", false);
        schema.set("required", objectMapper.createArrayNode().add("modelMode"));
        schema.set("properties", objectMapper.createObjectNode()
                .set("modelMode", objectMapper.createObjectNode()
                        .put("type", "string")));
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.requires-mode", FileParseStageCode.EXTRACT)
                        .safeParameters(schema)
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profileWithExtract(
                "extract.requires-mode", Map.of()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("safeParameters");
    }

    @Test
    void publishRejectsNestedArraySafeParameterViolations() {
        ObjectNode ruleSchema = objectMapper.createObjectNode()
                .put("type", "object");
        ruleSchema.set("required", objectMapper.createArrayNode().add("field"));
        ruleSchema.set("properties", objectMapper.createObjectNode()
                .set("field", objectMapper.createObjectNode()
                        .put("type", "string")));
        ObjectNode rulesSchema = objectMapper.createObjectNode()
                .put("type", "array");
        rulesSchema.set("items", ruleSchema);
        ObjectNode schema = objectMapper.createObjectNode()
                .put("type", "object");
        schema.set("properties", objectMapper.createObjectNode()
                .set("rules", rulesSchema));
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.rules", FileParseStageCode.EXTRACT)
                        .safeParameters(schema)
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profileWithExtract(
                "extract.rules", Map.of("rules", List.of(Map.of("field", 42)))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("safeParameters");
    }

    @Test
    void publishRejectsInvalidProcessorSafeParameterSchema() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.invalid-schema", FileParseStageCode.EXTRACT)
                        .safeParameters(objectMapper.createObjectNode().put("type", "unknown-type"))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profileWithExtract(
                "extract.invalid-schema", Map.of()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("safeParameters schema is invalid");
    }

    @Test
    void publishRejectsInvalidProfileOutputSchema() {
        FileParseProfileDefinitionValidator validator = validator(List.of());

        assertThatThrownBy(() -> validator.validate(profileWithOutputSchema(
                objectMapper.createObjectNode().put("type", "unknown-type")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("profile output schema is invalid");
    }

    @Test
    void publishRejectsUnknownRemoteOutputArtifactRole() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("extract.remote", FileParseStageCode.EXTRACT)
                        .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profileWithExtract(
                "extract.remote", Map.of("remoteOutputArtifactRoles", List.of("AI_RAW"))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("remote output artifact role AI_RAW");
    }

    @Test
    void publishRejectsCheckpointPolicyOutsideProcessorDescriptor() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("preprocess.checkpoint", FileParseStageCode.PREPROCESS)
                        .checkpointTypes(Set.of(FileParseCheckpointType.GROUP_CONFIRMATION))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 5, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess.checkpoint", 20, false,
                        Map.of("checkpointTypes", List.of("RISK_CONFIRMATION"))),
                stage(FileParseStageCode.EXTRACT, "extract", 35, false, Map.of()),
                stage(FileParseStageCode.NORMALIZE, "normalize", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "match", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 10, false, Map.of())
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("checkpoint type RISK_CONFIRMATION");
    }

    @Test
    void publishRejectsUnknownCheckpointRejectionStatus() {
        FileParseProfileDefinitionValidator validator = validator(List.of(
                processor(descriptor("preprocess.checkpoint", FileParseStageCode.PREPROCESS)
                        .checkpointTypes(Set.of(FileParseCheckpointType.GROUP_CONFIRMATION))
                        .build())
        ));

        assertThatThrownBy(() -> validator.validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 5, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess.checkpoint", 20, false,
                        Map.of(
                                "checkpointTypes", List.of("GROUP_CONFIRMATION"),
                                "checkpointRejectionStatus", "SUCCEEDED"
                        )),
                stage(FileParseStageCode.EXTRACT, "extract", 35, false, Map.of()),
                stage(FileParseStageCode.NORMALIZE, "normalize", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "match", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 10, false, Map.of())
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("checkpointRejectionStatus");
    }

    @Test
    void publicationRejectsUnrecognizedOcrTypeBeforeExecution() {
        assertThatThrownBy(() -> ocrValidator().validate(profileWithExtract(
                "document.ocr-extract", Map.of("ocrRecognitionType", "UNKNOWN"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("safeParameters");
    }

    @Test
    void publicationAcceptsConfiguredOcrTypesAndDefault() {
        for (Map<String, Object> parameters : List.<Map<String, Object>>of(
                Map.of("ocrRecognitionType", "PASSPORT"), Map.of("ocrRecognitionType", "TABLE"), Map.of())) {
            ocrValidator().validate(profileWithExtract("document.ocr-extract", parameters));
        }
    }

    @Test
    void publicationRejectsMalformedOcrProviderCodesBeforeExecution() {
        for (Object provider : List.of("", "Volcengine", " tencent", "a/b", "a".repeat(41), 7, List.of("aliyun"))) {
            assertThatThrownBy(() -> ocrValidator().validate(profileWithExtract(
                    "document.ocr-extract", Map.of("ocrProviderCode", provider))))
                    .as("provider code %s", provider)
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("safeParameters");
        }
    }

    @Test
    void publicationAcceptsOcrProviderRouteWithoutRestrictingExistingAdditionalParameters() {
        for (String provider : List.of("aliyun", "tencent", "volcengine", "custom-http", "partner.ocr_v2", "a".repeat(40))) {
            ocrValidator().validate(profileWithExtract("document.ocr-extract",
                    Map.of("ocrProviderCode", provider, "previouslyAcceptedOption", true)));
        }
    }

    @Test
    void ocrProviderRouteDoesNotPermitConnectionOrCredentialOverrides() {
        for (String field : List.of("providerCode", "endpoint", "credential", "apiKey")) {
            assertThatThrownBy(() -> ocrValidator().validate(profileWithExtract("document.ocr-extract",
                    Map.of("ocrProviderCode", "volcengine", field, "forbidden"))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("forbidden profile field");
        }
    }

    @Test void publicationValidatesDeclaredRecoveryImplementationAndRejectsUnregisteredRenderer() {
        var parameters = Map.<String, Object>of("pdfRecovery", Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(
                Map.of("code", "fallback", "version", "1", "steps", List.of(Map.of("operation", Map.of("code", "poppler.render",
                        "version", "26.05.0", "digest", "a".repeat(64)), "parameters", Map.of()))))));
        var processor = processor(descriptor("builtin.document-preprocess", FileParseStageCode.PREPROCESS).build());
        assertThatThrownBy(() -> validator(List.of(processor)).validate(profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 10, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 10, false, parameters),
                stage(FileParseStageCode.EXTRACT, "extract", 50, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 20, false, Map.of()))))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class)
                .hasMessage("FILE_PARSE_PREPROCESS_IMPLEMENTATION_MISSING");
    }

    @Test void pdfVariantSourceContractRejectsCropOrImageUpstreamAcrossTargetSuperset() {
        var recipe = Map.of("code", "rerender", "version", "1", "steps", List.of(Map.of("operation",
                objectMapper.convertValue(io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false), Map.class), "parameters", Map.of())));
        var targets = List.of(stage(FileParseStageCode.EXTRACT, "document.strategy-extract", 1, false, Map.of("strategies", List.of(
                Map.of("code", "rerender", "processorCode", "document.ocr", "processorVersion", "1", "parameters", Map.of(),
                        "quality", Map.of("minimumFieldCount", 1), "inputRecipe", recipe)))));
        var source = profile(stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 100, false, Map.of()));
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireSource(source, targets, objectMapper))
                .hasMessageContaining("PDF_PAGE");
        var pdfSource = new FileParseProfileDefinition(source.appId(), source.profileCode(), source.displayName(), source.versionNo(), source.businessHandlerCode(),
                new FileParseProfileDefinition.InputPolicy(Set.of("application/pdf"), 1024, 1, 1000), source.stages(), source.outputSchema(), source.qualityPolicy(), source.reviewPolicy(), source.retentionPolicy());
        assertThatCode(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireSource(pdfSource, targets, objectMapper)).doesNotThrowAnyException();
        var cropSource = new FileParseProfileDefinition(source.appId(), source.profileCode(), source.displayName(), source.versionNo(), source.businessHandlerCode(),
                pdfSource.inputPolicy(), List.of(stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 100, false, Map.of("regions", Map.of()))),
                source.outputSchema(), source.qualityPolicy(), source.reviewPolicy(), source.retentionPolicy());
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireSource(cropSource, targets, objectMapper))
                .hasMessageContaining("PDF_PAGE");
    }

    @Test void effectiveVariantBudgetCombinesRecoveryAndInheritedRepairAndDeduplicatesFullRecipes() {
        var pdfOperation = objectMapper.convertValue(io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false), Map.class);
        java.util.function.BiFunction<String, Integer, Map<String, Object>> pdf = (code, dpi) -> Map.of("code", code, "version", "1", "steps", List.of(
                Map.of("operation", pdfOperation, "parameters", Map.of("dpi", dpi))));
        var a = pdf.apply("a", 72); var b = pdf.apply("b", 72); var c = pdf.apply("c", 72);
        assertThatCode(() -> io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery.parse(
                Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(a, pdf.apply("a", 73), pdf.apply("a", 74))), objectMapper)).doesNotThrowAnyException();
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery.parse(
                Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(a, a)), objectMapper)).isInstanceOf(IllegalArgumentException.class);
        var recovery = stage(FileParseStageCode.PREPROCESS, "builtin.document-preprocess", 1, false,
                Map.of("pdfRecovery", Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(a, b, c))));
        java.util.function.BiFunction<String, Map<String, Object>, Map<String, Object>> strategy = (code, recipe) -> Map.of(
                "code", code, "processorCode", "document.ocr", "processorVersion", "1", "parameters", Map.of(),
                "quality", Map.of("minimumFieldCount", 1), "inputRecipe", recipe);
        var five = stage(FileParseStageCode.EXTRACT, "document.strategy-extract", 1, false, Map.of("strategies", List.of(
                strategy.apply("first", pdf.apply("a", 73)), strategy.apply("second", pdf.apply("a", 74)))));
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireEffective(List.of(recovery), List.of(five), objectMapper))
                .hasMessageContaining("four distinct");
        var four = stage(FileParseStageCode.EXTRACT, "document.strategy-extract", 1, false, Map.of("strategies", List.of(
                strategy.apply("first", a), strategy.apply("second", pdf.apply("a", 74)))));
        assertThatCode(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireEffective(List.of(recovery), List.of(four), objectMapper)).doesNotThrowAnyException();
        var inherited = stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", 1, false, Map.of("repair", Map.of("rounds", List.of(
                Map.of("code", "repair", "processorCode", "document.ocr", "processorVersion", "1", "parameters", Map.of(), "inputRecipe", pdf.apply("a", 73))))));
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.preprocess.FileParseInputRecipeProfiles.requireEffective(List.of(recovery, inherited), List.of(four), objectMapper))
                .hasMessageContaining("four distinct");
    }

    private FileParseProfileDefinitionValidator ocrValidator() {
        OcrProvider provider = org.mockito.Mockito.mock(OcrProvider.class);
        org.mockito.Mockito.when(provider.providerCode()).thenReturn("test-ocr");
        return validator(List.of(
                processor(descriptor("preprocess", FileParseStageCode.PREPROCESS)
                        .outputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE)).build()),
                new DocumentOcrExtractProcessor(new SynchronousOcrRecognitionService(provider),
                        objectMapper)));
    }

    private FileParseProfileDefinitionValidator validator(List<FileParseStageProcessor> overrides) {
        return validator(overrides, policy());
    }

    private FileParseProfileDefinitionValidator validator(List<FileParseStageProcessor> overrides, FileParseExecutionPolicy routing) {
        List<FileParseStageProcessor> processors = List.of(
                processor(descriptor("input", FileParseStageCode.INPUT_VALIDATE).build()),
                processor(descriptor("preprocess", FileParseStageCode.PREPROCESS).skippable(true).build()),
                processor(descriptor("extract", FileParseStageCode.EXTRACT)
                        .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build()),
                processor(descriptor("normalize", FileParseStageCode.NORMALIZE).build()),
                processor(descriptor("match", FileParseStageCode.BUSINESS_MATCH).build()),
                processor(descriptor("validate", FileParseStageCode.BUSINESS_VALIDATE).build()),
                processor(descriptor("candidate", FileParseStageCode.BUILD_CANDIDATE).candidateItems(true).build())
        );
        java.util.ArrayList<FileParseStageProcessor> registered = new java.util.ArrayList<>(processors);
        registered.removeIf(processor -> overrides.stream().anyMatch(override ->
                override.descriptor().stageCode() == processor.descriptor().stageCode()));
        registered.addAll(overrides);
        FileParseBusinessHandler handler = org.mockito.Mockito.mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("generic-handler");
        return new FileParseProfileDefinitionValidator(
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                new FileParseProcessorRegistry(registered, Optional.empty()),
                new FileParseExecutionPolicyRegistry(List.of(routing)),
                new FileParseInputAdapterRegistry(List.of(inputAdapter())),
                new FileParsingProperties(),
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(objectMapper),
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of(
                        new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer()),
                        new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, io.saasforge.fileparsing.port.FileParseWorkloadGuard.unlimited())))
        );
    }

    private FileParseProfileDefinition profileWithExtract(String processorCode, Map<String, Object> parameters) {
        return profile(
                stage(FileParseStageCode.INPUT_VALIDATE, "input", 5, false, Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess", 20, false, Map.of()),
                stage(FileParseStageCode.EXTRACT, processorCode, 35, false, parameters),
                stage(FileParseStageCode.NORMALIZE, "normalize", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "match", 10, false, Map.of()),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 10, false, Map.of())
        );
    }

    private FileParseProfileDefinition profileWithOutputSchema(tools.jackson.databind.JsonNode outputSchema) {
        return new FileParseProfileDefinition(
                2L,
                "generic-profile",
                "Generic profile",
                1,
                "generic-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                List.of(
                        stage(FileParseStageCode.INPUT_VALIDATE, "input", 5, false, Map.of()),
                        stage(FileParseStageCode.PREPROCESS, "preprocess", 20, false, Map.of()),
                        stage(FileParseStageCode.EXTRACT, "extract", 35, false, Map.of()),
                        stage(FileParseStageCode.NORMALIZE, "normalize", 10, false, Map.of()),
                        stage(FileParseStageCode.BUSINESS_MATCH, "match", 10, false, Map.of()),
                        stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", 10, false, Map.of()),
                        stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", 10, false, Map.of())
                ),
                outputSchema,
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
    }

    private FileParseProfileDefinition profile(FileParseProfileDefinition.StageDefinition... stages) {
        return new FileParseProfileDefinition(
                2L,
                "generic-profile",
                "Generic profile",
                1,
                "generic-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                List.of(stages),
                objectMapper.createObjectNode().put("type", "object"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
    }

    private static FileParseProfileDefinition.StageDefinition stage(
            FileParseStageCode stageCode,
            String processorCode,
            int weight,
            boolean skipped,
            Map<String, Object> parameters
    ) {
        return new FileParseProfileDefinition.StageDefinition(
                stageCode, processorCode, "1", "local-only-v1", weight, skipped, parameters
        );
    }

    private static FileParseProcessorDescriptor.Builder descriptor(String code, FileParseStageCode stageCode) {
        return FileParseProcessorDescriptor.builder(code, "1", stageCode)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS));
    }

    private static FileParseStageProcessor processor(FileParseProcessorDescriptor descriptor) {
        return new FileParseStageProcessor() {
            @Override
            public FileParseProcessorDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public long maximumInputBytes() {
                return 1024;
            }

            @Override
            public long maximumOutputBytes() {
                return 1024;
            }

            @Override
            public FileParseProcessorResult execute(FileParseProcessorContext context) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static FileParseExecutionPolicy policy() {
        return new FileParseExecutionPolicy() {
            @Override
            public Set<FileParseExecutionTarget> targetsForDefinition(
                    io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition
            ) {
                return Set.of(FileParseExecutionTarget.IN_PROCESS);
            }

            @Override
            public String policyCode() {
                return "local-only-v1";
            }

            @Override
            public FileParseExecutionPlan resolve(FileParseProcessorContext context) {
                return new FileParseExecutionPlan("local-only-v1", FileParseExecutionTarget.IN_PROCESS, Map.of());
            }
        };
    }

    private static FileParseInputAdapter inputAdapter() {
        return new FileParseInputAdapter() {
            @Override
            public String adapterCode() {
                return "image";
            }

            @Override
            public Set<String> supportedContentTypes() {
                return Set.of("image/png");
            }

            @Override
            public FileParseInputInspection inspect(String contentType, byte[] header) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
