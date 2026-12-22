package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService;
import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

import static io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifierTest.Fixture.stage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

class FileParseQualityProofReplayOrderTest {
    @Test
    void retriedRepairBuildsAndAdoptsAfterJsonbReordersObjectKeysWithoutReplayingSuccessfulRoots() throws Exception {
        var observed = observedRetry();
        assertThatCode(() -> observed.fixture().build(observed.candidate())).doesNotThrowAnyException();
        assertThatCode(observed.fixture()::adopt).doesNotThrowAnyException();
        assertThat(observed.fixture().root.generation()).isEqualTo(6);
        assertThat(observed.child().generation()).isEqualTo(11);
        assertThat(observed.child().attempt()).isEqualTo(2);
        assertThat(observed.child().parentAttempt()).isEqualTo(1);
    }

    @Test
    void replayStillRejectsChangedSourceScopeGenerationParentResultAndExecutionDigest() throws Exception {
        for (String change : List.of("source", "app", "tenant", "generation", "parent", "result", "execution", "execution-input")) {
            var observed = observedRetry();
            var f = observed.fixture();
            var child = observed.child();
            var scope = change.equals("app") ? new FileParseExecutionScope(7L, 2L, 9L)
                    : change.equals("tenant") ? new FileParseExecutionScope(8L, 1L, 9L) : child.scope();
            var altered = new FileParseUnitSnapshot(child.unitId(), scope, child.plan(), child.state(),
                    change.equals("generation") ? 12 : child.generation(), child.attempt(), null,
                    change.equals("result") ? f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\"99\"]}}") : child.result(),
                    child.resultDigest(), change.equals("source") ? List.of(999L) : child.createdArtifactIds(), null, false,
                    change.equals("parent") ? 2 : child.parentAttempt(), null);
            when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(altered));
            if (change.equals("execution")) {
                ((ObjectNode) f.payload.at("/_fileParseTransformExecutions/0")).put("resultDigest", "f".repeat(64));
                persistRetry(f);
            }
            if (change.equals("execution-input")) {
                var fact = (ObjectNode) f.payload.at("/_fileParseTransformExecutions/0");
                ((ObjectNode) fact.at("/input/candidates/0/value/layout")).put("text", "invented evidence");
                fact.put("inputDigest", CanonicalJson.sha256Hex(fact.path("input")));
                persistRetry(f);
            }
            assertThatThrownBy(() -> f.build(observed.candidate())).as(change).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(f::adopt).as(change).isInstanceOf(IllegalStateException.class);
        }
    }

    private ObservedRetry observedRetry() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        var rootProfile = f.profile(List.of(
                stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", "1", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("source", "/textBlocks/0", "target", "/amount", "type", "decimal", "factor", "100", "repairOnInvalid", true))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items"))),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(f.round))))));
        f.target = f.profile(List.of(stage(FileParseStageCode.EXTRACT, "document.ocr-extract", "1", Map.of("providerCode", "fixture"))))
                .withProfileVersionId(32L).withProfileId(33L);
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(rootProfile);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
        when(f.request.versionNo()).thenReturn(14L);
        f.root = f.unit(f.plan("p1", 21L, null, null), f.scope,
                f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\"unreadable\"]}}"), null, 6, null);
        var other = f.unit(f.plan("p2", 21L, null, null), f.scope,
                f.mapper.readTree("{\"extractedCandidate\":{\"layout\":{\"text\":\" 20 \"},\"textBlocks\":[\" 20 \"]}}"), null, 6, null);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of(f.root, other));
        var round = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(f.target, rootProfile), f.mapper).getFirst();
        var plan = FileParseExpectedChildPlanner.originalRepair(f.root, round, f.mapper);
        // Fresh successful repair has provider insertion order. The old successful root was already read from storage.
        var liveRaw = f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\" 10 \"],\"layout\":{\"text\":\" 10 \"}}}");
        var storedRaw = f.mapper.readTree("{\"extractedCandidate\":{\"layout\":{\"text\":\" 10 \"},\"textBlocks\":[\" 10 \"]}}");
        assertThat(CanonicalJson.sha256Hex(liveRaw)).isEqualTo(CanonicalJson.sha256Hex(storedRaw));
        var live = new FileParseUnitSnapshot(72L, f.scope, plan, FileParseUnitSnapshot.State.SUCCEEDED, 11, 2, null,
                liveRaw, CanonicalJson.sha256Hex(liveRaw), List.of(201L, 202L), null, false, 1, null);
        var stored = new FileParseUnitSnapshot(live.unitId(), f.scope, plan, live.state(), 11, 2, null,
                storedRaw, live.resultDigest(), live.createdArtifactIds(), null, false, 1, null);
        when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(stored));
        var projected = new PostQualityProjection(f.mapper).project(rootProfile, Map.of(21L, f.target), Map.of("p1", live, "p2", other));
        var candidate = f.mapper.readTree("{\"items\":[{\"amount\":1000},{\"amount\":2000}]}");
        assertThat(CanonicalJson.sha256Hex(projected.candidates().get(21L))).isEqualTo(CanonicalJson.sha256Hex(candidate));
        ((ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", candidate);
        var group = (ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0");
        group.put("profileVersionId", "32").put("candidateDigest", CanonicalJson.sha256Hex(candidate));
        var selections = group.putArray("selected");
        selections.addObject().put("rootUnitCode", "p1").put("unitCode", plan.unitCode()).put("resultDigest", stored.resultDigest());
        selections.addObject().put("rootUnitCode", "p2").put("unitCode", "p2").put("resultDigest", other.resultDigest());
        f.payload.set("_fileParseTransformExecutions", f.mapper.valueToTree(projected.executions()));
        persistRetry(f);
        return new ObservedRetry(f, stored, candidate);
    }

    private void persistRetry(FileParseQualityProofVerifierTest.Fixture f) {
        var output = new FileParseStageOutputService(f.receipts, new FileParsePayloadJsonCodec(f.mapper), f.mapper)
                .snapshot(7L, 1L, 9L, 41L, 31L, FileParseStageCode.BUSINESS_MATCH, 11, 2,
                        f.mapper.convertValue(f.payload, new tools.jackson.core.type.TypeReference<Map<String, Object>>() { }));
        var failed = new FileParseStageReceiptSnapshot(40L, 7L, 1L, 9L, 101L, FileParseStageCode.BUSINESS_MATCH, 7,
                "business-handler.match", "2", 1, 1, "first-match", FileParseExecutionTarget.IN_PROCESS, null,
                FileParseStageReceiptStatus.FAILED, "input", null, Map.of(), Map.of(), Map.of(), "OCR_PROVIDER_UNAVAILABLE", true,
                null, f.now, f.now, f.now, 1, 10, null, null, null, Map.of(), null);
        f.receipt = new FileParseStageReceiptSnapshot(41L, 7L, 1L, 9L, 101L, FileParseStageCode.BUSINESS_MATCH, 7,
                "business-handler.match", "2", 2, 2, "retry-match", FileParseExecutionTarget.IN_PROCESS, null,
                FileParseStageReceiptStatus.SUCCEEDED, "input", output.payloadDigest(), Map.of(), Map.of(), Map.of(), null, false,
                null, f.now, f.now, f.now, 1, 11, output.payload(), output.payloadDigest(), output.schemaVersion(), output.safeContext(), null);
        when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(failed, f.receipt));
    }

    private record ObservedRetry(FileParseQualityProofVerifierTest.Fixture fixture, FileParseUnitSnapshot child, JsonNode candidate) { }
}
