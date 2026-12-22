package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseQualityProofVerifierTest {
    @Test void fractionalParametersRetainCanonicalIdentityAcrossJsonbNumericTypes() throws Exception {
        var f = new Fixture();
        var stages = new java.util.ArrayList<>(f.target.stageConfig());
        stages.removeIf(stage -> stage.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        stages.add(Fixture.stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(
                Map.of("code", "r1", "processorCode", "document.ocr-extract", "processorVersion", "1",
                        "parameters", Map.of("providerCode", "fixture", "threshold", 0.5d)))))));
        f.target = f.profile(stages);
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        var child = f.selectRepair(6);
        var before = child.plan();
        var plan = new FileParseUnitPlan(before.unitCode(), before.groupId(), before.artifactIds(), before.profileVersionId(),
                before.businessHandlerCode(), before.processorCode(), before.processorVersion(),
                Map.of("providerCode", "fixture", "threshold", new java.math.BigDecimal("0.50")), before.inputDigest(),
                before.parentUnitCode(), before.kind(), before.repairSource());
        var stored = f.unit(plan, child.scope(), child.result(), child.resultDigest(), child.generation(), child.parentAttempt());
        when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(stored));
        assertThatCode(() -> f.build(f.candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void lazyPersistenceSuppliersAreNotResolvedDuringConstructionOrOrdinaryProfileVerification() throws Exception {
        var f = new Fixture();
        var ordinary = f.profile(List.of());
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(ordinary);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(ordinary);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<FileParseStageReceiptRepository> receipts = () -> { calls.incrementAndGet(); throw new AssertionError("receipt persistence must stay lazy"); };
        java.util.function.Supplier<FileParseExecutionUnitRepository> units = () -> { calls.incrementAndGet(); throw new AssertionError("unit persistence must stay lazy"); };
        java.lang.reflect.Constructor<?> constructor = null;
        try { constructor = FileParseQualityProofVerifier.class.getConstructor(java.util.function.Supplier.class, java.util.function.Supplier.class,
                FileParseDocumentProfilePort.class, ObjectMapper.class, FileParseStrategyProofVerifier.class); } catch (NoSuchMethodException ignored) { }
        assertThat(constructor).as("lazy persistence dependency constructor").isNotNull();
        var verifier = (FileParseQualityProofVerifier) constructor.newInstance(receipts, units, f.profiles, f.mapper, new FileParseStrategyProofVerifier(units, () -> { throw new AssertionError("artifact persistence must stay lazy"); }, f.mapper));
        assertThat(calls.get()).isZero();
        assertThatCode(() -> verifier.verifyForAdoption(f.scope, f.request, 21L, ordinary)).doesNotThrowAnyException();
        assertThat(calls.get()).isZero();
    }

    @Test void proofVersionRequiresTheCurrentExplicitStringContract() throws Exception {
        var f = new Fixture();
        ((ObjectNode) f.payload.get("_fileParseQualityProof")).put("version", 1);
        f.persist();
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
    }

    @Test void validOriginalRootFromPriorGenerationIsAcceptedAtBuildAndAdoption() throws Exception {
        var f = new Fixture();
        assertThatCode(() -> f.build(f.candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void buildRejectsEditedCandidateButAdoptionVerifiesSourceWithoutComparingHumanEdit() throws Exception {
        var f = new Fixture();
        assertThatThrownBy(() -> f.build(f.mapper.valueToTree(Map.of("amount", 999)))).isInstanceOf(IllegalStateException.class);
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void missingProofCannotBeSubstitutedWithIncomingCallerProof() throws Exception {
        var f = new Fixture();
        f.payload.remove("_fileParseQualityProof"); f.persist();
        assertThatThrownBy(() -> f.build(f.candidate)).isInstanceOf(IllegalStateException.class);
    }

    @Test void rejectsTamperedReceiptDigestWrongScopeWrongProcessorFailedStatusAndNewerFailedAttempt() throws Exception {
        for (String condition : List.of("digest", "scope", "processor", "failed", "newer-failed", "safe-context")) {
            var f = new Fixture();
            var good = f.receipt;
            if (condition.equals("digest")) f.receipt = f.receipt(good, 1L, "business-handler.match", FileParseStageReceiptStatus.SUCCEEDED, 1, "f".repeat(64));
            if (condition.equals("scope")) f.receipt = f.receipt(good, 2L, "business-handler.match", FileParseStageReceiptStatus.SUCCEEDED, 1, good.outputPayloadDigest());
            if (condition.equals("processor")) f.receipt = f.receipt(good, 1L, "other", FileParseStageReceiptStatus.SUCCEEDED, 1, good.outputPayloadDigest());
            if (condition.equals("failed")) f.receipt = f.receipt(good, 1L, "business-handler.match", FileParseStageReceiptStatus.FAILED, 1, good.outputPayloadDigest());
            if (condition.equals("safe-context")) {
                var envelope = (ObjectNode) f.mapper.readTree(good.outputPayload());
                ((ObjectNode) envelope.get("safeContext")).put("profileVersionId", "999");
                f.receipt = f.rawReceipt(envelope.toString(), CanonicalJson.sha256Hex(envelope), good.outputSafeContext());
            }
            var receipts = condition.equals("newer-failed") ? List.of(good, f.receipt(good, 1L, "business-handler.match",
                    FileParseStageReceiptStatus.FAILED, 2, good.outputPayloadDigest())) : List.of(f.receipt);
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(receipts);
            assertThatThrownBy(f::adopt).as(condition).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void proofMustMatchPersistedCandidateAndRecomputedDurableResults() throws Exception {
        for (String condition : List.of("candidate-digest", "projection", "pending", "decision", "duplicate", "selected-digest", "missing-selected")) {
            var f = new Fixture();
            ObjectNode group = (ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0");
            if (condition.equals("candidate-digest")) group.put("candidateDigest", "f".repeat(64));
            if (condition.equals("projection")) {
                var forged = f.mapper.valueToTree(Map.of("amount", 999));
                ((ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", forged);
                group.put("candidateDigest", CanonicalJson.sha256Hex(forged));
            }
            if (condition.equals("pending")) f.payload.putArray("_fileParsePendingQuality").addObject().put("path", "/amount");
            if (condition.equals("decision")) ((ObjectNode) f.payload.get("_fileParseQualityProof")).put("decision", "REPAIR_REQUIRED");
            if (condition.equals("duplicate")) ((tools.jackson.databind.node.ArrayNode) group.get("selected")).add(group.path("selected").get(0));
            if (condition.equals("selected-digest")) ((ObjectNode) group.at("/selected/0")).put("resultDigest", "f".repeat(64));
            if (condition.equals("missing-selected")) group.putArray("selected");
            f.persist();
            assertThatThrownBy(f::adopt).as(condition).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void rejectsDurableRootResultTamperingOtherScopeAndDroppedSuccessfulMembers() throws Exception {
        for (String condition : List.of("digest", "scope", "group", "missing-member")) {
            var f = new Fixture();
            var root = f.root;
            FileParseUnitSnapshot changed = root;
            if (condition.equals("digest")) changed = f.unit(root.plan(), root.scope(), f.mapper.valueToTree(Map.of("extractedCandidate", Map.of("amount", 99))), root.resultDigest(), 2, null);
            if (condition.equals("scope")) changed = f.unit(root.plan(), new FileParseExecutionScope(7L, 2L, 9L), root.result(), root.resultDigest(), 2, null);
            if (condition.equals("group")) changed = f.unit(f.plan("p1", 22L, null, null), root.scope(), root.result(), root.resultDigest(), 2, null);
            var values = condition.equals("missing-member") ? List.of(root, f.unit(f.plan("p2", 21L, null, null), root.scope(), root.result(), root.resultDigest(), 2, null)) : List.of(changed);
            when(f.units.findByRequest(f.scope)).thenReturn(values);
            assertThatThrownBy(f::adopt).as(condition).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void directTargetExtractionInheritsFrozenRootRepairWhenTargetMatchHasNoRepairKey() throws Exception {
        for (boolean emptyTargetMatch : List.of(false, true)) {
            var f = new Fixture();
            var stages = new java.util.ArrayList<FileParseProfileDefinition.StageDefinition>();
            stages.add(Fixture.stage(FileParseStageCode.EXTRACT, "document.ocr-extract", "1", Map.of("providerCode", "fixture")));
            if (emptyTargetMatch) stages.add(Fixture.stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of()));
            f.target = f.profile(stages).withProfileVersionId(32L).withProfileId(33L);
            when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
            f.root = f.unit(f.plan("p1", 21L, null, null), f.scope, f.root.result(), f.root.resultDigest(), 2, null);
            when(f.units.findByRequest(f.scope)).thenReturn(List.of(f.root));
            ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0")).put("profileVersionId", "32");
            f.selectRepair(6);
            assertThatCode(() -> f.build(f.candidate)).as("target match present: %s", emptyTargetMatch).doesNotThrowAnyException();
            assertThatCode(f::adopt).doesNotThrowAnyException();
        }
    }

    @Test void verifiedRepairMayComeFromEarlierGenerationWhenCurrentParentFactsStillMatch() throws Exception {
        var f = new Fixture();
        f.selectRepair(6);
        assertThatCode(() -> f.build(f.candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void repairMustMatchExactFrozenRoundSourceSubsetAndCurrentImmutableParentFacts() throws Exception {
        for (String condition : List.of("future-generation", "parent-attempt", "source-digest", "source-artifacts", "input-digest", "profile", "handler", "processor", "parameters", "code", "strategy")) {
            var f = new Fixture();
            var child = f.selectRepair(6);
            var p = child.plan();
            var repairSource = condition.equals("source-digest") ? new FileParseRepairSource(2, 1, "f".repeat(64)) : p.repairSource();
            var changed = new FileParseUnitPlan(condition.equals("code") ? "forged-repair" : p.unitCode(), p.groupId(),
                    condition.equals("source-artifacts") ? List.of(999L) : p.artifactIds(),
                    condition.equals("profile") ? 32L : p.profileVersionId(), condition.equals("handler") ? "other" : p.businessHandlerCode(),
                    condition.equals("processor") ? "other" : p.processorCode(), p.processorVersion(),
                    condition.equals("parameters") ? Map.of("providerCode", "other") : p.parameters(),
                    condition.equals("input-digest") ? "b".repeat(64) : p.inputDigest(), p.parentUnitCode(),
                    condition.equals("strategy") ? FileParseUnitKind.STRATEGY : FileParseUnitKind.REPAIR,
                    condition.equals("strategy") ? null : repairSource);
            var actual = f.unit(changed, f.scope, child.result(), child.resultDigest(), condition.equals("future-generation") ? 8 : 6,
                    condition.equals("parent-attempt") ? 2 : 1);
            when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(actual));
            ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0/selected/0")).put("unitCode", actual.plan().unitCode());
            f.persist();
            assertThatThrownBy(f::adopt).as(condition).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void ordinaryProfilesDoNotRequireProofOrReadExecutionRepositories() throws Exception {
        var f = new Fixture();
        var ordinary = f.profile(List.of());
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(ordinary);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(ordinary);
        f.target = ordinary;
        f.payload.remove("_fileParseQualityProof"); f.persist();
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void customTransformProofReplaysSavedFactAndRejectsTamperingWithoutOverwritingIt() throws Exception {
        var f = new Fixture();
        f.transforms = new FileParseProjectionTransformRegistry(
                List.of(new io.saasforge.fileparsing.core.transform.CustomMoneyTransform()), f.mapper);
        var stages = new java.util.ArrayList<>(f.target.stageConfig());
        stages.add(f.transforms.freeze(Fixture.stage(FileParseStageCode.MAP, "custom.money", "1", Map.of())));
        f.target = f.profile(stages);
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        f.root = f.unit(f.root.plan(), f.scope, f.mapper.readTree("{\"extractedCandidate\":{\"raw\":\"12.50\"}}"), null, 2, null);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of(f.root));
        var projected = new io.saasforge.fileparsing.core.quality.PostQualityProjection(f.mapper, f.transforms)
                .project(f.target, Map.of(21L, f.target), Map.of("p1", f.root));
        var candidate = projected.candidates().get(21L);
        ((ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", candidate);
        ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0")).put("candidateDigest", CanonicalJson.sha256Hex(candidate));
        ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0/selected/0")).put("resultDigest", f.root.resultDigest());
        f.payload.set("_fileParseTransformExecutions", f.mapper.valueToTree(projected.executions()));
        f.persist();
        assertThatCode(() -> f.build(candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        assertThatThrownBy(() -> f.build(f.mapper.readTree("{\"amount\":99}"))).isInstanceOf(IllegalStateException.class);
        ((ObjectNode) f.payload.at("/_fileParseTransformExecutions/0")).put("resultDigest", "f".repeat(64));
        f.persist();
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
        assertThat(f.payload.at("/_fileParseTransformExecutions/0/resultDigest").asText()).isEqualTo("f".repeat(64));
    }

    @Test void ordinaryStandaloneCustomMapReplaysItsAuthoritativeStageReceiptBeforeBuildAndHumanAdoption() throws Exception {
        var f = new Fixture();
        f.transforms = new FileParseProjectionTransformRegistry(
                List.of(new io.saasforge.fileparsing.core.transform.CustomMoneyTransform()), f.mapper);
        var stage = f.transforms.freeze(Fixture.stage(FileParseStageCode.MAP, "custom.money", "1", Map.of()));
        f.target = f.profile(List.of(stage));
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of());
        var input = new io.saasforge.fileparsing.core.transform.FileParseProjectionInput(List.of(
                new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("group-21", List.of("artifact:101"),
                        f.mapper.readTree("{\"raw\":\"12.50\"}"))), f.mapper.createObjectNode(), List.of());
        var result = f.transforms.execute(stage, input);
        f.payload.remove("_fileParseQualityProof");
        ((ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", result.value());
        f.payload.set("_fileParseTransformExecutions", f.mapper.valueToTree(List.of(f.transforms.evidence(stage, input, result))));
        f.persistTransform();
        assertThatCode(() -> f.build(result.value())).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(f.receipt, f.receipt));
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
        f.persistTransform();
        ((ObjectNode) f.payload.at("/_fileParseTransformExecutions/0")).put("resultDigest", "f".repeat(64));
        f.persistTransform();
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
    }

    @Test void dormantTargetCustomStageDoesNotRequireAnExecutionFactWhenRootNeverExecutesIt() throws Exception {
        var f = new Fixture();
        var stages = new java.util.ArrayList<>(f.target.stageConfig());
        stages.add(Fixture.stage(FileParseStageCode.MAP, "custom.dormant", "1", Map.of()));
        f.target = f.profile(stages);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        assertThatCode(() -> f.build(f.candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
    }

    @Test void ordinaryCleanNormalizeMapUsesItsActualAuthoritativeStageChain() throws Exception {
        var f = ordinaryNormalizeChain(true);
        var expected = f.mapper.readTree("{\"amount\":12.50}");
        assertThatCode(() -> f.build(expected)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        assertThatThrownBy(() -> f.build(f.mapper.readTree("{\"raw\":\" 12.50 \"}"))).isInstanceOf(IllegalStateException.class);
        var complete = List.copyOf(f.chain);
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(complete.stream().filter(r -> r.stageCode() != FileParseStageCode.NORMALIZE).toList());
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(complete);
        var normalize = complete.stream().filter(r -> r.stageCode() == FileParseStageCode.NORMALIZE).findFirst().orElseThrow();
        var brokenLink = new java.util.ArrayList<>(complete);
        brokenLink.set(complete.indexOf(normalize), new FileParseStageReceiptSnapshot(normalize.receiptId(), normalize.tenantId(),
                normalize.sourceAppId(), normalize.requestId(), normalize.asyncJobId(), normalize.stageCode(), normalize.stageOrder(),
                normalize.processorCode(), normalize.processorVersion(), normalize.stageAttempt(), normalize.jobAttempt(), normalize.stageIdempotencyKey(),
                normalize.executionTarget(), normalize.invocationCode(), normalize.status(), "unrelated-predecessor", normalize.outputDigest(),
                normalize.inputArtifactRefs(), normalize.outputArtifactRefs(), normalize.safeMetrics(), normalize.errorCode(), normalize.retryable(),
                normalize.callbackDeadline(), normalize.createdAt(), normalize.dispatchedAt(), normalize.completedAt(), normalize.versionNo(),
                normalize.requestGeneration(), normalize.outputPayload(), normalize.outputPayloadDigest(), normalize.outputSchemaVersion(), normalize.outputSafeContext(), null));
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(brokenLink);
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
        var failed = new FileParseStageReceiptSnapshot(99L, 7L, 1L, 9L, 101L, FileParseStageCode.NORMALIZE, 2,
                "builtin.normalize", "1", 2, 2, "normalize-retry", FileParseExecutionTarget.IN_PROCESS, null,
                FileParseStageReceiptStatus.FAILED, normalize.inputDigest(), null, Map.of(), Map.of(), Map.of(), "FAILED", false,
                null, f.now, f.now, f.now, 1, 8, null, null, null, Map.of(), null);
        var latestFailed = new java.util.ArrayList<>(complete); latestFailed.add(failed);
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(latestFailed);
        assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
    }

    @Test void ordinaryCleanNormalizeBuildsAndAdoptsTheNormalizeReceiptCandidate() throws Exception {
        var f = ordinaryNormalizeChain(false);
        assertThatCode(() -> f.build(f.mapper.readTree("{\"raw\":\"12.50\"}"))).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        assertThatThrownBy(() -> f.build(f.mapper.readTree("{\"raw\":\" 12.50 \"}"))).isInstanceOf(IllegalStateException.class);
    }

    @Test void ordinaryNormalizeMapWithoutCleanBuildsAndAdoptsWithoutBackfillingFacts() throws Exception {
        assertNormalizeMapWithoutPurePrefix(false);
    }

    @Test void ordinaryNormalizeMapWithSkippedCleanBuildsAndAdoptsWithoutBackfillingFacts() throws Exception {
        assertNormalizeMapWithoutPurePrefix(true);
    }

    private void assertNormalizeMapWithoutPurePrefix(boolean skippedClean) throws Exception {
        var f = ordinaryNormalizeChain(true, skippedClean, skippedClean);
        var normalize = f.chain.stream().filter(r -> r.stageCode() == FileParseStageCode.NORMALIZE).findFirst().orElseThrow();
        String original = normalize.outputPayload();
        assertThat(new FileParsePayloadJsonCodec(f.mapper).decode(original).path("payload").has("_fileParseTransformExecutions")).isFalse();
        var expected = f.mapper.readTree("{\"amount\":12.50}");
        assertThatCode(() -> f.build(expected)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        assertThat(normalize.outputPayload()).isEqualTo(original);
        assertThat(new FileParsePayloadJsonCodec(f.mapper).decode(normalize.outputPayload()).path("payload").has("_fileParseTransformExecutions")).isFalse();
    }

    @Test void normalizeWithoutPurePrefixRejectsMalformedOrInventedFacts() throws Exception {
        var mapper = new JsonMapper();
        for (JsonNode invalid : List.of(mapper.nullNode(), mapper.createObjectNode(), mapper.valueToTree("invalid"),
                mapper.createArrayNode().add(mapper.createObjectNode()), mapper.createArrayNode().add(mapper.readTree("{\"roots\":[\"group-99\"],\"binding\":{\"stage\":\"CLEAN\"}}")))) {
            var f = ordinaryNormalizeChain(true, false, false);
            rewriteNormalizeFacts(f, invalid, false);
            assertThatThrownBy(f::adopt).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void normalizeCannotLoseChangeOrAddToAnExistingPurePrefix() throws Exception {
        for (String change : List.of("missing", "empty", "changed", "extra")) {
            var f = ordinaryNormalizeChain(true);
            var normal = f.chain.stream().filter(r -> r.stageCode() == FileParseStageCode.NORMALIZE).findFirst().orElseThrow();
            var original = new FileParsePayloadJsonCodec(f.mapper).decode(normal.outputPayload()).path("payload").path("_fileParseTransformExecutions");
            var facts = (tools.jackson.databind.node.ArrayNode) original.deepCopy();
            if (change.equals("empty")) facts.removeAll();
            if (change.equals("changed")) ((ObjectNode) facts.get(0)).put("resultDigest", "f".repeat(64));
            if (change.equals("extra")) facts.add(facts.get(0).deepCopy());
            rewriteNormalizeFacts(f, facts, change.equals("missing"));
            assertThatThrownBy(f::adopt).as(change).isInstanceOf(IllegalStateException.class);
        }
    }

    private void rewriteNormalizeFacts(Fixture f, JsonNode facts, boolean missing) {
        var changed = new java.util.ArrayList<FileParseStageReceiptSnapshot>();
        String rewrittenOutput = null;
        for (var receipt : f.chain) {
            var value = (ObjectNode) new FileParsePayloadJsonCodec(f.mapper).decode(receipt.outputPayload()).path("payload").deepCopy();
            String input = rewrittenOutput == null ? receipt.inputDigest() : rewrittenOutput;
            if (receipt.stageCode() == FileParseStageCode.NORMALIZE) {
                if (missing) value.remove("_fileParseTransformExecutions"); else value.set("_fileParseTransformExecutions", facts);
                var updated = f.rewriteStage(receipt, value, input);
                rewrittenOutput = updated.outputDigest(); changed.add(updated);
            } else changed.add(rewrittenOutput == null ? receipt : f.rewriteStage(receipt, value, input));
        }
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(changed);
    }

    private Fixture ordinaryNormalizeChain(boolean mapped) { return ordinaryNormalizeChain(mapped, true, false); }

    private Fixture ordinaryNormalizeChain(boolean mapped, boolean includeClean, boolean skipClean) {
        var f = new Fixture();
        f.transforms = new FileParseProjectionTransformRegistry(List.of(
                new io.saasforge.fileparsing.core.transform.BuiltinFileParseProjectionTransform(FileParseStageCode.CLEAN, f.mapper),
                new io.saasforge.fileparsing.core.transform.CustomMoneyTransform()), f.mapper);
        var stages = new java.util.ArrayList<FileParseProfileDefinition.StageDefinition>();
        if (includeClean) stages.add(skipClean ? new FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN,
                "builtin.clean", "1", "local", 0, true, Map.of())
                : f.transforms.freeze(Fixture.stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of())));
        stages.add(Fixture.stage(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", Map.of()));
        if (mapped) stages.add(f.transforms.freeze(Fixture.stage(FileParseStageCode.MAP, "custom.money", "1", Map.of())));
        f.target = f.profile(stages);
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of());
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(f.request);
        var group = mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);
        when(group.groupId()).thenReturn(21L); when(workspace.groups()).thenReturn(List.of(group));
        FileParseDocumentProfilePort bound = (scope, groupId, rootVersion) -> f.target;
        Map<String, Object> value = Map.of("extractedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", Map.of("raw", " 12.50 "))));
        String previous = "source-input";
        int order = 0;
        for (var stage : stages) {
            if (stage.skipped()) continue;
            var context = new FileParseProcessorContext(7L, 1L, 9L, stage.stageCode(), value, stage.safeParameters(), workspace, null, 41L + ++order);
            value = stage.stageCode() == FileParseStageCode.NORMALIZE
                    ? new io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor(f.mapper).execute(context).safePayload()
                    : new io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor(stage.processorCode(), stage.processorVersion(),
                            f.transforms, bound, f.units, f.mapper).execute(context).safePayload();
            previous = f.persistStage(stage, value, order, previous).outputDigest();
        }
        return f;
    }

    @Test void standaloneNormalizeWithoutPureStagesStillRequiresItsIncomingReceiptLink() {
        var f=new Fixture();var extract=Fixture.stage(FileParseStageCode.EXTRACT,"document.ocr-extract","1",Map.of());
        var normalize=Fixture.stage(FileParseStageCode.NORMALIZE,"custom.normalize","1",Map.of());f.target=f.profile(List.of(extract,normalize));
        when(f.profiles.resolve(f.scope,null,31L)).thenReturn(f.target);when(f.profiles.resolve(f.scope,21L,31L)).thenReturn(f.target);when(f.units.findByRequest(f.scope)).thenReturn(List.of());
        var before=f.persistStage(extract,Map.of("extractedCandidateGroups",List.of(Map.of("groupId","21","candidate",Map.of("value","before")))),1,"source-input");
        var normalized=f.persistStage(normalize,Map.of("normalizedCandidateGroups",List.of(Map.of("groupId","21","candidate",Map.of("value","after")))),2,before.outputDigest());
        var gate=new FileParseQualityProofVerifier(f.receipts,f.units,f.profiles,f.mapper,new FileParseStrategyProofVerifier(()->f.units,()->mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class),f.mapper));
        gate.verifyForAdoption(f.scope,f.request,21L,f.target);
        var broken=f.rewriteStage(normalized,f.payload,"wrong-link");when(f.receipts.findByRequestId(7L,1L,9L)).thenReturn(List.of(before,broken));
        assertThatThrownBy(()->gate.verifyForAdoption(f.scope,f.request,21L,f.target)).isInstanceOf(IllegalStateException.class);
    }
    @Test void rootedNormalizeUsesItsActualReceiptChainBeforeCurrentBuildAndAdoption() {
        var f=new Fixture();f.transforms=FileParseProjectionTransformRegistry.builtins(f.mapper);
        var extract=Fixture.stage(FileParseStageCode.EXTRACT,"document.ocr-extract","1",Map.of());
        var normalize=Fixture.stage(FileParseStageCode.NORMALIZE,"custom.normalize","1",Map.of());
        var map=f.transforms.freeze(Fixture.stage(FileParseStageCode.MAP,"builtin.map","1",Map.of("rules",Map.of("version","1","fields",List.of(
                Map.of("source","/value","target","/amount","type","decimal","factor","100"))))));
        var aggregate=f.transforms.freeze(Fixture.stage(FileParseStageCode.AGGREGATE,"builtin.aggregate","1",Map.of("rules",Map.of("version","1","arrayPolicy","APPEND","collectAt","/items"))));
        f.target=f.profile(List.of(extract,normalize,map,aggregate));when(f.profiles.resolve(f.scope,null,31L)).thenReturn(f.target);when(f.profiles.resolve(f.scope,21L,31L)).thenReturn(f.target);
        f.root=f.unit(f.plan("p1",21L,null,null),f.scope,f.mapper.readTree("{\"extractedCandidate\":{\"value\":\"1.25\"}}"),null,2,null);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of(f.root));when(f.units.findByUnitCode(f.scope,"p1")).thenReturn(java.util.Optional.of(f.root));when(f.request.asyncJobId()).thenReturn(101L);
        Map<String,Object> values=Map.of("extractedUnitCandidates",List.of(Map.of("unitCode","p1","groupId","21","candidate",Map.of("value","1.25"))),"_fileParseTransformExecutions",List.of());
        var previous=f.persistStage(extract,values,1,"source-input");
        values=Map.of("extractedUnitCandidates",List.of(Map.of("unitCode","p1","groupId","21","candidate",Map.of("value","2.50"))),"_fileParseTransformExecutions",List.of());
        previous=f.persistStage(normalize,values,2,previous.outputDigest());
        var workspace=mock(FileParseStageWorkspaceView.class);when(workspace.request()).thenReturn(f.request);
        var group=mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);when(group.groupId()).thenReturn(21L);when(workspace.groups()).thenReturn(List.of(group));
        for(var stage:List.of(map,aggregate)) {
            var context=new FileParseProcessorContext(7L,1L,9L,stage.stageCode(),values,stage.safeParameters(),workspace,null,50L);
            values=new io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor(stage.processorCode(),stage.processorVersion(),f.transforms,(scope,groupId,version)->f.target,f.units,f.mapper)
                    .execute(context).safePayload();previous=f.persistStage(stage,values,previous.stageOrder()+1,previous.outputDigest());
        }
        var nativeProofs=mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class);
        var replay=mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer.class);
        var artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
        var service=new FileParseQualityFlowProjectionService(f.mapper,f.transforms,mock(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class),
                replay,nativeProofs,artifacts,f.units,f.receipts,mock(io.saasforge.asynctask.port.AsyncJobRepository.class));
        var gate=new FileParseQualityProofVerifier(()->f.receipts,()->f.units,f.profiles,f.mapper,new FileParseStrategyProofVerifier(()->f.units,()->artifacts,f.mapper),f.transforms,service);
        var candidate=f.mapper.valueToTree(values.get("normalizedCandidateGroups")).at("/0/candidate");
        var context=new FileParseProcessorContext(7L,1L,9L,FileParseStageCode.BUILD_CANDIDATE,Map.of(),workspace,null);
        gate.verifyForBuild(context,21L,candidate,f.target);gate.verifyForAdoption(f.scope,f.request,21L,f.target);
        assertThat(candidate.at("/items/0/amount").decimalValue()).isEqualByComparingTo("250");
        org.mockito.Mockito.verifyNoInteractions(nativeProofs,replay,artifacts);
    }

    static final class Fixture {
        final ObjectMapper mapper = new JsonMapper();
        FileParseProjectionTransformRegistry transforms;
        final FileParseExecutionScope scope = new FileParseExecutionScope(7L, 1L, 9L);
        final FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
        final FileParseDocumentProfilePort profiles = mock(FileParseDocumentProfilePort.class);
        final FileParseRequestSnapshot request = mock(FileParseRequestSnapshot.class);
        final Instant now = Instant.parse("2026-10-26T00:00:00Z");
        final JsonNode candidate = mapper.valueToTree(Map.of("amount", 10));
        final Map<String, Object> round = Map.of("code", "r1", "processorCode", "document.ocr-extract", "processorVersion", "1", "parameters", Map.of("providerCode", "fixture"));
        FileParseProfileVersion target = profile(List.of(stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", "1", Map.of()),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(round))))));
        FileParseUnitSnapshot root = unit(plan("p1", 21L, null, null), scope, mapper.valueToTree(Map.of("extractedCandidate", candidate)), null, 2, null);
        ObjectNode payload = mapper.createObjectNode();
        FileParseStageReceiptSnapshot receipt;
        final java.util.ArrayList<FileParseStageReceiptSnapshot> chain = new java.util.ArrayList<>();

        Fixture() {
            when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(1L); when(request.requestId()).thenReturn(9L);
            when(request.profileVersionId()).thenReturn(31L); when(request.profileCode()).thenReturn("profile");
            when(request.businessHandlerCode()).thenReturn("handler"); when(request.versionNo()).thenReturn(9L);
            when(profiles.resolve(scope, null, 31L)).thenReturn(target);
            when(profiles.resolve(scope, 21L, 31L)).thenReturn(target);
            when(units.findByRequest(scope)).thenReturn(List.of(root));
            payload.putArray("normalizedCandidateGroups").addObject().put("groupId", "21").set("candidate", candidate);
            var proof = payload.putObject("_fileParseQualityProof").put("version", "1").put("decision", "ACCEPT");
            var group = proof.putArray("groups").addObject().put("groupId", "21").put("profileVersionId", "31").put("candidateDigest", CanonicalJson.sha256Hex(candidate));
            group.putArray("selected").addObject().put("rootUnitCode", "p1").put("unitCode", "p1").put("resultDigest", root.resultDigest());
            persist();
        }
        FileParseUnitSnapshot selectRepair(long generation) {
            String code = "repair-" + CanonicalJson.sha256Hex(mapper.valueToTree(List.of(root.plan().unitCode(), "r1", root.generation(), root.attempt(), root.resultDigest())));
            var child = unit(plan(code, 21L, "p1", new FileParseRepairSource(root.generation(), root.attempt(), root.resultDigest())), scope,
                    root.result(), root.resultDigest(), generation, 1);
            when(units.findAttempts(scope, "p1")).thenReturn(List.of(child));
            ((ObjectNode) payload.at("/_fileParseQualityProof/groups/0/selected/0")).put("unitCode", code);
            persist();
            return child;
        }
        void persist() {
            var codec = new FileParsePayloadJsonCodec(mapper);
            var output = new FileParseStageOutputService(receipts, codec, mapper).snapshot(7L, 1L, 9L, 41L, 31L,
                    FileParseStageCode.BUSINESS_MATCH, 7, 1, mapper.convertValue(payload, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { }));
            receipt = rawReceipt(output.payload(), output.payloadDigest(), output.safeContext());
            when(receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(receipt));
        }
        FileParseStageReceiptSnapshot rewriteStage(FileParseStageReceiptSnapshot receipt, ObjectNode value, String inputDigest) {
            var output = new FileParseStageOutputService(receipts, new FileParsePayloadJsonCodec(mapper), mapper).snapshot(
                    receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(), receipt.receiptId(), 31L,
                    receipt.stageCode(), receipt.requestGeneration(), receipt.stageAttempt(), mapper.convertValue(value, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { }));
            var digestValue = value.deepCopy(); digestValue.put("stageCode", receipt.stageCode().name());
            return new FileParseStageReceiptSnapshot(receipt.receiptId(), receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(),
                    receipt.asyncJobId(), receipt.stageCode(), receipt.stageOrder(), receipt.processorCode(), receipt.processorVersion(),
                    receipt.stageAttempt(), receipt.jobAttempt(), receipt.stageIdempotencyKey(), receipt.executionTarget(), receipt.invocationCode(),
                    receipt.status(), inputDigest, CanonicalJson.sha256Hex(digestValue), receipt.inputArtifactRefs(), receipt.outputArtifactRefs(),
                    receipt.safeMetrics(), receipt.errorCode(), receipt.retryable(), receipt.callbackDeadline(), receipt.createdAt(), receipt.dispatchedAt(),
                    receipt.completedAt(), receipt.versionNo(), receipt.requestGeneration(), output.payload(), output.payloadDigest(), output.schemaVersion(), output.safeContext(), null);
        }
        FileParseStageReceiptSnapshot persistStage(FileParseProfileDefinition.StageDefinition stage, Map<String, Object> value,
                int order, String inputDigest) {
            var output = new FileParseStageOutputService(receipts, new FileParsePayloadJsonCodec(mapper), mapper).snapshot(7L, 1L, 9L,
                    41L + order, 31L, stage.stageCode(), 7, 1, value);
            var digestValue = new java.util.LinkedHashMap<>(value); digestValue.put("stageCode", stage.stageCode().name());
            receipt = new FileParseStageReceiptSnapshot(41L + order, 7L, 1L, 9L, 101L, stage.stageCode(), order,
                    stage.processorCode(), stage.processorVersion(), 1, 1, stage.stageCode().name(), FileParseExecutionTarget.IN_PROCESS, null,
                    FileParseStageReceiptStatus.SUCCEEDED, inputDigest, CanonicalJson.sha256Hex(mapper.valueToTree(digestValue)), Map.of(), Map.of(), Map.of(), null, false,
                    null, now, now, now, 1, 7, output.payload(), output.payloadDigest(), output.schemaVersion(), output.safeContext(), null);
            payload = mapper.valueToTree(value); chain.add(receipt);
            when(receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.copyOf(chain));
            return receipt;
        }
        void persistTransform() {
            var output = new FileParseStageOutputService(receipts, new FileParsePayloadJsonCodec(mapper), mapper).snapshot(7L, 1L, 9L, 41L, 31L,
                    FileParseStageCode.MAP, 7, 1, mapper.convertValue(payload, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { }));
            receipt = new FileParseStageReceiptSnapshot(41L, 7L, 1L, 9L, 101L, FileParseStageCode.MAP, 7,
                    "custom.money", "1", 1, 1, "map", FileParseExecutionTarget.IN_PROCESS, null,
                    FileParseStageReceiptStatus.SUCCEEDED, "input", output.payloadDigest(), Map.of(), Map.of(), Map.of(), null, false,
                    null, now, now, now, 1, 7, output.payload(), output.payloadDigest(), "file-parse-stage-output/v1", output.safeContext(), null);
            when(receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(receipt));
        }
        FileParseStageReceiptSnapshot rawReceipt(String payload, String digest, Map<String, Object> context) {
            return new FileParseStageReceiptSnapshot(41L, 7L, 1L, 9L, 101L, FileParseStageCode.BUSINESS_MATCH, 7,
                    "business-handler.match", "2", 1, 1, "match", FileParseExecutionTarget.IN_PROCESS, null,
                    FileParseStageReceiptStatus.SUCCEEDED, "input", digest, Map.of(), Map.of(), Map.of(), null, false,
                    null, now, now, now, 1, 7, payload, digest, "file-parse-stage-output/v1", context, null);
        }
        FileParseStageReceiptSnapshot receipt(FileParseStageReceiptSnapshot old, Long app, String processor,
                FileParseStageReceiptStatus status, int attempt, String digest) {
            return new FileParseStageReceiptSnapshot(41L + attempt - 1, 7L, app, 9L, 101L, FileParseStageCode.BUSINESS_MATCH, 7,
                    processor, "2", attempt, 1, "match", FileParseExecutionTarget.IN_PROCESS, null, status, "input", digest,
                    Map.of(), Map.of(), Map.of(), null, false, null, now, now, now, 1, 7, old.outputPayload(), digest,
                    old.outputSchemaVersion(), old.outputSafeContext(), null);
        }
        FileParseUnitPlan plan(String code, Long group, String parent, FileParseRepairSource repair) {
            return new FileParseUnitPlan(code, group, List.of(101L), target.profileVersionId(), "handler", "document.ocr-extract", "1",
                    Map.of("providerCode", "fixture"), "a".repeat(64), parent, parent == null ? FileParseUnitKind.ROOT : FileParseUnitKind.REPAIR, repair);
        }
        FileParseUnitSnapshot unit(FileParseUnitPlan plan, FileParseExecutionScope scope, JsonNode result, String digest, long generation, Integer parentAttempt) {
            return new FileParseUnitSnapshot(71L, scope, plan, FileParseUnitSnapshot.State.SUCCEEDED, generation, 1, null,
                    result, digest == null ? CanonicalJson.sha256Hex(result) : digest, List.of(), null, false, parentAttempt, null);
        }
        FileParseProfileVersion profile(List<FileParseProfileDefinition.StageDefinition> stages) {
            return new FileParseProfileVersion(31L, 30L, 1L, "profile", 1, "handler", FileParseProfileVersion.Status.PUBLISHED,
                    new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1000000, 20, 1000000), stages,
                    mapper.valueToTree(Map.of("type", "object")), new FileParseProfileDefinition.QualityPolicy(0),
                    new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7), "a".repeat(64));
        }
        FileParseProfileVersion contentProfile() {
            var first = Map.<String, Object>of("code", "first", "processorCode", "ocr", "processorVersion", "1",
                    "parameters", Map.of(), "quality", Map.of("minimumFieldCount", 1), "onContentFailure", List.of("FIELD_MISSING"));
            var second = Map.of("code", "second", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of(),
                    "quality", Map.of("minimumFieldCount", 1));
            return profile(List.of(stage(FileParseStageCode.EXTRACT, "document.strategy-extract", "1", Map.of("strategies", List.of(first, second)))));
        }
        static FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, String version, Map<String, Object> params) {
            var stage = new FileParseProfileDefinition.StageDefinition(code, processor, version, "local", 100, false, params);
            return FileParseProjectionTransformRegistry.STAGES.contains(code) && processor.startsWith("builtin.")
                    ? FileParseProjectionTransformRegistry.builtins(io.saasforge.common.json.JsonContractSupport.strictMapper()).freeze(stage) : stage;
        }
        Object verifier() throws Exception {
            if (transforms != null) return new FileParseQualityProofVerifier(() -> receipts, () -> units, profiles, mapper,
                    new FileParseStrategyProofVerifier(() -> units, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class), mapper), transforms);
            Class<?> type = null;
            try { type = Class.forName("io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifier"); } catch (ClassNotFoundException ignored) { }
            assertThat(type).as("independent persisted quality proof verifier").isNotNull();
            return type.getConstructor(FileParseStageReceiptRepository.class, FileParseExecutionUnitRepository.class, FileParseDocumentProfilePort.class, ObjectMapper.class, FileParseStrategyProofVerifier.class)
                    .newInstance(receipts, units, profiles, mapper, new FileParseStrategyProofVerifier(() -> units, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class), mapper));
        }
        void build(JsonNode input) throws Exception {
            var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
            var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUILD_CANDIDATE,
                    Map.of("_fileParseQualityProof", payload.get("_fileParseQualityProof") == null ? Map.of("decision", "ACCEPT") : payload.get("_fileParseQualityProof")), Map.of(), workspace, null, 51L);
            invoke("verifyForBuild", new Class<?>[]{FileParseProcessorContext.class, Long.class, JsonNode.class, FileParseProfileVersion.class}, context, 21L, input, target);
        }
        void adopt() throws Exception { invoke("verifyForAdoption", new Class<?>[]{FileParseExecutionScope.class, FileParseRequestSnapshot.class, Long.class, FileParseProfileVersion.class}, scope, request, 21L, target); }
        void invoke(String method, Class<?>[] signature, Object... args) throws Exception {
            var value = verifier();
            try { value.getClass().getMethod(method, signature).invoke(value, args); }
            catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
                throw failure;
            }
        }
    }
}
