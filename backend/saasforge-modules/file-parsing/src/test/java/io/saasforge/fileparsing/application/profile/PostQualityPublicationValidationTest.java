package io.saasforge.fileparsing.application.profile;

import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FixedTargetFileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseInputAdapter;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PostQualityPublicationValidationTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void publishesDurableCurrentFlowWithEveryExactRepairDelegateValidated() {
        var profile = profile(repair("ocr", "1", Map.of("mode", "safe")), false, false);
        assertThatCode(() -> validator(profile, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, modeSchema()))).validate(profile)).doesNotThrowAnyException();
    }

    @Test
    void rejectsUnavailableWrongVersionWrongStageOrRemoteOnlyRepairDelegatesBeforePublication() {
        var profile = profile(repair("ocr", "2", Map.of()), false, false);
        for (var delegates : List.of(List.<FileParseStageProcessor>of(),
                List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT, FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode())),
                List.of(delegate("ocr", "2", FileParseStageCode.MAP, FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode())),
                List.of(delegate("ocr", "2", FileParseStageCode.EXTRACT, FileParseExecutionTarget.MANAGED_FUNCTION, mapper.createObjectNode())))) {
            assertThatThrownBy(() -> validator(profile, delegates).validate(profile)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void validatesTheParametersOfEveryPossibleRepairRound() {
        var profile = profile(Map.of("repair", Map.of("rounds", List.of(
                round("first", "ocr", "1", Map.of("mode", "safe")),
                round("second", "ocr", "1", Map.of("mode", "unsafe"))))), false, false);
        assertThatThrownBy(() -> validator(profile, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, modeSchema()))).validate(profile))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("safeParameters");
    }

    @Test
    void rejectsDeferredMappingWithoutActiveRepairRounds() {
        for (var profile : List.of(profile(Map.of(), true, false), profile(Map.of(), true, true)))
            assertThatThrownBy(() -> validator(profile, List.of()).validate(profile)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsCustomOrRemoteTransformsAndRemoteBusinessMatchDuringRepairPublication() {
        var profile = profile(repair("ocr", "1", Map.of()), false, false);
        var custom = add(profile, stage(FileParseStageCode.CLEAN, "custom.clean", "1", Map.of()));
        assertThatThrownBy(() -> validator(custom, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode()))).validate(custom)).isInstanceOf(IllegalArgumentException.class);
        var remote = replace(profile, FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", "remote");
        assertThatThrownBy(() -> validator(remote, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode()))).validate(remote)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsOldMatchAndLayoutVersionsUsingOnlyCurrentRegisteredContracts() {
        var profile = profile(Map.of(), false, true);
        var registry = validator(profile, List.of(delegate("document.layout-extract", "2", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode())));
        for (var invalid : List.of(replace(profile, FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "1", "local"),
                replace(profile, FileParseStageCode.EXTRACT, "document.layout-extract", "1", "local")))
            assertThatThrownBy(() -> registry.validate(invalid)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unavailable");
    }

    @Test
    void publishesReusableDirectOcrTargetsWithPendingMappingAndDormantNormalize() {
        var ocr = new io.saasforge.fileparsing.adapter.capability.OcrParsingTestFixture();
        var target = profile(repair("document.ocr-extract", "1", Map.of("ocrRecognitionType", "GENERAL_TEXT")), true, true);
        target = replace(target, FileParseStageCode.EXTRACT, "document.ocr-extract", "1", "local");
        var complete = add(target, stage(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", Map.of()));
        assertThatCode(() -> validator(complete, List.of(ocr.ocr())).validate(complete)).doesNotThrowAnyException();
        org.assertj.core.api.Assertions.assertThat(ocr.requests).isEmpty();
        org.assertj.core.api.Assertions.assertThat(ocr.stored).isEmpty();
        var rootPairMissing = add(complete, stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()));
        assertThatThrownBy(() -> validator(rootPairMissing, List.of(ocr.ocr())).validate(rootPairMissing)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publishesStrategyTargetsButStillValidatesEveryRepairDelegate() {
        var target = replace(profile(repair("ocr", "1", Map.of("mode", "safe")), false, true),
                FileParseStageCode.EXTRACT, "document.strategy-extract", "1", "local");
        assertThatCode(() -> validator(target, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, modeSchema()))).validate(target)).doesNotThrowAnyException();
        var invalid = replace(profile(repair("ocr", "1", Map.of("mode", "wrong")), false, true),
                FileParseStageCode.EXTRACT, "document.strategy-extract", "1", "local");
        assertThatThrownBy(() -> validator(invalid, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, modeSchema()))).validate(invalid))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("safeParameters");
    }

    @Test
    void contentContinuationRequiresTheExactRegisteredDelegateCapabilityAndParameters() {
        var fieldMissing = io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING;
        var target = strategyProfile(Map.of("mode", "safe"));
        var supported = contentDelegate("ocr", Set.of(fieldMissing), modeSchema());
        assertThatCode(() -> validator(target, List.of(supported)).validate(target)).doesNotThrowAnyException();
        for (var unsupported : List.of(contentDelegate("ocr", Set.of(), modeSchema()),
                contentDelegate("other", Set.of(fieldMissing), modeSchema()))) {
            assertThatThrownBy(() -> validator(target, List.of(unsupported)).validate(target)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> validator(strategyProfile(Map.of("mode", "unsafe")), List.of(supported))
                .validate(strategyProfile(Map.of("mode", "unsafe")))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesNestedAndDirectLayoutScopeSemanticsBeforeAnyRuntimeOcr() {
        var invalid = Map.<String, Object>of("layoutRules", Map.of("version", "v2", "fields", List.of(Map.of(
                "target", "/value", "anchor", Map.of("text", "Amount"), "scope",
                Map.of("rectangle", Map.of("x", .8, "y", 0, "width", .3, "height", .5))))));
        var base = profile(Map.of(), false, true);
        var directStages = base.stages().stream().map(s -> s.stageCode() == FileParseStageCode.EXTRACT
                ? stage(FileParseStageCode.EXTRACT, "document.layout-extract", "2", invalid) : s).toList();
        var direct = definition(directStages);
        // Publication uses the exact registered version, while pure rule validation rejects out-of-page rectangles.
        var descriptor = FileParseProcessorDescriptor.builder("document.layout-extract", "2", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).build();
        var exactLayout = processor(descriptor);
        assertThatThrownBy(() -> validator(direct, List.of(exactLayout)).validate(direct)).isInstanceOf(IllegalArgumentException.class);
        var entry = Map.of("code", "layout", "processorCode", "document.layout-extract", "processorVersion", "2",
                "parameters", invalid, "quality", Map.of("minimumFieldCount", 1));
        var nested = definition(base.stages().stream().map(s -> s.stageCode() == FileParseStageCode.EXTRACT
                ? stage(FileParseStageCode.EXTRACT, "document.strategy-extract", "1", Map.of("strategies", List.of(entry))) : s).toList());
        assertThatThrownBy(() -> validator(nested, List.of(exactLayout)).validate(nested)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void registeredCustomMapPublishesWithExactServerFrozenIdentityAndRejectsUnknownVersion() {
        var transforms = new io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry(
                List.of(new io.saasforge.fileparsing.core.transform.CustomMoneyTransform(),
                        new io.saasforge.fileparsing.core.transform.BuiltinFileParseProjectionTransform(FileParseStageCode.AGGREGATE, mapper)), mapper);
        var profile = add(profile(repair("ocr", "1", Map.of()), false, false), stage(FileParseStageCode.MAP, "custom.money", "1", Map.of()));
        var validator = validator(profile, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode())), transforms);
        assertThatCode(() -> validator.validate(profile)).doesNotThrowAnyException();
        var frozen = validator.freezeImplementations(profile).stages().stream().filter(value -> value.stageCode() == FileParseStageCode.MAP).findFirst().orElseThrow();
        org.assertj.core.api.Assertions.assertThat(frozen.frozenTransform().implementationDigest()).isEqualTo("a".repeat(64));
        var unknown = replace(profile, FileParseStageCode.MAP, "custom.money", "2", "local");
        assertThatThrownBy(() -> validator(unknown, List.of(delegate("ocr", "1", FileParseStageCode.EXTRACT,
                FileParseExecutionTarget.IN_PROCESS, mapper.createObjectNode())), transforms).validate(unknown))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unavailable");
    }

    private FileParseProfileDefinition strategyProfile(Map<String, Object> parameters) {
        var base = profile(Map.of(), false, true);
        var first = Map.<String, Object>of("code", "first", "processorCode", "ocr", "processorVersion", "1",
                "parameters", parameters, "quality", Map.of("minimumFieldCount", 1), "onContentFailure", List.of("FIELD_MISSING"));
        var second = Map.<String, Object>of("code", "second", "processorCode", "ocr", "processorVersion", "1",
                "parameters", Map.of("mode", "safe"), "quality", Map.of("minimumFieldCount", 1));
        return definition(base.stages().stream().map(s -> s.stageCode() == FileParseStageCode.EXTRACT
                ? stage(FileParseStageCode.EXTRACT, "document.strategy-extract", "1", Map.of("strategies", List.of(first, second))) : s).toList());
    }
    private static FileParseStageProcessor contentDelegate(String code,
            Set<io.saasforge.fileparsing.core.quality.FileParseContentFailureReason> reasons, JsonNode schema) {
        return processor(FileParseProcessorDescriptor.builder(code, "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).contentFailures(reasons).safeParameters(schema).build());
    }
    private static FileParseStageProcessor processor(FileParseProcessorDescriptor descriptor) {
        return new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
            @Override public long maximumInputBytes() { return 1024; }
            @Override public long maximumOutputBytes() { return 1024; }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext ignored) { throw new AssertionError("publication cannot execute"); }
        };
    }

    private JsonNode modeSchema() { return mapper.readTree("{\"type\":\"object\",\"required\":[\"mode\"],\"properties\":{\"mode\":{\"const\":\"safe\"}}}"); }
    private static Map<String, Object> repair(String processor, String version, Map<String, Object> params) { return Map.of("repair", Map.of("rounds", List.of(round("retry", processor, version, params)))); }
    private static Map<String, Object> round(String code, String processor, String version, Map<String, Object> params) { return Map.of("code", code, "processorCode", processor, "processorVersion", version, "parameters", params); }
    private FileParseProfileDefinition profile(Map<String, Object> match, boolean pending, boolean nativeOnly) {
        var stages = new ArrayList<>(List.of(stage(FileParseStageCode.INPUT_VALIDATE, "input", "1", Map.of()),
                stage(FileParseStageCode.PREPROCESS, "preprocess", "1", Map.of()), stage(FileParseStageCode.INITIALIZE, "initialize", "1", Map.of()),
                stage(FileParseStageCode.PREPARSE, "preparse", "1", Map.of()),
                stage(FileParseStageCode.EXTRACT, nativeOnly ? "native" : "document.routed-extract", "1", Map.of()),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", match),
                stage(FileParseStageCode.BUSINESS_VALIDATE, "validate", "1", Map.of()), stage(FileParseStageCode.BUILD_CANDIDATE, "candidate", "1", Map.of())));
        if (!nativeOnly) stages.add(stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()));
        if (pending) stages.add(stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", Map.of("version", "1", "fields", List.of(Map.of("id", "amount", "source", "/fields/raw", "target", "/amount", "type", "decimal", "repairOnInvalid", true))))));
        return definition(stages);
    }
    private FileParseProfileDefinition definition(List<FileParseProfileDefinition.StageDefinition> original) {
        var stages = new ArrayList<>(original); stages.sort(Comparator.comparingInt(s -> s.stageCode().ordinal()));
        var last = stages.removeLast(); stages.add(new FileParseProfileDefinition.StageDefinition(last.stageCode(), last.processorCode(), last.processorVersion(), last.routePolicyCode(), 100 - stages.size() * 5, false, last.safeParameters()));
        return new FileParseProfileDefinition(22L, "profile", "Profile", 1, "handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000), stages,
                mapper.createObjectNode(), new FileParseProfileDefinition.QualityPolicy(80), new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7));
    }
    private FileParseProfileDefinition add(FileParseProfileDefinition profile, FileParseProfileDefinition.StageDefinition stage) {
        var stages = new ArrayList<>(profile.stages()); stages.add(stage); return definition(stages);
    }
    private FileParseProfileDefinition replace(FileParseProfileDefinition profile, FileParseStageCode code, String processor, String version, String policy) {
        var stages = profile.stages().stream().map(s -> s.stageCode() == code
                ? new FileParseProfileDefinition.StageDefinition(code, processor, version, policy, s.weight(), false,
                        processor.equals("document.strategy-extract") ? Map.of("strategies", List.of(Map.of("code", "one",
                                "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of("mode", "safe"),
                                "quality", Map.of("minimumFieldCount", 0)))) : s.safeParameters()) : s).toList(); return definition(stages);
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, String version, Map<String, Object> parameters) {
        return new FileParseProfileDefinition.StageDefinition(code, processor, version, "local", 5, false, parameters);
    }
    private FileParseProfileDefinitionValidator validator(FileParseProfileDefinition profile, List<FileParseStageProcessor> extra) {
        return validator(profile, extra, io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(mapper));
    }
    private FileParseProfileDefinitionValidator validator(FileParseProfileDefinition profile, List<FileParseStageProcessor> extra,
            io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry transforms) {
        var processors = new ArrayList<FileParseStageProcessor>();
        for (var stage : profile.stages()) processors.add(delegate(stage.processorCode(), stage.processorVersion(), stage.stageCode(),
                stage.stageCode() == FileParseStageCode.BUSINESS_MATCH ? Set.of(FileParseExecutionTarget.IN_PROCESS, FileParseExecutionTarget.MANAGED_FUNCTION) : Set.of(FileParseExecutionTarget.IN_PROCESS), mapper.createObjectNode()));
        processors.removeIf(current -> extra.stream().anyMatch(override -> current.processorCode().equals(override.processorCode())
                && current.processorVersion().equals(override.processorVersion())));
        processors.addAll(extra);
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("handler");
        var input = new FileParseInputAdapter() {
            @Override public String adapterCode() { return "image"; }
            @Override public Set<String> supportedContentTypes() { return Set.of("image/png"); }
            @Override public FileParseInputInspection inspect(String type, byte[] header) { throw new AssertionError("publication cannot inspect runtime input"); }
        };
        return new FileParseProfileDefinitionValidator(new FileParseBusinessHandlerRegistry(List.of(handler)),
                new FileParseProcessorRegistry(processors, Optional.empty()), new FileParseExecutionPolicyRegistry(List.of(
                        new FixedTargetFileParseExecutionPolicy("local", FileParseExecutionTarget.IN_PROCESS),
                        new FixedTargetFileParseExecutionPolicy("remote", FileParseExecutionTarget.MANAGED_FUNCTION))),
                new FileParseInputAdapterRegistry(List.of(input)), new FileParsingProperties(), transforms);
    }
    private static FileParseStageProcessor delegate(String code, String version, FileParseStageCode stage, FileParseExecutionTarget target, JsonNode schema) {
        return delegate(code, version, stage, Set.of(target), schema);
    }
    private static FileParseStageProcessor delegate(String code, String version, FileParseStageCode stage, Set<FileParseExecutionTarget> targets, JsonNode schema) {
        var descriptor = FileParseProcessorDescriptor.builder(code, version, stage).supportedTargets(targets).safeParameters(schema)
                .outputRoles(stage == FileParseStageCode.PREPROCESS ? Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE) : Set.of()).build();
        return new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
            @Override public long maximumInputBytes() { return 1024; }
            @Override public long maximumOutputBytes() { return 1024; }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext context) { throw new AssertionError("publication cannot execute a delegate"); }
        };
    }
}
