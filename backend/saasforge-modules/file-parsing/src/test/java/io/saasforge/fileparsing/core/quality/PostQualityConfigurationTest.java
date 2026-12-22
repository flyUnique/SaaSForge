package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostQualityConfigurationTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test void flowHostKeepsRepairPolicyInItsNativeContractAndUsesTheExactTargetOverride() {
        var policy = repair(round("first", "document.ocr-extract", "1"));
        var flow = Map.of("schemaVersion", "file-parse-tool-flow/v1", "body", Map.of("type", "SEQUENCE", "id", "auxiliary", "steps", List.of(),
                "yield", Map.of("type", "CONSTANT", "value", Map.of())));
        var root = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "flow.business-match", "1", Map.of("flow", flow, "contract", policy))), FileParseProfileVersion.Status.DRAFT);
        assertThat(PostQualityConfiguration.required(root)).isTrue();
        assertThat(PostQualityConfiguration.matchParameters(root, root)).isEqualTo(policy);
        var target = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "flow.business-match", "1", Map.of("flow", flow))), FileParseProfileVersion.Status.DRAFT);
        assertThat(PostQualityConfiguration.matchParameters(target, root)).isEqualTo(policy);
        var override = repair(round("second", "document.layout-extract", "1"));
        target = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "flow.business-match", "1", Map.of("flow", flow, "contract", override))), FileParseProfileVersion.Status.DRAFT);
        assertThat(PostQualityConfiguration.matchParameters(target, root)).isEqualTo(override);
    }

    @Test
    void parsesAtMostTwoExplicitRoundsAndFreezesNestedDelegateParameters() {
        var nested = new ArrayList<>(List.of("one"));
        Map<String, Object> round = new LinkedHashMap<>(round("first", "document.ocr-extract", "1"));
        round.put("parameters", Map.of("values", nested));
        var rounds = PostQualityConfiguration.parse(repair(round, round("second", "document.layout-extract", "2")), mapper);
        nested.add("changed");
        assertThat(rounds).hasSize(2);
        assertThat(rounds.getFirst().code()).isEqualTo("first");
        assertThat(rounds.getFirst().parameters()).isEqualTo(Map.of("values", List.of("one")));
        assertThatThrownBy(() -> ((List<?>) rounds.getFirst().parameters().get("values")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> rounds.clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(PostQualityConfiguration.parse(Map.of(), mapper)).isEmpty();
    }

    @Test
    void rejectsUnknownMissingDuplicateRecursiveAndOversizedFrozenConfiguration() {
        var invalid = new ArrayList<Map<String, Object>>(List.of(
                Map.of("unexpected", true), Map.of("repair", Map.of()), repair(),
                repair(round("a", "ocr", "1"), round("b", "ocr", "1"), round("c", "ocr", "1")),
                repair(round("a", "ocr", "1"), round("a", "ocr", "2")),
                repair(round("bad code", "ocr", "1")), repair(Map.of("code", "a", "processorCode", "ocr", "processorVersion", "1")),
                repair(round("a", "ocr", "version with spaces"))));
        for (String code : List.of("document.strategy-extract", "document.extraction-attempt", "document.routed-extract", "document.repair-attempt", "document.route"))
            invalid.add(repair(round("a", code, "1")));
        Map<String, Object> huge = new LinkedHashMap<>(round("a", "ocr", "1"));
        huge.put("parameters", Map.of("text", "x".repeat(65_537))); invalid.add(repair(huge));
        for (var value : invalid) assertThatThrownBy(() -> PostQualityConfiguration.parse(value, mapper)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void detectsRepairAndPendingMappingOnlyOnActiveStages() {
        assertThat(PostQualityConfiguration.required(profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", repair(round("a", "ocr", "1"))))))).isTrue();
        assertThat(PostQualityConfiguration.required(profile(List.of(stage(FileParseStageCode.MAP, "builtin.map", "1", pendingMap()))))).isTrue();
        var active = stage(FileParseStageCode.MAP, "builtin.map", "1", pendingMap());
        var skipped = new FileParseProfileDefinition.StageDefinition(active.stageCode(), active.processorCode(), active.processorVersion(), "local", 0, true, active.safeParameters());
        assertThat(PostQualityConfiguration.required(profile(List.of(skipped)))).isFalse();
        assertThat(PostQualityConfiguration.required(profile(List.of(stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", Map.of("fields", List.of(Map.of("repairOnInvalid", false))))))))).isFalse();
    }

    @Test
    void acceptsOnlyFrozenDurableRootsAndKnownPureTransformationsWhenRepairIsRequired() {
        var stages = durable();
        assertThatCode(() -> PostQualityConfiguration.validatePipeline(profile(stages), mapper)).doesNotThrowAnyException();
        for (FileParseStageCode code : List.of(FileParseStageCode.ROUTE, FileParseStageCode.EXTRACT, FileParseStageCode.BUSINESS_MATCH)) {
            var missing = new ArrayList<>(stages); missing.removeIf(s -> s.stageCode() == code);
            if (code == FileParseStageCode.BUSINESS_MATCH) missing.add(stage(FileParseStageCode.MAP, "builtin.map", "1", pendingMap()));
            assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(missing), mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        for (FileParseStageCode code : List.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE)) {
            var invalid = new ArrayList<>(stages); invalid.add(stage(code, "custom.transform", "1", Map.of()));
            assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(invalid), mapper)).isInstanceOf(IllegalArgumentException.class);
            invalid.set(invalid.size() - 1, stage(code, "builtin." + code.name().toLowerCase(java.util.Locale.ROOT), "1", Map.of()));
            assertThatCode(() -> PostQualityConfiguration.validatePipeline(profile(invalid), mapper)).doesNotThrowAnyException();
        }
    }

    @Test
    void rejectsActiveNormalizeRatherThanAddingAnotherReplayStage() {
        var stages = durable();
        stages.add(stage(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", Map.of()));
        assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(stages), mapper)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pendingMappingsRequireRepairRoundsAndActiveCurrentBusinessMatch() {
        var stages = durable(); stages.add(stage(FileParseStageCode.MAP, "builtin.map", "1", pendingMap()));
        for (String version : List.of("1", "2")) {
            var invalid = new ArrayList<>(stages);
            invalid.removeIf(s -> s.stageCode() == FileParseStageCode.BUSINESS_MATCH);
            invalid.add(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", version, Map.of()));
            assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(invalid), mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var unitless = new ArrayList<>(stages); unitless.removeIf(s -> s.stageCode() == FileParseStageCode.ROUTE || s.stageCode() == FileParseStageCode.EXTRACT);
        assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(unitless), mapper)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doesNotInventMissingPureStagesOrReplaySkippedStages() {
        var stages = durable();
        stages.add(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "custom.clean", "42", "remote", 0, true, Map.of()));
        assertThatCode(() -> PostQualityConfiguration.validatePipeline(profile(stages), mapper)).doesNotThrowAnyException();
        assertThatCode(() -> PostQualityConfiguration.validatePipeline(profile(List.of(stage(FileParseStageCode.EXTRACT, "native", "1", Map.of()))), mapper)).doesNotThrowAnyException();
    }

    @Test
    void detectsJsonNodeAndNestedArrayItemRepairRulesWithoutRepresentationBypass() {
        var direct = mapper.valueToTree(pendingMap().get("rules"));
        var nested = Map.of("version", "1", "fields", List.of(Map.of("type", "array", "source", "/rows", "target", "/items",
                "items", Map.of("fields", List.of(Map.of("source", "/raw", "target", "/amount", "type", "decimal", "repairOnInvalid", true))))));
        for (var rules : List.of(direct, mapper.valueToTree(nested))) {
            var profile = profile(List.of(stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", rules))));
            assertThat(PostQualityConfiguration.required(profile)).isTrue();
            assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile, mapper)).isInstanceOf(IllegalArgumentException.class);
        }
        var mapProfile = profile(List.of(stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", nested))));
        assertThat(PostQualityConfiguration.required(mapProfile)).isTrue();
    }

    @Test
    void validatesUnmarkedRootReplayEligibilityWhenOnlyARoutedTargetDeclaresRepair() {
        var stages = durable();
        stages.removeIf(stage -> stage.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        stages.add(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of()));
        assertThat(PostQualityConfiguration.required(profile(stages))).isFalse();
        assertThatCode(() -> PostQualityConfiguration.validateReplayStages(profile(stages))).doesNotThrowAnyException();
        stages.add(stage(FileParseStageCode.CLEAN, "custom.clean", "1", Map.of()));
        assertThatThrownBy(() -> PostQualityConfiguration.validateReplayStages(profile(stages))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsDirectOcrAndStrategyTargetsWithTheirOwnRoundsAndDormantNormalizeMetadata() {
        for (String extract : List.of("document.ocr-extract", "document.strategy-extract")) {
            var stages = new ArrayList<>(List.of(stage(FileParseStageCode.EXTRACT, extract, "1", Map.of()),
                    stage(FileParseStageCode.MAP, "builtin.map", "1", pendingMap()),
                    stage(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", Map.of()),
                    stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", repair(round("retry", "document.ocr-extract", "1")))));
            assertThat(PostQualityConfiguration.required(profile(stages))).isTrue();
            assertThatCode(() -> PostQualityConfiguration.validatePipeline(profile(stages), mapper)).doesNotThrowAnyException();
            assertThatThrownBy(() -> PostQualityConfiguration.validateReplayStages(profile(stages))).isInstanceOf(IllegalArgumentException.class);
            stages.add(stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()));
            assertThatThrownBy(() -> PostQualityConfiguration.validatePipeline(profile(stages), mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void targetMatchWithoutExplicitRepairInheritsRootPolicyWhileExplicitRoundsOverride() {
        var rootParameters = repair(round("root", "document.ocr-extract", "1"));
        var root = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", rootParameters)));
        var emptyTarget = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of())));
        assertThat(PostQualityConfiguration.matchParameters(emptyTarget, root)).isEqualTo(rootParameters);
        var targetParameters = repair(round("target", "document.layout-extract", "2"));
        var explicit = profile(List.of(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", targetParameters)));
        assertThat(PostQualityConfiguration.matchParameters(explicit, root)).isEqualTo(targetParameters);
        var skipped = profile(List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.BUSINESS_MATCH,
                "business-handler.match", "2", "local", 0, true, targetParameters)));
        assertThat(PostQualityConfiguration.matchParameters(skipped, root)).isEqualTo(rootParameters);
        assertThat(PostQualityConfiguration.matchParameters(profile(List.of()), root)).isEqualTo(rootParameters);
        assertThatThrownBy(() -> PostQualityConfiguration.matchParameters(emptyTarget, profile(List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Map<String, Object> pendingMap() { return Map.of("rules", Map.of("version", "1", "fields", List.of(Map.of("repairOnInvalid", true)))); }
    @SafeVarargs
    private static Map<String, Object> repair(Map<String, Object>... rounds) { return Map.of("repair", Map.of("rounds", List.of(rounds))); }
    private static Map<String, Object> round(String code, String processor, String version) { return Map.of("code", code, "processorCode", processor, "processorVersion", version, "parameters", Map.of()); }
    private static ArrayList<FileParseProfileDefinition.StageDefinition> durable() {
        return new ArrayList<>(List.of(stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", "1", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", repair(round("a", "document.ocr-extract", "1")))));
    }
    private static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, String version, Map<String, Object> params) {
        return new FileParseProfileDefinition.StageDefinition(code, processor, version, "local", 10, false, params);
    }
    private FileParseProfileVersion profile(List<FileParseProfileDefinition.StageDefinition> stages) {
        return profile(stages, FileParseProfileVersion.Status.PUBLISHED);
    }
    private FileParseProfileVersion profile(List<FileParseProfileDefinition.StageDefinition> stages, FileParseProfileVersion.Status status) {
        return new FileParseProfileVersion(1L, 2L, 3L, "profile", 1, "handler", status,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 10, 10000), stages,
                mapper.createObjectNode(), new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7), "a".repeat(64));
    }
}
