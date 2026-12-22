package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PostQualityProjectionTest {
    private final JsonMapper mapper = new JsonMapper();
    private final PostQualityProjection projection = new PostQualityProjection(mapper);

    @Test void initialNormalizationUsesVerifiedReceiptValuesWithoutReplayingTheStageOrReplacingRoots() {
        var pipeline=profile();var stages=new java.util.ArrayList<>(pipeline.stageConfig());
        stages.add(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.NORMALIZE,"builtin.normalize","1","local-only-v1",1,false,Map.of()));
        when(pipeline.stageConfig()).thenReturn(stages);var source=unit("p1","1.25",false);var calls=new java.util.concurrent.atomic.AtomicInteger();
        var result=projection.projectInitial(pipeline,Map.of(21L,pipeline),Map.of("p1",source),null,(input,view)->{
            calls.incrementAndGet();assertThat(input.selected().get("p1")).isSameAs(source);assertThat(view).isEqualTo("cleanedUnitCandidates");
            var candidate=input.candidates().getFirst();assertThat(candidate.value().path("value").asText()).isEqualTo("1.25");
            return List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate(candidate.rootCode(),candidate.sourceRefs(),mapper.readTree("{\"value\":\"2.50\"}")));
        });
        assertThat(calls).hasValue(1);assertThat(candidate(result).at("/items/0/amount").decimalValue()).isEqualByComparingTo("250");
        assertThat(result.executions()).hasSize(3);assertThat(source.result().at("/extractedCandidate/value").asText()).isEqualTo("1.25");
        assertThatThrownBy(()->projection.project(pipeline,Map.of(21L,pipeline),Map.of("p1",source))).hasMessage("post-quality projection cannot replay NORMALIZE");
    }
    @Test void initialReceiptSourceCannotChangeRootOrArtifactAttributionAndCannotAcceptRepairSelections() {
        var pipeline=profile();var stages=new java.util.ArrayList<>(pipeline.stageConfig());
        stages.add(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.NORMALIZE,"builtin.normalize","1","local-only-v1",1,false,Map.of()));
        when(pipeline.stageConfig()).thenReturn(stages);var source=unit("p1","1.25",false);
        assertThatThrownBy(()->projection.projectInitial(pipeline,Map.of(21L,pipeline),Map.of("p1",source),null,(input,view)->{
            var value=input.candidates().getFirst();return List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("other-root",value.sourceRefs(),value.value()));
        })).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->projection.projectInitial(pipeline,Map.of(21L,pipeline),Map.of("p1",source),null,(input,view)->{
            var value=input.candidates().getFirst();return List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate(value.rootCode(),List.of("artifact:999"),value.value()));
        })).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->projection.projectInitial(pipeline,Map.of(21L,pipeline),Map.of("p1",unit("p1","1.25",true)),null,(input,view)->{throw new AssertionError("must not read an initial normalization receipt for a repair");}))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void replayStartsFromRawResultsAndConvertsEachValueExactlyOnce() {
        var profile = profile();
        var projected = projection.project(profile, Map.of(21L, profile), Map.of("p1", unit("p1", "1.25", false)));
        assertThat(candidate(projected).at("/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        assertThat(projected.pending()).isEmpty();
        assertThat(projected.problems()).isEmpty();
    }

    @Test void pendingConversionsRetainActualUnitSourceAndRawScalar() {
        var profile = profile();
        var original = unit("p1", "I.25", false);
        var projected = projection.project(profile, Map.of(21L, profile), Map.of("p1", original));
        assertThat(projected.pending()).singleElement().satisfies(pending -> {
            assertThat(pending.unitCode()).isEqualTo("p1");
            assertThat(pending.sourceResultDigest()).isEqualTo(original.resultDigest());
            assertThat(pending.problem().repair().value().asText()).isEqualTo("I.25");
        });
        assertThat(candidate(projected).at("/items/0/amount").isMissingNode()).isTrue();
    }

    @Test void selectedRepairKeepsRootIdentityAndUsesActualRepairArtifactProvenance() {
        var profile = profile();
        Map<String, FileParseUnitSnapshot> selected = new LinkedHashMap<>();
        selected.put("p1", unit("p1", "1.25", false));
        selected.put("p2", unit("p2", "2.50", true));
        var result = projection.project(profile, Map.of(21L, profile), selected);
        assertThat(candidate(result).at("/items/1/amount").decimalValue()).isEqualByComparingTo("250");
        assertThat(result.traces()).anySatisfy(trace -> {
            assertThat(trace.path("unitCode").asText()).isEqualTo("p2");
            assertThat(trace.path("selectedUnitCode").asText()).isEqualTo("repair-p2");
            assertThat(trace.path("sourceRefs")).contains(mapper.valueToTree("artifact:802"));
        });
    }

    @Test void omittedAndSkippedStagesDoNotRunJustBecauseTargetDefinesThem() {
        var target = profile();
        var pipeline = profile();
        when(pipeline.stageConfig()).thenReturn(List.of());
        var result = projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false)));
        assertThat(candidate(result).path("value").asText()).isEqualTo("1.25");
        assertThat(candidate(result).has("items")).isFalse();
    }

    @Test void corruptResultAndCrossAppSelectionAreNeverProjectionInputs() {
        var profile = profile();
        var source = unit("p1", "1.25", false);
        var corrupt = new FileParseUnitSnapshot(source.unitId(), source.scope(), source.plan(), source.state(),
                source.generation(), source.attempt(), null, mapper.createObjectNode(), source.resultDigest(), List.of(), null, false);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", corrupt)))
                .isInstanceOf(IllegalArgumentException.class);
        when(profile.appId()).thenReturn(12L);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", source)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void selectionOrderIsDeterministicAndResultJsonIsDefensivelyCopied() {
        var profile = profile();
        var first = projection.project(profile, Map.of(21L, profile), Map.of("p2", unit("p2", "2.50", true), "p1", unit("p1", "1.25", false)));
        Map<String, FileParseUnitSnapshot> reversed = new LinkedHashMap<>();
        reversed.put("p2", unit("p2", "2.50", true));
        reversed.put("p1", unit("p1", "1.25", false));
        var second = projection.project(profile, Map.of(21L, profile), reversed);
        assertThat(first).isEqualTo(second);
        ((tools.jackson.databind.node.ObjectNode) candidate(first)).put("changed", true);
        assertThat(candidate(first).has("changed")).isFalse();
        ((tools.jackson.databind.node.ObjectNode) first.traces().getFirst()).put("changed", true);
        assertThat(first.traces().getFirst().has("changed")).isFalse();
    }

    @Test void absentOrSkippedAggregationCannotSilentlyMergeMultipleUnits() {
        var pipeline = profile();
        var target = profile();
        when(pipeline.stageConfig()).thenReturn(List.of());
        assertThatThrownBy(() -> projection.project(pipeline, Map.of(21L, target), Map.of(
                "p1", unit("p1", "1.25", false), "p2", unit("p2", "2.50", true))))
                .isInstanceOf(IllegalArgumentException.class);
        when(pipeline.stageConfig()).thenReturn(List.of(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", "local-only-v1", 1, true, Map.of())));
        assertThat(candidate(projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false)))))
                .isEqualTo(mapper.readTree("{\"value\":\"1.25\"}"));
    }

    @Test void targetRulesOverrideOnlyStagesActuallyEnabledByPipeline() {
        var pipeline = profile();
        var target = profile();
        when(target.stageConfig()).thenReturn(List.of(stage(FileParseStageCode.MAP,
                "{\"version\":\"target\",\"fields\":[{\"source\":\"/value\",\"target\":\"/amount\",\"type\":\"decimal\",\"factor\":\"10\"}]}")));
        assertThat(candidate(projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                .at("/items/0/amount").decimalValue()).isEqualByComparingTo("12.5");
    }

    @Test void exactSoleExtractedGroupIsAdmittedAndMalformedOrForeignRawViewsReject() {
        var profile = profile();
        var original = unit("p1", "1.25", false);
        var raw = mapper.valueToTree(Map.of("extractedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", Map.of("value", "1.25")))));
        assertThat(candidate(projection.project(profile, Map.of(21L, profile), Map.of("p1", withResult(original, raw))))
                .at("/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        for (JsonNode invalid : List.of(
                mapper.readTree("{\"normalizedCandidate\":{\"value\":\"1.25\"}}"),
                mapper.readTree("{\"extractedCandidateGroups\":[{\"groupId\":\"22\",\"candidate\":{}}]}"),
                mapper.readTree("{\"extractedCandidateGroups\":[{\"groupId\":21,\"candidate\":{}}]}"),
                mapper.readTree("{\"extractedCandidateGroups\":[],\"extractedCandidate\":{}}"))) {
            assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", withResult(original, invalid))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void ordinaryBlockingMappingProblemsRemainSeparateFromPendingFindings() {
        var profile = profile();
        when(profile.stageConfig()).thenReturn(List.of(stage(FileParseStageCode.MAP,
                "{\"version\":\"1\",\"fields\":[{\"source\":\"/missing\",\"target\":\"/value\",\"type\":\"string\",\"required\":true}]}")));
        var result = projection.project(profile, Map.of(21L, profile), Map.of("p1", unit("p1", "1.25", false)));
        assertThat(result.problems()).singleElement().satisfies(problem -> assertThat(problem.blocking()).isTrue());
        assertThat(result.pending()).isEmpty();
        assertThat(candidate(result).has("value")).isFalse();
    }

    @Test void identityAndProfileBindingCannotBeChangedBySelectionMap() {
        var profile = profile();
        var original = unit("p1", "1.25", false);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("other", original)))
                .isInstanceOf(IllegalArgumentException.class);
        when(profile.profileVersionId()).thenReturn(32L);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", original)))
                .isInstanceOf(IllegalArgumentException.class);
        when(profile.profileVersionId()).thenReturn(31L);
        when(profile.businessHandlerCode()).thenReturn("other");
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", original)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void traceBudgetRejectsExcessiveReplayEvidence() {
        var profile = profile();
        var raw = mapper.createObjectNode();
        var candidate = raw.putObject("extractedCandidate");
        for (int index = 0; index <= 10_000; index++) candidate.put("k" + index, " value ");
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", withResult(unit("p1", "1.25", false), raw))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void strategySelectionsAndMixedTenantRequestsRejectBeforeReplay() {
        var profile = profile();
        var source = unit("p1", "1.25", false);
        var strategyPlan = new FileParseUnitPlan("strategy", 21L, List.of(101L), 31L, "business", "ocr", "1", Map.of(),
                "input", "p1", FileParseUnitKind.STRATEGY, null);
        var strategy = new FileParseUnitSnapshot(source.unitId(), source.scope(), strategyPlan, source.state(),
                source.generation(), source.attempt(), null, source.result(), source.resultDigest(), List.of(), null, false, 1, null);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", strategy)))
                .isInstanceOf(IllegalArgumentException.class);
        var second = unit("p2", "2.50", false);
        var foreign = new FileParseUnitSnapshot(second.unitId(), new FileParseExecutionScope(8L, 11L, 9L), second.plan(),
                second.state(), second.generation(), second.attempt(), null, second.result(), second.resultDigest(), List.of(), null, false);
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), Map.of("p1", source, "p2", foreign)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> projection.project(profile, Map.of(), Map.of("p1", source)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void defaultRulesMatchTheNormalPureStageDefaults() {
        var profile = profile();
        when(profile.stageConfig()).thenReturn(List.of(
                FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "builtin.clean", "1", "local-only-v1", 1, false, Map.of())),
                FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP, "builtin.map", "1", "local-only-v1", 1, false, Map.of())),
                FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", "local-only-v1", 1, false, Map.of()))));
        var result = projection.project(profile, Map.of(21L, profile), Map.of("p1", unit("p1", " 1.25 ", false)));
        assertThat(candidate(result)).isEqualTo(mapper.readTree("{\"value\":\" 1.25 \"}"));
        assertThat(result.problems()).isEmpty();
        assertThat(result.pending()).isEmpty();
    }

    @Test void activeNormalizeAndCustomTransformStagesCannotEnterPureReplay() {
        var pipeline = profile();
        var target = profile();
        for (var invalid : List.of(
                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", "local-only-v1", 1, false, Map.of()),
                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP, "custom.map", "1", "local-only-v1", 1, false, Map.of()))) {
            when(pipeline.stageConfig()).thenReturn(List.of(invalid));
            assertThatThrownBy(() -> projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void targetNormalizeMetadataDoesNotBlockStagesTheRootActuallyExecutes() {
        var pipeline = profile();
        var target = profile();
        when(target.stageConfig()).thenReturn(List.of(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.NORMALIZE, "custom.normalize", "1", "local-only-v1", 1, false, Map.of())));
        assertThatCode(() -> projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                .doesNotThrowAnyException();
        assertThat(candidate(projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                .at("/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        when(pipeline.stageConfig()).thenReturn(List.of());
        assertThat(candidate(projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false)))))
                .isEqualTo(mapper.readTree("{\"value\":\"1.25\"}"));
    }

    @Test void customTargetCleanOnlyRejectsWhenRootCleanIsActive() {
        var pipeline = profile();
        var target = profile();
        when(target.stageConfig()).thenReturn(List.of(
                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.NORMALIZE, "custom.normalize", "1", "local-only-v1", 1, false, Map.of()),
                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "custom.clean", "1", "local-only-v1", 1, false, Map.of())));
        assertThatThrownBy(() -> projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                .isInstanceOf(IllegalArgumentException.class);
        for (var stages : List.of(List.<FileParseProfileDefinition.StageDefinition>of(), List.of(
                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "builtin.clean", "1", "local-only-v1", 1, true, Map.of())))) {
            when(pipeline.stageConfig()).thenReturn(stages);
            assertThatCode(() -> projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false))))
                    .doesNotThrowAnyException();
            assertThat(candidate(projection.project(pipeline, Map.of(21L, target), Map.of("p1", unit("p1", "1.25", false)))))
                    .isEqualTo(mapper.readTree("{\"value\":\"1.25\"}"));
        }
    }

    @Test void customMapExecutesAndReplaysIdentically() {
        var transforms = new FileParseProjectionTransformRegistry(
                List.of(new io.saasforge.fileparsing.core.transform.CustomMoneyTransform()), mapper);
        var projection = new PostQualityProjection(mapper, transforms);
        var profile = profile();
        when(profile.stageConfig()).thenReturn(List.of(transforms.freeze(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.MAP, "custom.money", "1", "local-only-v1", 1, false, Map.of()))));
        var raw = mapper.readTree("{\"extractedCandidate\":{\"raw\":\"12.50\"}}");
        var selected = Map.of("p1", withResult(unit("p1", "12.50", false), raw));
        var actual = projection.project(profile, Map.of(21L, profile), selected);
        assertThat(CanonicalJson.toCanonicalString(candidate(actual))).isEqualTo(CanonicalJson.toCanonicalString(mapper.readTree("{\"amount\":12.50}")));
        assertThat(candidate(actual).path("amount").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(projection.project(profile, Map.of(21L, profile), selected)).isEqualTo(actual);
        assertThat(actual.traces().getFirst().path("sourcePointer").asText()).isEqualTo("/raw");
        assertThat(actual.traces().getFirst().path("before")).isEqualTo(mapper.readTree("\"12.50\""));
    }

    @Test void registeredPureTransformKeepsBothAppsSeparateAndRejectsCrossAppTargets() {
        var transforms = new FileParseProjectionTransformRegistry(
                List.of(new io.saasforge.fileparsing.core.transform.CustomMoneyTransform()), mapper);
        var projection = new PostQualityProjection(mapper, transforms);
        for (Long app : List.of(11L, 12L)) {
            var own = profile(); when(own.appId()).thenReturn(app);
            when(own.stageConfig()).thenReturn(List.of(transforms.freeze(new FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.MAP, "custom.money", "1", "local", 1, false, Map.of()))));
            var base = unit("p1", "12.50", false);
            var raw = mapper.readTree("{\"extractedCandidate\":{\"raw\":\"12.50\"}}");
            var selected = new FileParseUnitSnapshot(base.unitId(), new FileParseExecutionScope(7L, app, 9L), base.plan(), base.state(),
                    base.generation(), base.attempt(), null, raw, CanonicalJson.sha256Hex(raw), base.createdArtifactIds(), null, false);
            assertThat(projection.project(own, Map.of(21L, own), Map.of("p1", selected)).candidates().get(21L).path("amount").decimalValue())
                    .isEqualByComparingTo("12.50");
            var foreign = profile(); when(foreign.appId()).thenReturn(app == 11L ? 12L : 11L);
            assertThatThrownBy(() -> projection.project(own, Map.of(21L, foreign), Map.of("p1", selected)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Profile");
        }
    }

    @Test void projectionUsesCandidateDepthSeparatelyFromItsExecutionFactEnvelope() {
        var profile = profile();
        when(profile.stageConfig()).thenReturn(List.of(stage(FileParseStageCode.CLEAN, "{\"version\":\"1\"}")));
        for (int depth : List.of(30, 64)) {
            JsonNode candidate = mapper.valueToTree("leaf");
            for (int index = 0; index < depth; index++) candidate = mapper.createObjectNode().set("child", candidate);
            var raw = mapper.createObjectNode().set("extractedCandidate", candidate);
            var selected = Map.of("p1", withResult(unit("p1", "ignored", false), raw));
            var result = projection.project(profile, Map.of(21L, profile), selected);
            assertThat(candidate(result)).isEqualTo(candidate);
            assertThat(result.executions()).hasSize(1);
        }
        JsonNode tooDeep = mapper.valueToTree("leaf");
        for (int index = 0; index < 65; index++) tooDeep = mapper.createObjectNode().set("child", tooDeep);
        var invalid = Map.of("p1", withResult(unit("p1", "ignored", false), mapper.createObjectNode().set("extractedCandidate", tooDeep)));
        assertThatThrownBy(() -> projection.project(profile, Map.of(21L, profile), invalid)).isInstanceOf(IllegalArgumentException.class);
    }

    private JsonNode candidate(PostQualityProjection.Result result) {
        assertThat(result.candidates()).containsKey(21L);
        return result.candidates().get(21L);
    }

    private FileParseUnitSnapshot withResult(FileParseUnitSnapshot source, JsonNode result) {
        return new FileParseUnitSnapshot(source.unitId(), source.scope(), source.plan(), source.state(), source.generation(),
                source.attempt(), source.leaseUntil(), result, CanonicalJson.sha256Hex(result), source.createdArtifactIds(),
                source.errorCode(), source.retryable(), source.parentAttempt(), null);
    }

    private FileParseProfileVersion profile() {
        var profile = mock(FileParseProfileVersion.class);
        when(profile.appId()).thenReturn(11L);
        when(profile.profileVersionId()).thenReturn(31L);
        when(profile.businessHandlerCode()).thenReturn("business");
        when(profile.stageConfig()).thenReturn(List.of(
                stage(FileParseStageCode.CLEAN, "{\"version\":\"1\",\"trim\":true}"),
                stage(FileParseStageCode.MAP, """
                        {"version":"1","fields":[{"id":"amount","source":"/value","target":"/amount",
                        "type":"decimal","factor":"100","repairOnInvalid":true}]}
                        """),
                stage(FileParseStageCode.AGGREGATE, "{\"version\":\"1\",\"collectAt\":\"/items\",\"arrayPolicy\":\"APPEND\"}")));
        return profile;
    }

    private FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String rules) {
        return FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(code, "builtin." + code.name().toLowerCase(), "1", "local-only-v1",
                1, false, Map.of("rules", mapper.readTree(rules))));
    }

    private FileParseUnitSnapshot unit(String rootCode, String value, boolean repaired) {
        String code = repaired ? "repair-" + rootCode : rootCode;
        var plan = new FileParseUnitPlan(code, 21L, List.of(101L), 31L, "business", "ocr", "1", Map.of(), "input",
                repaired ? rootCode : null, repaired ? FileParseUnitKind.REPAIR : FileParseUnitKind.ROOT,
                repaired ? new FileParseRepairSource(0, 1, "a".repeat(64)) : null);
        JsonNode result = mapper.valueToTree(Map.of("extractedCandidate", Map.of("value", value)));
        return new FileParseUnitSnapshot(101L, new FileParseExecutionScope(7L, 11L, 9L), plan, FileParseUnitSnapshot.State.SUCCEEDED,
                1, 1, null, result, CanonicalJson.sha256Hex(result), repaired ? List.of(802L) : List.of(801L), null, false,
                repaired ? 1 : null, null);
    }
}
