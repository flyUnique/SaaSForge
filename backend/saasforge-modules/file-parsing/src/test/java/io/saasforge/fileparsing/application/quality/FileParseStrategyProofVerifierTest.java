package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.quality.QualityStrategyFixture;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.fileparsing.core.quality.QualityStrategyFixture.result;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseStrategyProofVerifierTest {
    @Test
    void validSourceProofCannotAuthorizeAnUnrelatedMachineCandidateWithoutRepair() {
        var f = new Fixture();
        assertThatThrownBy(() -> f.guard().verifyForBuild(f.context, 21L, f.f.mapper.valueToTree(Map.of("forged", true)), f.profile()))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> f.guard().verifyForBuild(f.context, 21L, f.root.result().path("extractedCandidate"), f.profile()))
                .doesNotThrowAnyException();
    }

    @Test
    void buildBindingUsesLegitimateCleanMapAndAggregateInsteadOfRawCandidateEquality() {
        var f = new Fixture();
        var raw = f.profile();
        var stages = new java.util.ArrayList<>(raw.stageConfig());
        stages.add(FileParseProjectionTransformRegistry.builtins(f.f.mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN, "builtin.clean", "1", "local", 1, false, Map.of())));
        stages.add(FileParseProjectionTransformRegistry.builtins(f.f.mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.MAP, "builtin.map", "1", "local", 1, false,
                Map.of("rules", Map.of("version", "1", "fields", List.of(Map.of("source", "/fields/value", "target", "/mapped", "type", "string")))))));
        stages.add(FileParseProjectionTransformRegistry.builtins(f.f.mapper).freeze(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", "local", 1, false,
                Map.of("rules", Map.of("version", "1", "collectAt", "/items", "arrayPolicy", "APPEND")))));
        var transformed = new FileParseProfileVersion(raw.profileVersionId(), raw.profileId(), raw.appId(), raw.profileCode(), raw.versionNo(),
                raw.businessHandlerCode(), raw.status(), raw.inputPolicy(), stages, raw.outputSchema(), raw.qualityPolicy(), raw.reviewPolicy(), raw.retentionPolicy(), raw.contentHash());
        var correct = f.f.mapper.valueToTree(Map.of("items", List.of(Map.of("mapped", "OK"))));
        assertThatCode(() -> f.guard(transformed).verifyForBuild(f.context, 21L, correct, transformed)).doesNotThrowAnyException();
        assertThatThrownBy(() -> f.guard(transformed).verifyForBuild(f.context, 21L, f.root.result().path("extractedCandidate"), transformed))
                .isInstanceOf(IllegalStateException.class);
    }
    @Test
    void equivalentDecimalRepresentationsFromPublishedProfileAndJsonbKeepTheSameBinding() {
        var f = new Fixture();
        var node = (ObjectNode) f.f.mapper.valueToTree(f.parameters);
        ((ObjectNode) node.at("/strategies/0/parameters")).put("ratio", new java.math.BigDecimal("0.29"));
        Map<String, Object> parameters = f.f.mapper.readerFor(new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })
                .with(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(node);
        var target = f.profile(parameters);
        assertThatCode(() -> f.guard(target).verifyForAdoption(f.scope, f.context.requireWorkspace().request(), 21L, target)).doesNotThrowAnyException();
    }
    @Test
    void rejectsMissingTruncatedSkippedForeignAndForgedProofsEvenWhenRootDigestIsRecomputed() {
        for (var condition : List.of("missing", "truncated", "skipped", "digest", "scope", "unit", "candidate", "extra")) {
            var f = new Fixture();
            ObjectNode changed = (ObjectNode) f.root.result();
            var proof = (ObjectNode) changed.path(FileParseStrategyProofVerifier.PROOF_KEY);
            switch (condition) {
                case "missing" -> changed.remove(FileParseStrategyProofVerifier.PROOF_KEY);
                case "truncated" -> ((tools.jackson.databind.node.ArrayNode) proof.path("attempts")).remove(1);
                case "skipped" -> ((tools.jackson.databind.node.ArrayNode) proof.path("attempts")).remove(0);
                case "digest" -> ((ObjectNode) proof.at("/attempts/0")).put("digest", "c".repeat(64));
                case "scope" -> ((ObjectNode) proof.path("scope")).put("sourceAppId", "12");
                case "unit" -> ((ObjectNode) proof.at("/attempts/1")).put("unitId", "999");
                case "candidate" -> ((ObjectNode) changed.at("/extractedCandidate/fields")).put("value", "FORGED");
                case "extra" -> proof.put("incomingAuthority", true);
                default -> throw new AssertionError(condition);
            }
            var forged = f.rewrite(changed);
            assertThatThrownBy(() -> f.f.proofs.verifyRoot(forged)).as(condition).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void missingOrReclassifiedRawMetadataInvalidatesTheRecordedFailure() {
        for (var condition : List.of("missing", "role")) {
            var f = new Fixture();
            f.f.artifacts.removeIf(a -> a.artifactId().equals(801L));
            if (condition.equals("role")) f.f.artifact(801L, 11L, FileParseArtifactRole.EVIDENCE);
            assertThatThrownBy(() -> f.f.proofs.verifyRoot(f.root)).as(condition).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void verifiesStrategyAtBuildAndAdoptionWithoutAnyPostQualityRepairConfiguration() {
        var f = new Fixture();
        var guard = f.guard();
        assertThatCode(() -> guard.verifyForAdoption(f.scope, f.context.requireWorkspace().request(), 21L, f.profile())).doesNotThrowAnyException();
        var changed = (ObjectNode) f.root.result();
        changed.remove(FileParseStrategyProofVerifier.PROOF_KEY);
        f.rewrite(changed);
        assertThatThrownBy(() -> guard.verifyForAdoption(f.scope, f.context.requireWorkspace().request(), 21L, f.profile()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> guard.verifyForBuild(f.context, 21L, f.f.mapper.valueToTree(Map.of("humanEdit", true)), f.profile()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void publishedStrategyBindingCannotBeReplacedByAPlanThatRemovedItsPolicy() {
        var f = new Fixture();
        var root = f.root;
        var plan = root.plan();
        var changed = new LinkedHashMap<>(plan.parameters());
        var strategies = f.f.mapper.convertValue(changed.get("strategies"), new tools.jackson.core.type.TypeReference<List<Map<String, Object>>>() { });
        strategies.getFirst().remove("onContentFailure");
        changed.put("strategies", strategies);
        var forgedPlan = new io.saasforge.fileparsing.core.flow.FileParseUnitPlan(plan.unitCode(), plan.groupId(), plan.artifactIds(),
                plan.profileVersionId(), plan.businessHandlerCode(), plan.processorCode(), plan.processorVersion(), changed, plan.inputDigest(),
                plan.parentUnitCode(), plan.kind(), plan.repairSource());
        f.f.units.values.put(f.scope + ":root-1", new FileParseUnitSnapshot(root.unitId(), root.scope(), forgedPlan, root.state(),
                root.generation(), root.attempt(), null, root.result(), root.resultDigest(), root.createdArtifactIds(), null, false));
        assertThatThrownBy(() -> f.guard().verifyForAdoption(f.scope, f.context.requireWorkspace().request(), 21L, f.profile()))
                .isInstanceOf(IllegalStateException.class);
    }

    private static final class Fixture {
        final QualityStrategyFixture f = new QualityStrategyFixture();
        final FileParseExecutionScope scope = new FileParseExecutionScope(7L, 11L, 9L);
        final io.saasforge.fileparsing.core.stage.FileParseProcessorContext context;
        final Map<String, Object> parameters;
        FileParseUnitSnapshot root;
        Fixture() {
            f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
                f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW);
                throw new FileParseContentFailureException("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING",
                        List.of(new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/value")),
                        List.of(101L), List.of(801L));
            });
            f.delegate("second", ignored -> { f.artifact(802L, 11L, FileParseArtifactRole.EXTRACTED_JSON); return result("OK", 802L); });
            var first = new LinkedHashMap<>(QualityStrategyFixture.strategy("first", "first", Map.of("minimumFieldCount", 1)));
            first.put("parameters", Map.of("ratio", .29));
            first.put("onContentFailure", List.of("FIELD_MISSING"));
            parameters = Map.of("strategies", List.of(first, QualityStrategyFixture.strategy("second", "second", Map.of("minimumFieldCount", 1))));
            context = f.context(11L, f.mapper.convertValue(parameters.get("strategies"), new tools.jackson.core.type.TypeReference<List<Map<String, Object>>>() { }));
            when(context.requireWorkspace().request().profileVersionId()).thenReturn(31L);
            when(context.requireWorkspace().request().profileCode()).thenReturn("profile");
            when(context.requireWorkspace().request().businessHandlerCode()).thenReturn("handler");
            root = f.finish(f.strategy.execute(context));
        }
        FileParseUnitSnapshot rewrite(JsonNode result) {
            root = new FileParseUnitSnapshot(root.unitId(), root.scope(), root.plan(), root.state(), root.generation(), root.attempt(),
                    null, result, CanonicalJson.sha256Hex(result), root.createdArtifactIds(), null, false);
            f.units.values.put(scope + ":root-1", root);
            return root;
        }
        FileParseProfileVersion profile() {
            return profile(parameters);
        }
        FileParseProfileVersion profile(Map<String, Object> configured) {
            return new FileParseProfileVersion(31L, 30L, 11L, "profile", 1, "handler", FileParseProfileVersion.Status.PUBLISHED,
                    new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                    List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT, "document.strategy-extract", "1", "local", 100, false, configured)),
                    f.mapper.createObjectNode(), new FileParseProfileDefinition.QualityPolicy(0),
                    new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7), "a".repeat(64));
        }
        FileParseQualityProofVerifier guard() {
            return guard(profile());
        }
        FileParseQualityProofVerifier guard(FileParseProfileVersion target) {
            var profiles = mock(FileParseDocumentProfilePort.class);
            when(profiles.resolve(scope, null, 31L)).thenReturn(target);
            when(profiles.resolve(scope, 21L, 31L)).thenReturn(target);
            var receipts = mock(FileParseStageReceiptRepository.class);
            var pure = target.stageConfig().stream().filter(stage -> !stage.skipped()
                    && FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()))
                    .sorted(java.util.Comparator.comparingInt(stage -> stage.stageCode().ordinal())).toList();
            if (!pure.isEmpty()) {
                Map<String, Object> payload = Map.of("extractedUnitCandidates", List.of(Map.of("unitCode", root.plan().unitCode(),
                        "groupId", root.plan().groupId().toString(), "candidate", root.result().path("extractedCandidate"))));
                for (var stage : pure) {
                    var processor = new io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor(stage.stageCode(),
                            new io.saasforge.fileparsing.core.transform.FileParseTransformEngine(f.mapper),
                            (requestedScope, group, version) -> {
                                if (!scope.equals(requestedScope) || !Long.valueOf(31L).equals(version)) throw new IllegalArgumentException("fixture scope mismatch");
                                return target;
                            }, f.units, f.mapper);
                    payload = processor.execute(new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(scope.tenantId(),
                            scope.sourceAppId(), scope.requestId(), stage.stageCode(), payload, stage.safeParameters(),
                            context.workspace(), context.workspaceWriter(), 41L)).safePayload();
                }
                var last = pure.getLast();
                var output = new io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService(receipts,
                        new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(f.mapper), f.mapper).snapshot(
                        scope.tenantId(), scope.sourceAppId(), scope.requestId(), 41L, 31L, last.stageCode(), root.generation(), 1, payload);
                var now = java.time.Instant.parse("2026-10-27T00:00:00Z");
                var receipt = new io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot(41L, scope.tenantId(), scope.sourceAppId(),
                        scope.requestId(), 101L, last.stageCode(), 1, last.processorCode(), last.processorVersion(), 1, 1, "transform",
                        io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS, null,
                        io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED, "input", output.payloadDigest(),
                        Map.of(), Map.of(), Map.of(), null, false, null, now, now, now, 1, root.generation(),
                        output.payload(), output.payloadDigest(), output.schemaVersion(), output.safeContext(), null);
                when(receipts.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId())).thenReturn(List.of(receipt));
            }
            return new FileParseQualityProofVerifier(receipts, f.units, profiles, f.mapper, f.proofs);
        }
    }
}
