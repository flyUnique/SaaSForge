package io.saasforge.fileparsing.application.quality;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowUnitProofTest {
    @Test void flowExtractionAlwaysRequiresIndependentUnitSourceProofEvenWithoutPostQualityRepair() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var collect = new CollectPagesTool(); var registry = new FileParseToolRegistry(List.of(collect));
            var input = new FileParseFlowPortSchema(collect.descriptor().inputSchema());
            var output = new FileParseFlowPortSchema(collect.descriptor().outputSchema());
            var contract = new FileParseFlowStageSchema("test.extract", "1", "a".repeat(64), FileParseStageCode.EXTRACT, input, output);
            var admission = new FileParseFlowPublicationAdmission(new FileParseFlowCompiler(registry, runtime.expressions), ignored -> contract,
                    (stage, target, plan) -> { }, new ExpressionImplementationManifest(Map.of("test-stage", "sha256:" + "a".repeat(64)), Map.of(), Map.of()));
            var definition = FileParseFlowDefinition.parse(f.mapper.readTree("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"collect",
                     "tool":{"code":"candidate.collect-pages","version":"1"},
                     "inputs":{"pages":{"type":"REFERENCE","from":"STAGE_INPUT","pointer":"/pages"}},
                     "parameters":{},"retry":{"maxAttempts":1}}}
                    """));
            var binding = admission.freeze(new FileParseFlowCompileRequest(definition, FileParseStageCode.EXTRACT, input, ExpressionScopeKey.app(1L),
                    "profile", 1, FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.PUBLISH));
            var stage = new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT, "flow.extract", "1", "local-only-v1", 1, false,
                    Map.of("flow", definition.toJson()), null, binding);
            var profile = f.profile(List.of(stage));
            assertThat(FileParseStrategyProofVerifier.required(profile, f.mapper)).isTrue();
            var owner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 1L), 9L, 71L, 71L,
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT, null, null, FileParseStageCode.EXTRACT);
            var collected = f.mapper.valueToTree(Map.of("extractedCandidate", f.candidate, "sourceArtifactIds", List.of("101")));
            var page = Map.of("itemKey", "image-1", "order", 0, "pageIndex", 0, "source", Map.of("artifactId", "101", "checksumSha256", "a".repeat(64)),
                    "target", Map.of("groupId", "21", "profileVersionId", "31", "rootCode", "p1"), "nativeTextLength", 0);
            var projected = Map.of("page", page, "candidate", f.candidate, "raw", Map.of("artifactId", "201", "checksumSha256", "b".repeat(64)),
                    "extracted", Map.of("artifactId", "301", "checksumSha256", "c".repeat(64)), "projectionDigest", "d".repeat(64), "fieldEvidence", List.of());
            var runInput = f.mapper.valueToTree(Map.of("pages", Map.of("collectionDigest", "e".repeat(64), "items", List.of(
                    Map.of("itemKey", "image-1", "order", 0, "outcome", "SUCCEEDED", "value", projected)))));
            input.validateValue(runInput);
            var inputDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(runInput);
            var outputDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(collected);
            var proof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, owner, 501L, binding.plan().digest(), inputDigest, outputDigest,
                    List.of(new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof.NodeFact(601L, 701L, inputDigest, outputDigest,
                            FileParseFlowCompiler.descriptorDigest(collect.descriptor()), null)), List.of(), List.of());
            var payload = (tools.jackson.databind.node.ObjectNode) collected.deepCopy();
            payload.set(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF, f.mapper.valueToTree(proof));
            var plan = new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("p1", 21L, List.of(101L), 31L, "handler", "flow.extract", "1",
                    stage.safeParameters(), "a".repeat(64), null, io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT, null);
            var unit = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(71L, f.scope, plan,
                    io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED, 2, 1, null, payload,
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(payload), List.of(201L, 301L), null, false);
            // The delegate is a controlled proof boundary; owning native SQL verification has separate registered integration coverage.
            var full = mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class);
            when(full.verify(owner, proof)).thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof, binding.plan(),
                    new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(collected, List.of(201L, 301L), List.of(), null), runInput));
            var flows = new FileParseFlowUnitProofVerifier(admission, full, registry, f.mapper);
            flows.verifyRoot(f.scope, unit, profile, 3);
            var executionUnavailable=org.mockito.Mockito.spy(admission);
            org.mockito.Mockito.doThrow(new IllegalStateException("CURRENT_FLOW_EXECUTION_UNAVAILABLE")).when(executionUnavailable).verifyStage(profile,stage);
            var historical=new FileParseFlowUnitProofVerifier(executionUnavailable,full,registry,f.mapper);
            historical.verifyRoot(f.scope,unit,profile,3);
            org.mockito.Mockito.verify(executionUnavailable,org.mockito.Mockito.never()).verifyStage(profile,stage);
            var alteredDefinition=definition.toJson();((tools.jackson.databind.node.ObjectNode)alteredDefinition.path("body")).put("id","changed");
            var alteredStage=new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,"flow.extract","1","local-only-v1",1,false,Map.of("flow",alteredDefinition),null,binding);
            var alteredProfile=mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            when(alteredProfile.status()).thenReturn(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.RETIRED);when(alteredProfile.stageConfig()).thenReturn(List.of(alteredStage));
            assertThatThrownBy(()->admission.retainedStagePlan(alteredProfile,alteredStage)).hasMessage("FLOW_RETAINED_DEFINITION_DRIFT");
            var changed = payload.deepCopy(); ((tools.jackson.databind.node.ObjectNode) changed.path("extractedCandidate")).put("amount", 99);
            var replaced = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(71L, f.scope, plan, unit.state(), 2, 1, null, changed,
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(changed), unit.createdArtifactIds(), null, false);
            assertThatThrownBy(() -> flows.verifyRoot(f.scope, replaced, profile, 3)).isInstanceOf(IllegalArgumentException.class);
            when(f.units.findByRequest(f.scope)).thenReturn(List.of(unit));
            var strategy = new FileParseStrategyProofVerifier(() -> f.units, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class),
                    f.mapper, null, flows);
            strategy.verifyGroup(f.scope, 21L, profile, 3);
            assertThatThrownBy(() -> new FileParseStrategyProofVerifier(() -> f.units,
                    () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class), f.mapper).verifyGroup(f.scope, 21L, profile, 3))
                    .isInstanceOf(IllegalStateException.class);
            Map<String, Object> policy = Map.of("repair", Map.of("rounds", List.of(Map.of("code", "r1", "processorCode", "flow.extract", "processorVersion", "1",
                    "parameters", stage.safeParameters(), "frozenFlow", f.mapper.valueToTree(binding)))));
            var repairStage = FileParseQualityProofVerifierTest.Fixture.stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", policy);
            var stages = new java.util.ArrayList<>(f.target.stageConfig()); stages.set(stages.size() - 1, repairStage);
            f.target = f.profile(stages);
            var round = io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(repairStage).getFirst();
            var repairPlan = io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(f.root, round, f.mapper);
            var repairOwner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner(owner.scope(), 9L, 72L, 71L,
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.REPAIR, "r1",
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(f.mapper.valueToTree(repairPlan.repairSource())), FileParseStageCode.BUSINESS_MATCH);
            var repairedValue = f.mapper.valueToTree(Map.of("extractedCandidate", Map.of("amount", 12), "sourceArtifactIds", List.of("101")));
            var repairedDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(repairedValue);
            var repairProof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, repairOwner, 502L, binding.plan().digest(), inputDigest, repairedDigest,
                    List.of(new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof.NodeFact(602L, 702L, inputDigest, repairedDigest,
                            FileParseFlowCompiler.descriptorDigest(collect.descriptor()), null)), List.of(), List.of());
            when(full.verify(repairOwner, repairProof)).thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(repairProof, binding.plan(),
                    new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(repairedValue, List.of(201L, 301L), List.of(), null), runInput));
            var repairedPayload = (tools.jackson.databind.node.ObjectNode) repairedValue.deepCopy();
            repairedPayload.set(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF, f.mapper.valueToTree(repairProof));
            var repair = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(72L, f.scope, repairPlan, unit.state(), 3, 1, null, repairedPayload,
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(repairedPayload), unit.createdArtifactIds(), null, false, 1, null);
            var before = f.root.result(); flows.verifyRepair(f.scope, f.root, repair, f.target, round, 7);
            org.mockito.Mockito.doThrow(new IllegalStateException("CURRENT_FLOW_EXECUTION_UNAVAILABLE")).when(executionUnavailable).verifyRepair(f.target,round);
            historical.verifyRepair(f.scope,f.root,repair,f.target,round,7);
            org.mockito.Mockito.verify(executionUnavailable,org.mockito.Mockito.never()).verifyRepair(f.target,round);
            when(f.units.findByRequest(f.scope)).thenReturn(List.of(f.root)); when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(repair));
            when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target); when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
            ((tools.jackson.databind.node.ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", repairedValue.path("extractedCandidate"));
            ((tools.jackson.databind.node.ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0")).put("candidateDigest",
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(repairedValue.path("extractedCandidate")));
            ((tools.jackson.databind.node.ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0/selected/0"))
                    .put("unitCode", repairPlan.unitCode()).put("resultDigest", repair.resultDigest()); f.persist();
            var gate = new FileParseQualityProofVerifier(() -> f.receipts, () -> f.units, f.profiles, f.mapper, strategy);
            gate.verifyForAdoption(f.scope, f.request, 21L, f.target);
            assertThat(f.root.result()).isEqualTo(before);
            var noProof = repairedPayload.deepCopy(); noProof.remove(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF);
            var unproved = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(72L, f.scope, repairPlan, repair.state(), 3, 1, null, noProof,
                    io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(noProof), repair.createdArtifactIds(), null, false, 1, null);
            when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(unproved));
            ((tools.jackson.databind.node.ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0/selected/0")).put("resultDigest", unproved.resultDigest()); f.persist();
            assertThatThrownBy(() -> gate.verifyForAdoption(f.scope, f.request, 21L, f.target)).isInstanceOf(IllegalStateException.class);
        }
    }
}
