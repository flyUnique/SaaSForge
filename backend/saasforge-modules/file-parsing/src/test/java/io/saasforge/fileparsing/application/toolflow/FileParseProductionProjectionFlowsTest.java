package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionFlows;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageAdmission;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseProductionProjectionFlowsTest {
    private final JsonMapper json = new JsonMapper();
    private final FileParseProductionStageAdmission admission = mock(FileParseProductionStageAdmission.class);
    private final io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry contracts = mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry.class);
    private final FileParseProjectionFrames frames = mock(FileParseProjectionFrames.class);
    private final FileParseFlowStageExecutionPort execution = mock(FileParseFlowStageExecutionPort.class);
    private final FileParseFlowProofVerifier verifier = mock(FileParseFlowProofVerifier.class);
    private static final Instant NOW = Instant.parse("2026-11-01T01:00:00Z");
    private FileParseProductionProjectionFlows service() {
        return new FileParseProductionProjectionFlows(contracts, frames, execution, verifier, json, Clock.fixed(NOW, ZoneOffset.UTC));
    }
    @Test void realGroupEntryRebindsOnlyEffectiveParametersAndReturnsIndependentlyVerifiedProjection() {
        for (Long app : List.of(11L, 12L)) {
            var f = fixture(app);
            var service = service(); var context = service.begin(f.context());
            var output = service.execute(context, f.input());
            assertThat(output.frame()).isEqualTo(f.frame());
            assertThat(CanonicalJson.sha256Hex(output.proof())).isEqualTo(CanonicalJson.sha256Hex(json.valueToTree(f.proof())));
            var captured = org.mockito.ArgumentCaptor.forClass(FileParseFlowStageInvocation.class);
            verify(execution).execute(captured.capture());
            assertThat(captured.getValue().admission()).isSameAs(f.admitted());
            assertThat(captured.getValue().parentJobAttempt()).isEqualTo(3);
            assertThat(captured.getValue().coordinationStop()).isEqualTo(NOW.plusSeconds(2));
            verify(verifier).verify(f.proof().owner(), f.proof());
            org.mockito.Mockito.clearInvocations(admission, frames, execution, verifier);
        }
    }
    @Test void forgedOwnerAndChangedFrozenInputCannotBecomeANativeProjectionOutput() {
        var f = fixture(11L); var other = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 12L), 9L, FileParseStageCode.CLEAN, 21L);
        var foreign = new FileParseFlowProof(1, other, 200L, f.proof().planDigest(), f.proof().inputDigest(), f.proof().outputDigest(), List.of(), List.of(), List.of());
        when(execution.execute(any())).thenReturn(new FileParseFlowStageExecutionPort.Completion(foreign, FileParseToolResult.success(json.createObjectNode().set("projection", f.frame()))));
        assertThatThrownBy(() -> service().execute(service().begin(f.context()), f.input())).hasMessage("FLOW_PROJECTION_COMPLETION_MISMATCH");
        verifyNoInteractions(verifier);
        when(execution.execute(any())).thenReturn(new FileParseFlowStageExecutionPort.Completion(f.proof(), FileParseToolResult.success(json.createObjectNode().set("projection", f.frame()))));
        when(f.admitted().input()).thenReturn(new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE, 31L, null, null), new FileParseFlowRuntimeRecords.Payload(json.createObjectNode(), 20971520)));
        assertThatThrownBy(() -> service().execute(service().begin(f.context()), f.input())).hasMessage("FLOW_PROJECTION_COMPLETION_MISMATCH");
        verifyNoInteractions(verifier);
    }
    @Test void malformedCapturedParentCannotBuildSourcesOrOpenFlows() {
        var f = fixture(11L);
        var context = new FileParseProcessorContext(7L, 11L, 9L, FileParseStageCode.CLEAN, Map.of("stageAttempt", "3"), Map.of());
        assertThatThrownBy(() -> service().execute(context, f.input())).hasMessage("FLOW_PARENT_ATTEMPT_REQUIRED");
        verifyNoInteractions(frames, admission, execution, verifier);
    }
    private Fixture fixture(Long app) {
        org.mockito.Mockito.reset(admission, contracts, frames, execution, verifier);
        var frame = json.readTree("{\"source\":{\"groupId\":\"21\"},\"candidates\":[]}");
        var body = json.createObjectNode().set("projection", frame);
        var plan = mock(FileParseFlowPlan.class); when(plan.digest()).thenReturn("a".repeat(64));
        var binding = mock(FileParseFrozenFlowBinding.class); when(binding.plan()).thenReturn(plan);
        var stage = new StageDefinition(FileParseStageCode.CLEAN, "flow.clean", "1", "local", 1, false, Map.of("flow", Map.of()), null, binding);
        var input = new FileParseQualityFlowProjection.Input(21L, stage, List.of(), Map.of(), List.of(), List.of(), List.of(), List.of());
        var context = new FileParseProcessorContext(7L, app, 9L, FileParseStageCode.CLEAN, Map.of("stageAttempt", 3), Map.of("root", "ordinary"), null, null, 41L);
        var contract = mock(io.saasforge.fileparsing.port.toolflow.FileParseStageContract.class);
        when(contracts.require(FileParseStageCode.CLEAN)).thenReturn(contract);
        when(contract.prepareProjection(any(), eq(21L), any())).thenAnswer(call -> admission.prepareProjection(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        when(contract.finish(any(), any(), any())).thenAnswer(call -> {
            FileParseToolResult actual = call.getArgument(2);
            return io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(Map.of("projection", actual.value().path("projection")));
        });
        var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, app), 9L, FileParseStageCode.CLEAN, 21L);
        var admitted = mock(FileParseFlowAdmission.class);
        when(admitted.owner()).thenReturn(owner); when(admitted.plan()).thenReturn(plan);
        when(admitted.input()).thenReturn(new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE, 31L, null, null), new FileParseFlowRuntimeRecords.Payload(body, 20971520)));
        when(frames.buildStandalone(any(), eq(input))).thenReturn(frame);
        when(admission.prepareProjection(any(), eq(21L), any())).thenAnswer(call -> {
            FileParseProcessorContext actual = call.getArgument(0);
            assertThat(actual.sourceAppId()).isEqualTo(app); assertThat(actual.stageReceiptId()).isEqualTo(41L);
            assertThat(actual.safeParameters()).isEqualTo(stage.safeParameters());
            java.util.function.Supplier<JsonNode> source = call.getArgument(2); assertThat(source.get()).isEqualTo(body);
            return admitted;
        });
        var proof = new FileParseFlowProof(1, owner, 100L + app, plan.digest(), CanonicalJson.sha256Hex(body), CanonicalJson.sha256Hex(body), List.of(), List.of(), List.of());
        var result = FileParseToolResult.success(body);
        when(execution.execute(any())).thenReturn(new FileParseFlowStageExecutionPort.Completion(proof, result));
        var verified = new VerifiedFlowResult(proof, plan, result, body);
        when(verifier.verify(owner, proof)).thenReturn(verified);
        return new Fixture(context, input, admitted, frame, proof);
    }
    private record Fixture(FileParseProcessorContext context, FileParseQualityFlowProjection.Input input, FileParseFlowAdmission admitted,
            JsonNode frame, FileParseFlowProof proof) { }
}
