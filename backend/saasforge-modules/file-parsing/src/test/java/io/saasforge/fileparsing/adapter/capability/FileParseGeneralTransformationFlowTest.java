package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseGeneralTransformationFlowTest {
    private final JsonMapper mapper = new JsonMapper();
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
    private final FileParseProfileVersion profile = mock(FileParseProfileVersion.class);

    @Test void routedExtractionKeepsEachSuccessfulPageAsAnIndependentRawCandidate() {
        setup();
        var execution = mock(FileParseUnitExecutionService.class);
        var first = snapshot("p1", 101L, 20);
        var second = snapshot("p2", 102L);
        when(execution.execute(any(), any())).thenReturn(new io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete(List.of(first, second)));
        var processor = new DocumentRoutedExtractProcessor(execution, units, mapper);
        var result = processor.execute(context(FileParseStageCode.EXTRACT, Map.of()));
        var json = mapper.valueToTree(result.safePayload());
        assertThat(json.path("extractedUnitCandidates").size()).isEqualTo(2);
        assertThat(json.at("/groupQualityScores/21").asInt()).isEqualTo(20);
        assertThat(json.at("/extractedUnitCandidates/0/unitCode").asText()).isEqualTo("p1");
        assertThat(json.at("/extractedUnitCandidates/1/candidate/page").asText()).isEqualTo("p2");
    }

    @Test void cleansAndMapsEachPageBeforeAggregatingWithSeparateTransformationProvenance() {
        setup();
        Map<String, Object> input = Map.of("extractedUnitCandidates", List.of(
                Map.of("unitCode", "p1", "groupId", "21", "candidate", Map.of("name", " one ", "value", "1.25")),
                Map.of("unitCode", "p2", "groupId", "21", "candidate", Map.of("name", " two ", "value", "2.50"))));
        var cleaned = processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, input));
        var mapped = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, cleaned.safePayload()));
        var aggregated = processor(FileParseStageCode.AGGREGATE).execute(context(FileParseStageCode.AGGREGATE, mapped.safePayload()));
        var json = mapper.valueToTree(aggregated.safePayload());
        assertThat(json.at("/normalizedCandidateGroups/0/candidate/items/0/name").asText()).isEqualTo("one");
        assertThat(json.at("/normalizedCandidateGroups/0/candidate/items/1/name").asText()).isEqualTo("two");
        assertThat(json.at("/normalizedCandidateGroups/0/candidate/items/1/amount").decimalValue()).isEqualByComparingTo("250");
        assertThat(json.path("transformationTraces").isArray()).isTrue();
        assertThat(json.path("transformationTraces").size()).isGreaterThan(3);
        assertThat(json.path("transformationTraces")).anySatisfy(trace -> {
            assertThat(trace.path("unitCode").asText()).isEqualTo("p1");
            assertThat(trace.path("stageCode").asText()).isEqualTo("MAP");
            assertThat(trace.path("sourceRefs")).contains(mapper.valueToTree("artifact:101"))
                    .doesNotContain(mapper.valueToTree("artifact:102"));
        });
        assertThat(json.path("transformationTraces")).anySatisfy(trace -> {
            assertThat(trace.path("operation").asText()).isEqualTo("COLLECT");
            assertThat(trace.path("unitCode").asText()).isEqualTo("p1");
            assertThat(trace.path("sourcePointer").asText()).isEqualTo("/candidate");
            assertThat(trace.path("targetPointer").asText()).isEqualTo("/items");
        });
        assertThat(json.at("/normalizedCandidateGroups/0/candidate").has("transformationTraces")).isFalse();
    }

    @Test void aFrozenRootGraphIsNeverReplacedByAnImplicitBuiltinWhenTheTargetHasNoOverride() {
        setup();
        try(var installed=new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            var graph=installed.stage(FileParseStageCode.CLEAN,Map.of(),11L,"root");
            when(profile.appId()).thenReturn(11L);when(profile.profileVersionId()).thenReturn(30L);when(profile.stageConfig()).thenReturn(List.of(graph));
            var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(11L);when(target.profileVersionId()).thenReturn(31L);when(target.stageConfig()).thenReturn(List.of());
            var processor=new FileParseTransformationProcessor("builtin.clean","1",installed.transforms,(scope,group,fallback)->group==null?profile:target,units,mapper);
            var input=Map.<String,Object>of("extractedUnitCandidates",List.of(Map.of("unitCode","p1","groupId","21","candidate",Map.of("name"," one ")),
                    Map.of("unitCode","p2","groupId","21","candidate",Map.of("name"," two "))));
            assertThatThrownBy(()->processor.execute(context(FileParseStageCode.CLEAN,input))).hasMessage("FLOW_TRANSFORMATION_EXECUTOR_UNAVAILABLE");
        }
    }

    @Test void aConfiguredGroupGraphTransformsBothActualRootsThroughOneNativeGroupEntry() {
        setup();
        try(var installed=new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            var parameters=Map.<String,Object>of("rules",Map.of("version","1","trim",true));
            var graph=installed.stage(FileParseStageCode.CLEAN,parameters,11L,"root");
            when(profile.appId()).thenReturn(11L);when(profile.profileVersionId()).thenReturn(30L);when(profile.stageConfig()).thenReturn(List.of(graph));
            var target=mock(FileParseProfileVersion.class);when(target.appId()).thenReturn(11L);when(target.profileVersionId()).thenReturn(31L);when(target.stageConfig()).thenReturn(List.of());
            var groups=new java.util.ArrayList<Long>();
            io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort flows=(context,input)->{
                groups.add(input.groupId());assertThat(input.candidates()).hasSize(2);assertThat(input.selected()).containsOnlyKeys("p1","p2");
                var frame=mapper.createObjectNode();frame.set("source",mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("p1","p2"),"artifacts",List.of(
                    Map.of("artifactId","101","checksumSha256","a".repeat(64)),Map.of("artifactId","102","checksumSha256","b".repeat(64))))));
                frame.set("candidates",mapper.valueToTree(input.candidates()));frame.set("retainedProblems",mapper.valueToTree(input.retainedProblems()));
                frame.set("transformations",mapper.valueToTree(input.traces()));frame.set("executions",mapper.valueToTree(input.executions()));
                var output=installed.tools.require("projection.clean","1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),parameters,List.of()),
                    new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
                // Controlled algorithm adapter only; this marker cannot pass final independent native Flow proof acceptance.
                return new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(output.value().path("projection"),mapper.createObjectNode().put("fixtureOnly",true));
            };
            var processor=new FileParseTransformationProcessor("builtin.clean","1",installed.transforms,(scope,group,fallback)->group==null?profile:target,units,mapper,()->flows);
            var input=Map.<String,Object>of("extractedUnitCandidates",List.of(Map.of("unitCode","p1","groupId","21","candidate",Map.of("name"," one ")),
                Map.of("unitCode","p2","groupId","21","candidate",Map.of("name"," two "))));
            var result=mapper.valueToTree(processor.execute(context(FileParseStageCode.CLEAN,input)).safePayload());
            assertThat(result.at("/cleanedUnitCandidates/0/candidate/name").asString()).isEqualTo("one");
            assertThat(result.at("/cleanedUnitCandidates/1/candidate/name").asString()).isEqualTo("two");
            assertThat(result.path("_fileParseTransformExecutions")).hasSize(2);
            assertThat(result.path("_fileParseFlowProofs")).hasSize(1);
            assertThat(groups).containsExactly(21L);
        }
    }

    @Test void consecutiveGroupGraphsReuseTheExactPriorEvidenceAndKeepOnlyCurrentStageProofs() {
        setup();
        try (var installed = new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            var clean = installed.stage(FileParseStageCode.CLEAN, Map.of("rules", Map.of("version", "1", "trim", true)), 11L, "root");
            var map = installed.stage(FileParseStageCode.MAP, Map.of("rules", Map.of("version", "1", "fields", List.of(
                    Map.of("source", "/names", "target", "/items", "type", "copy")))), 11L, "root");
            var aggregate = installed.stage(FileParseStageCode.AGGREGATE, Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND")), 11L, "root");
            when(profile.appId()).thenReturn(11L); when(profile.stageConfig()).thenReturn(List.of(clean, map, aggregate));
            var seen = new java.util.ArrayList<Integer>();
            var begun = new java.util.ArrayList<FileParseStageCode>();
            io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort flows = new io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort() {
                @Override public FileParseProcessorContext begin(FileParseProcessorContext context) { begun.add(context.stageCode()); return context; }
                @Override public io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output execute(FileParseProcessorContext context,
                        io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Input input) {
                seen.add(input.executions().size());
                var frame = mapper.createObjectNode();
                frame.set("source", mapper.valueToTree(Map.of("groupId", "21", "rootCodes", List.of("p1", "p2"), "artifacts", List.of(
                        Map.of("artifactId", "101", "checksumSha256", "a".repeat(64)), Map.of("artifactId", "102", "checksumSha256", "b".repeat(64))))));
                frame.set("candidates", mapper.valueToTree(input.candidates())); frame.set("retainedProblems", mapper.valueToTree(input.retainedProblems()));
                frame.set("transformations", mapper.valueToTree(input.traces())); frame.set("executions", mapper.valueToTree(input.executions()));
                var tool = installed.tools.require("projection." + context.stageCode().name().toLowerCase(java.util.Locale.ROOT), "1");
                var parameters = mapper.valueToTree(input.stage().safeParameters().get("flow")).path("body").path("parameters");
                Map<String, Object> config = mapper.convertValue(parameters, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
                var result = tool.execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection", frame), config, List.of()),
                        new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
                return new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"),
                        mapper.createObjectNode().put("fixtureOnly", context.stageCode().name()));
                }
            };
            Map<String, Object> payload = Map.of("extractedUnitCandidates", List.of(
                    Map.of("unitCode", "p1", "groupId", "21", "candidate", Map.of("names", List.of(" one "))),
                    Map.of("unitCode", "p2", "groupId", "21", "candidate", Map.of("names", List.of(" two ")))));
            for (var stage : List.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE)) {
                var processor = new FileParseTransformationProcessor("builtin." + stage.name().toLowerCase(java.util.Locale.ROOT), "1", installed.transforms,
                        (scope, group, fallback) -> profile, units, mapper, () -> flows);
                payload = processor.execute(context(stage, payload)).safePayload();
                assertThat(mapper.valueToTree(payload).path("_fileParseFlowProofs")).hasSize(1);
            }
            assertThat(seen).containsExactly(0, 2, 4);
            assertThat(begun).containsExactly(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE);
            var result = mapper.valueToTree(payload);
            assertThat(result.at("/normalizedCandidateGroups/0/candidate/items/0").asString()).isEqualTo("one");
            assertThat(result.at("/normalizedCandidateGroups/0/candidate/items/1").asString()).isEqualTo("two");
            assertThat(result.path("_fileParseTransformExecutions")).hasSize(5);
        }
    }

    @Test void flowCleanNativeMapFlowAggregateRetainsExactlyTheIndependentlyRebuiltFrame() {
        mixedNativeAndFlowFrames(true);
    }

    @Test void nativeCleanFlowMapRetainsExactlyTheIndependentlyRebuiltFrame() {
        mixedNativeAndFlowFrames(false);
    }

    private void mixedNativeAndFlowFrames(boolean flowClean) {
        setup();
        try (var installed = new io.saasforge.fileparsing.support.FileParsePureFlowFixtures()) {
            var cleanParams = Map.<String, Object>of("rules", Map.of("version", "1", "trim", true));
            var mapParams = Map.<String, Object>of("rules", Map.of("version", "1", "fields", List.of(
                    Map.of("source", "/name", "target", "/name", "type", "string"))));
            var aggregateParams = Map.<String, Object>of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"));
            var nativeClean = installed.transforms.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "builtin.clean", "1", "local-only-v1", 1, false, cleanParams));
            var nativeMap = installed.transforms.freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP, "builtin.map", "1", "local-only-v1", 1, false, mapParams));
            var clean = flowClean ? installed.stage(FileParseStageCode.CLEAN, cleanParams, 11L, "root") : nativeClean;
            var map = flowClean ? nativeMap : installed.stage(FileParseStageCode.MAP, mapParams, 11L, "root");
            var aggregate = installed.stage(FileParseStageCode.AGGREGATE, aggregateParams, 11L, "root");
            when(profile.appId()).thenReturn(11L); when(profile.businessHandlerCode()).thenReturn("business");
            when(profile.stageConfig()).thenReturn(List.of(clean, map, aggregate));
            var plan = new FileParseUnitPlan("p1", 21L, List.of(101L), 31L, "business", "ocr", "1", Map.of(), "input", null, FileParseUnitKind.ROOT, null);
            var raw = mapper.valueToTree(Map.of("extractedCandidate", Map.of("name", " one ")));
            var unit = new FileParseUnitSnapshot(101L, new FileParseExecutionScope(7L, 11L, 9L), plan,
                    FileParseUnitSnapshot.State.SUCCEEDED, 1, 0, null, raw,
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(raw), List.of(), null, false);
            when(units.findByRequest(any())).thenReturn(List.of(unit));
            var artifacts = mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
            var artifact = new io.saasforge.fileparsing.core.workspace.FileParseArtifact(101L, 7L, 11L, 9L, null, null,
                    io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.INPUT, "source", "image/png", 8, "a".repeat(64),
                    0, null, 2, 2, true, false, Map.of(), "SYSTEM", null, "test:source", java.time.Instant.parse("2026-01-01T00:00:00Z"));
            when(artifacts.findById(7L, 11L, 9L, 101L)).thenReturn(java.util.Optional.of(artifact));
            var frames = new io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames(mapper, artifacts);
            var actualFrames = new java.util.EnumMap<FileParseStageCode, tools.jackson.databind.JsonNode>(FileParseStageCode.class);
            var outputs = new java.util.EnumMap<FileParseStageCode, io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output>(FileParseStageCode.class);
            io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort flows = (context, input) -> {
                var frame = frames.build(unit.scope(), input);
                actualFrames.put(context.stageCode(), frame.deepCopy());
                var params = context.stageCode() == FileParseStageCode.CLEAN ? cleanParams : context.stageCode() == FileParseStageCode.MAP ? mapParams : aggregateParams;
                var tool = installed.tools.require("projection." + context.stageCode().name().toLowerCase(java.util.Locale.ROOT), "1");
                var result = tool.execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection", frame), params, List.of()),
                        new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
                var output = new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"), mapper.createObjectNode().put("fixtureOnly", true));
                outputs.put(context.stageCode(), output); return output;
            };
            Map<String,Object> payload = Map.of("extractedUnitCandidates", List.of(Map.of("unitCode", "p1", "groupId", "21", "candidate", raw.path("extractedCandidate"))));
            for (var stage : List.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE)) {
                var processor = new FileParseTransformationProcessor("builtin." + stage.name().toLowerCase(java.util.Locale.ROOT), "1", installed.transforms,
                        (scope, group, fallback) -> profile, units, mapper, () -> flows);
                payload = processor.execute(context(stage, payload)).safePayload();
            }
            var replay = new io.saasforge.fileparsing.core.quality.PostQualityProjection(mapper, installed.transforms);
            var observed = new java.util.EnumMap<FileParseStageCode, tools.jackson.databind.JsonNode>(FileParseStageCode.class);
            var result = replay.projectInitial(profile, Map.of(21L, profile), Map.of("p1", unit), input -> {
                var expected = frames.build(unit.scope(), input); var actual = actualFrames.get(input.stage().stageCode());
                observed.put(input.stage().stageCode(), expected);
                assertThat(actual).as("durable versus independently rebuilt %s frame", input.stage().stageCode()).isEqualTo(expected);
                return outputs.get(input.stage().stageCode());
            }, (input, view) -> { throw new AssertionError("no NORMALIZE stage"); });
            assertThat(result.candidates().get(21L)).isEqualTo(mapper.valueToTree(payload).at("/normalizedCandidateGroups/0/candidate"));
            var retained = observed.get(flowClean ? FileParseStageCode.AGGREGATE : FileParseStageCode.MAP);
            assertThat(retained.path("transformations")).isNotEmpty();
            var altered = retained.deepCopy(); ((tools.jackson.databind.node.ObjectNode) altered.at("/transformations/0")).put("targetView", "tampered");
            assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(altered))
                    .isNotEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(retained));
        }
    }

    @Test void stagePayloadCannotReassignAFrozenUnitToAnotherGroup() {
        setup();
        var input = Map.<String, Object>of("extractedUnitCandidates", List.of(
                Map.of("unitCode", "p1", "groupId", "99", "candidate", Map.of("name", "one", "value", "1"))));
        assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, input)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unit");
    }

    @Test void standaloneGroupsUseTheSameRulesWithoutAnExecutionUnitPlan() {
        setup();
        when(units.findByRequest(any())).thenReturn(List.of());
        Map<String, Object> input = Map.of("extractedCandidateGroups", List.of(
                Map.of("groupId", "21", "candidate", Map.of("name", " one ", "value", "1.25"))));
        var cleaned = processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN, input));
        var mapped = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, cleaned.safePayload()));
        var aggregated = processor(FileParseStageCode.AGGREGATE).execute(context(FileParseStageCode.AGGREGATE, mapped.safePayload()));
        var json = mapper.valueToTree(aggregated.safePayload());
        assertThat(json.at("/normalizedCandidateGroups/0/candidate/items/0/name").asText()).isEqualTo("one");
        assertThat(json.at("/normalizedCandidateGroups/0/candidate/items/0/amount").decimalValue()).isEqualByComparingTo("125");
    }

    @Test void routedExtractionRestoresPersistedUnitIssuesForStageAndResultCounts() {
        setup();
        var execution = mock(FileParseUnitExecutionService.class);
        var base = snapshot("p1", 101L);
        var payload = (tools.jackson.databind.node.ObjectNode) base.result();
        payload.putArray("_fileParseUnitIssues").add(mapper.valueToTree(new io.saasforge.fileparsing.core.workspace.FileParseIssue(
                99L, 7L, 11L, 9L, 41L, 21L, null, 101L, "OCR_WARNING",
                io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity.WARNING, false, false, "check source", null,
                "SYSTEM", null, "file-parse-request:9", java.time.Instant.parse("2026-10-23T00:00:00Z"))));
        var withIssue = new FileParseUnitSnapshot(base.unitId(), base.scope(), base.plan(), base.state(), base.generation(), base.attempt(),
                null, payload, io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(payload), List.of(), null, false);
        when(execution.execute(any(), any())).thenReturn(new io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete(List.of(withIssue)));
        var result = new DocumentRoutedExtractProcessor(execution, units, mapper).execute(context(FileParseStageCode.EXTRACT, Map.of()));
        assertThat(result.issues()).extracting(io.saasforge.fileparsing.core.workspace.FileParseIssue::issueId).containsExactly(99L);
    }

    @Test void executedStageRequiresItsActualPublishedRootConfiguration() {
        setup();
        when(profile.stageConfig()).thenReturn(List.of());
        assertThatThrownBy(() -> processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, Map.of(
                "extractedUnitCandidates", List.of(Map.of("unitCode", "p1", "groupId", "21", "candidate", Map.of("value", "1.25")),
                        Map.of("unitCode", "p2", "groupId", "21", "candidate", Map.of("value", "2.50")))))))
                .hasMessage("transform stage missing from published profile");
    }

    @Test void ordinaryMapUsesTheRegisteredTargetOverrideAndMatchesProjectionEvidence() {
        setup();
        when(profile.appId()).thenReturn(11L);
        when(profile.businessHandlerCode()).thenReturn("handler");
        when(profile.stageConfig()).thenReturn(List.of(FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.MAP, "builtin.map", "1", "local-only-v1", 1, false, Map.of()))));
        var transforms = new FileParseProjectionTransformRegistry(List.of(
                new io.saasforge.fileparsing.core.transform.CustomMoneyTransform(),
                new io.saasforge.fileparsing.core.transform.BuiltinFileParseProjectionTransform(FileParseStageCode.MAP, mapper)), mapper);
        var target = mock(FileParseProfileVersion.class);
        when(target.appId()).thenReturn(11L); when(target.profileVersionId()).thenReturn(31L); when(target.businessHandlerCode()).thenReturn("handler");
        when(target.stageConfig()).thenReturn(List.of(transforms.freeze(new FileParseProfileDefinition.StageDefinition(
                FileParseStageCode.MAP, "custom.money", "1", "local-only-v1", 1, false, Map.of()))));
        var base = snapshot("p1", 101L);
        var raw = mapper.readTree("{\"extractedCandidate\":{\"raw\":\"12.50\"}}");
        var plan = new FileParseUnitPlan("p1", 21L, List.of(101L), 31L, "handler", "ocr", "1", Map.of(), "input", null, FileParseUnitKind.ROOT, null);
        var unit = new FileParseUnitSnapshot(base.unitId(), base.scope(), plan, base.state(), base.generation(), base.attempt(), null,
                raw, io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(raw), List.of(), null, false);
        when(units.findByRequest(any())).thenReturn(List.of(unit));
        var processor = new FileParseTransformationProcessor("builtin.map", "1", transforms,
                (scope, group, fallback) -> group == null ? profile : target, units, mapper);
        var actual = processor.execute(context(FileParseStageCode.MAP, Map.of("extractedUnitCandidates", List.of(
                Map.of("groupId", "21", "unitCode", "p1", "candidate", raw.path("extractedCandidate"))))));
        var saved = mapper.valueToTree(actual.safePayload());
        assertThat(saved.at("/mappedUnitCandidates/0/candidate/amount").decimalValue()).isEqualByComparingTo("12.50");
        var replay = new io.saasforge.fileparsing.core.quality.PostQualityProjection(mapper, transforms)
                .project(profile, Map.of(21L, target), Map.of("p1", unit));
        assertThat(saved.path("_fileParseTransformExecutions")).isEqualTo(mapper.valueToTree(replay.executions()));
        assertThat(saved.path("transformationTraces").get(0).path("sourceRefs")).containsExactly(mapper.valueToTree("artifact:101"));
    }

    @Test void deepCandidatesSurviveTwoOrdinaryStagesAndDurableFactRestoration() {
        setup();
        when(units.findByRequest(any())).thenReturn(List.of());
        when(profile.stageConfig()).thenReturn(List.of(
                stage(FileParseStageCode.CLEAN, "{\"version\":\"1\"}"), stage(FileParseStageCode.MAP, "{\"version\":\"1\"}")));
        for (int depth : List.of(30, 64)) {
            var candidate = deepCandidate(depth);
            var first = processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN,
                    Map.of("extractedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", candidate)))));
            var codec = new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(mapper);
            var stored = new io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService(
                    mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class), codec, mapper)
                    .snapshot(7L, 11L, 9L, 41L, 30L, FileParseStageCode.CLEAN, 1, 1, first.safePayload());
            Map<String, Object> restored = mapper.convertValue(codec.decode(stored.payload()).path("payload"), new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
            var second = processor(FileParseStageCode.MAP).execute(context(FileParseStageCode.MAP, restored));
            var result = mapper.valueToTree(second.safePayload());
            assertThat(result.at("/normalizedCandidateGroups/0/candidate")).isEqualTo(candidate);
            assertThat(result.path("_fileParseTransformExecutions")).hasSize(2);
            assertThat(result.path("_fileParseTransformExecutions").get(0))
                    .isEqualTo(mapper.valueToTree(first.safePayload().get("_fileParseTransformExecutions")).get(0));
        }
        assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN,
                Map.of("extractedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", deepCandidate(65)))))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void duplicatedCandidateAndExecutionFactStillShareTheTwentyMiBStageBudget() {
        setup(); when(units.findByRequest(any())).thenReturn(List.of());
        when(profile.stageConfig()).thenReturn(List.of(stage(FileParseStageCode.CLEAN, "{\"version\":\"1\"}")));
        var candidate = mapper.createObjectNode().put("raw", "x".repeat(11 * 1024 * 1024));
        assertThatThrownBy(() -> processor(FileParseStageCode.CLEAN).execute(context(FileParseStageCode.CLEAN,
                Map.of("extractedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", candidate))))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("budget");
    }

    private tools.jackson.databind.JsonNode deepCandidate(int depth) {
        tools.jackson.databind.JsonNode value = mapper.valueToTree("leaf");
        for (int index = 0; index < depth; index++) value = mapper.createObjectNode().set("child", value);
        return value;
    }

    private void setup() {
        when(profile.profileVersionId()).thenReturn(31L);
        when(profile.stageConfig()).thenReturn(List.of(
                stage(FileParseStageCode.CLEAN, "{\"version\":\"1\",\"trim\":true}"),
                stage(FileParseStageCode.MAP, """
                        {"version":"1","fields":[
                        {"source":"/name","target":"/name","type":"string"},
                        {"source":"/value","target":"/amount","type":"decimal","factor":"100"}]}
                        """),
                stage(FileParseStageCode.AGGREGATE, "{\"version\":\"1\",\"arrayPolicy\":\"APPEND\",\"collectAt\":\"/items\"}")));
        when(units.findByRequest(any())).thenReturn(List.of(snapshot("p1", 101L), snapshot("p2", 102L)));
    }
    private FileParseProfileDefinition.StageDefinition stage(FileParseStageCode stage, String rules) {
        return FileParseProjectionTransformRegistry.builtins(mapper).freeze(new FileParseProfileDefinition.StageDefinition(stage, "builtin." + stage.name().toLowerCase(), "1", "local-only-v1",
                1, false, Map.of("rules", mapper.readTree(rules))));
    }
    private FileParseTransformationProcessor processor(FileParseStageCode stage) {
        return new FileParseTransformationProcessor(stage, new FileParseTransformEngine(mapper),
                (scope, group, fallback) -> profile, units, mapper);
    }
    private FileParseProcessorContext context(FileParseStageCode stage, Map<String, Object> input) {
        var request = mock(FileParseRequestSnapshot.class); when(request.profileVersionId()).thenReturn(30L);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
        var group = mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);
        when(group.groupId()).thenReturn(21L); when(workspace.groups()).thenReturn(List.of(group));
        return new FileParseProcessorContext(7L, 11L, 9L, stage, input, Map.of(), workspace, null, 41L);
    }
    private FileParseUnitSnapshot snapshot(String code, Long artifact) { return snapshot(code, artifact, 100); }
    private FileParseUnitSnapshot snapshot(String code, Long artifact, int quality) {
        var plan = new FileParseUnitPlan(code, 21L, List.of(artifact), 31L, "business", "ocr", "1", Map.of(), "digest-" + code, null, FileParseUnitKind.ROOT, null);
        var result = mapper.valueToTree(Map.of("qualityScore", quality, "extractedCandidateGroups", List.of(
                Map.of("groupId", "21", "candidate", Map.of("page", code)))));
        return new FileParseUnitSnapshot(artifact, new FileParseExecutionScope(7L, 11L, 9L), plan,
                FileParseUnitSnapshot.State.SUCCEEDED, 1, 0, null, result,
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(result), List.of(), null, false);
    }
}
