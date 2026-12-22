package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.stage.BusinessStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.InputStageContract;
import io.saasforge.fileparsing.adapter.toolflow.stage.RoutingStageContract;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseStageContractTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Test void successfulHostPersistsItsVerifiedProofAfterTheNativeRequiredAction() {
        var contract = mock(io.saasforge.fileparsing.port.toolflow.FileParseStageContract.class);
        when(contract.stageCode()).thenReturn(FileParseStageCode.BUSINESS_VALIDATE);
        var context = context(20L, FileParseStageCode.BUSINESS_VALIDATE);
        var admission = mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission.class);
        var owner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 20L), 9L, FileParseStageCode.BUSINESS_VALIDATE);
        var plan = mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);
        var input = mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot.class);
        when(plan.digest()).thenReturn("a".repeat(64)); when(input.digest()).thenReturn("b".repeat(64));
        when(admission.owner()).thenReturn(owner); when(admission.plan()).thenReturn(plan); when(admission.input()).thenReturn(input);
        when(contract.prepare(context)).thenReturn(admission);
        var output = empty();
        var proof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, owner, 61L, plan.digest(), input.digest(),
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(output.value()), List.of(), List.of(), List.of());
        when(contract.finish(context, proof, output)).thenReturn(FileParseProcessorResult.success(Map.of("validated", true)));
        var host = new io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor(contract,
                value -> new io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort.Completion(proof, output),
                io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder("flow.business-validate", "1", FileParseStageCode.BUSINESS_VALIDATE).build(),
                mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class));
        var result = host.execute(context);
        assertThat(result.safePayload()).containsEntry("validated", true);
        assertThat(JSON.<tools.jackson.databind.JsonNode>valueToTree(result.safePayload().get(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF)))
                .isEqualTo(JSON.valueToTree(proof));
        verify(contract).finish(context, proof, output);
    }


    @Test void independentlyRejectedProofCannotReachTheMandatoryNativeAction() {
        var contract=mock(io.saasforge.fileparsing.port.toolflow.FileParseStageContract.class);
        when(contract.stageCode()).thenReturn(FileParseStageCode.BUSINESS_VALIDATE);
        var context=context(20L,FileParseStageCode.BUSINESS_VALIDATE);
        var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),9L,FileParseStageCode.BUSINESS_VALIDATE);
        var admission=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission.class);
        var plan=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);
        var input=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot.class);
        when(plan.digest()).thenReturn("a".repeat(64));when(input.digest()).thenReturn("b".repeat(64));
        when(admission.owner()).thenReturn(owner);when(admission.plan()).thenReturn(plan);when(admission.input()).thenReturn(input);
        when(contract.prepare(context)).thenReturn(admission);
        var output=empty();
        var proof=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1,owner,61L,plan.digest(),input.digest(),
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(output.value()),List.of(),List.of(),List.of());
        var verifier=mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class);
        when(verifier.verify(owner,proof)).thenThrow(new IllegalArgumentException("FLOW_PROOF_CONTROL_INCOMPLETE"));
        var host=new io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor(contract,
                value->new io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort.Completion(proof,output),
                io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder("flow.business-validate","1",FileParseStageCode.BUSINESS_VALIDATE).build(),verifier);
        assertThatThrownBy(()->host.execute(context)).hasMessage("FLOW_PROOF_CONTROL_INCOMPLETE");
        verify(contract,never()).finish(any(),any(),any());
    }


    @Test void aContextWithoutACapturedPhysicalParentCannotPrepareOrInvokeTheFlowHost() {
        var contract=mock(io.saasforge.fileparsing.port.toolflow.FileParseStageContract.class);
        when(contract.stageCode()).thenReturn(FileParseStageCode.BUSINESS_VALIDATE);
        var original=context(20L,FileParseStageCode.BUSINESS_VALIDATE);
        var missing=new FileParseProcessorContext(original.tenantId(),original.sourceAppId(),original.requestId(),original.stageCode(),
                Map.of(),original.safeParameters(),original.workspace(),original.workspaceWriter(),original.stageReceiptId());
        var execution=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort.class);
        var host=new io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor(contract,execution,
                io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder("flow.business-validate","1",FileParseStageCode.BUSINESS_VALIDATE).build(),
                mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class));
        assertThatThrownBy(()->host.execute(missing)).hasMessage("FLOW_PARENT_ATTEMPT_REQUIRED");
        verify(contract,never()).prepare(any());verify(execution,never()).execute(any());
    }

    @Test void emptyAuxiliaryGraphCannotBypassInputOrRoutingGuards() {
        for (var stage : List.of(FileParseStageCode.INPUT_VALIDATE, FileParseStageCode.ROUTE)) {
            var action = action(stage);
            when(action.execute(any())).thenThrow(new IllegalArgumentException("mandatory guard"));
            var admission = mock(FileParseFlowStageAdmissionPort.class);
            io.saasforge.fileparsing.port.toolflow.FileParseStageContract contract = stage == FileParseStageCode.INPUT_VALIDATE
                    ? new InputStageContract(admission, action) : new RoutingStageContract(admission, action);
            assertThatThrownBy(() -> contract.finish(context(20L, stage), null, empty()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("mandatory guard");
            verify(action).execute(any());
        }
    }

    @Test void auxiliaryOutputCannotReplaceTrustedCandidateAndFormalBusinessActionRunsOnce() {
        for (var stage : List.of(FileParseStageCode.BUSINESS_MATCH, FileParseStageCode.BUSINESS_VALIDATE)) {
            var action = action(stage);
            when(action.execute(any())).thenAnswer(call -> {
                FileParseProcessorContext supplied = call.getArgument(0);
                assertThat(supplied.safeInputs().get("candidate")).isEqualTo(Map.of("amount", 10));
                assertThat(JSON.valueToTree(supplied.safeInputs().get("flowAuxiliary")).toString())
                        .isEqualTo("{\"candidate\":{\"amount\":999}}");
                return FileParseProcessorResult.success(supplied.safeInputs());
            });
            var contract = new BusinessStageContract(stage, mock(FileParseFlowStageAdmissionPort.class), action);
            contract.finish(context(20L, stage), null,
                    FileParseToolResult.success(JSON.readTree("{\"candidate\":{\"amount\":999}}")));
            verify(action).execute(any());
        }
    }

    @Test void bothAppsKeepExplicitScopeAndCrossAppWorkspaceIsRejectedBeforeAdmission() {
        var admission = mock(FileParseFlowStageAdmissionPort.class);
        var action = action(FileParseStageCode.INPUT_VALIDATE);
        var contract = new InputStageContract(admission, action);
        for (long app : List.of(10L, 20L)) {
            var context = context(app, FileParseStageCode.INPUT_VALIDATE);
            contract.prepare(context);
            verify(admission).prepare(context);
        }
        var wrong = context(30L, FileParseStageCode.INPUT_VALIDATE);
        when(wrong.requireWorkspace().request().sourceAppId()).thenReturn(20L);
        assertThatThrownBy(() -> contract.prepare(wrong)).hasMessageContaining("scope");
        verify(admission, never()).prepare(wrong);
        assertThatThrownBy(() -> contract.prepare(new FileParseProcessorContext(7L, 20L, 9L,
                FileParseStageCode.INPUT_VALIDATE, Map.of()))).hasMessageContaining("workspace");
    }

    @Test void registryRejectsDuplicateOrMissingStageContracts() {
        var contract = new InputStageContract(mock(FileParseFlowStageAdmissionPort.class), action(FileParseStageCode.INPUT_VALIDATE));
        assertThatThrownBy(() -> new FileParseStageContractRegistry(List.of(contract, contract)))
                .hasMessageContaining("duplicate");
        var registry = new FileParseStageContractRegistry(List.of(contract));
        assertThat(registry.require(FileParseStageCode.INPUT_VALIDATE)).isSameAs(contract);
        assertThatThrownBy(() -> registry.require(FileParseStageCode.EXTRACT)).hasMessageContaining("unavailable");
    }

    @Test void mandatoryPolicyComesFromContractConfigurationAndCannotBeReplacedByGraphOutput() {
        var action = action(FileParseStageCode.ROUTE);
        when(action.execute(any())).thenAnswer(call -> {
            FileParseProcessorContext supplied = call.getArgument(0);
            assertThat(supplied.safeParameters()).containsOnlyKeys("routes");
            assertThat(supplied.safeParameters().get("routes")).isEqualTo(List.of("frozen-route"));
            return FileParseProcessorResult.success(supplied.safeInputs());
        });
        var original = context(20L, FileParseStageCode.ROUTE);
        var configured = new FileParseProcessorContext(original.tenantId(), original.sourceAppId(), original.requestId(),
                original.stageCode(), original.safeInputs(), Map.of("flow", Map.of(), "contract", Map.of("routes", List.of("frozen-route"))),
                original.workspace(), original.workspaceWriter(), original.stageReceiptId());
        new RoutingStageContract(mock(FileParseFlowStageAdmissionPort.class), action).finish(configured, null,
                FileParseToolResult.success(JSON.readTree("{\"routes\":[\"forged-route\"]}")));
        verify(action).execute(any());
    }

    @Test void hostPreservesPendingAndDoesNotRunMandatoryCompletionBeforeChildrenFinish() {
        var contract = mock(io.saasforge.fileparsing.port.toolflow.FileParseStageContract.class);
        when(contract.stageCode()).thenReturn(FileParseStageCode.BUSINESS_VALIDATE);
        var original=context(20L,FileParseStageCode.BUSINESS_VALIDATE);
        var stop=java.time.Instant.parse("2026-10-30T11:00:00Z");
        var inputs=new java.util.LinkedHashMap<String,Object>(original.safeInputs());inputs.put("_fileParseFlowTickDeadline",stop.toString());
        var context=new FileParseProcessorContext(original.tenantId(),original.sourceAppId(),original.requestId(),original.stageCode(),inputs,original.safeParameters(),original.workspace(),original.workspaceWriter(),original.stageReceiptId());
        var captured=new java.util.concurrent.atomic.AtomicReference<java.time.Instant>();
        var admission = mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission.class);
        when(contract.prepare(context)).thenReturn(admission);
        var ref = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 20L), 61L);
        var pending = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending(
                java.time.Instant.parse("2026-10-30T12:00:00Z"), "NODES", List.of(ref));
        var host = new io.saasforge.fileparsing.application.toolflow.stage.FileParseToolFlowHostProcessor(contract,
                value -> {captured.set(value.coordinationStop());throw pending;}, io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor
                        .builder("flow.business-validate", "1", FileParseStageCode.BUSINESS_VALIDATE).build(),
                mock(io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class));
        assertThatThrownBy(() -> host.execute(context)).isSameAs(pending);
        assertThat(captured.get()).isEqualTo(stop);
        verify(contract, never()).finish(any(), any(), any());
        assertThat(host.allowedTargets()).containsExactly(io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS);
    }

    @Test void unknownMandatoryConfigurationIsRejectedBeforeOpeningAnyGraph() {
        var admission = mock(FileParseFlowStageAdmissionPort.class);
        var contract = new InputStageContract(admission, action(FileParseStageCode.INPUT_VALIDATE));
        var original = context(20L, FileParseStageCode.INPUT_VALIDATE);
        var invalid = new FileParseProcessorContext(7L, 20L, 9L, original.stageCode(), original.safeInputs(),
                Map.of("contract", Map.of("unregisteredSetting", true)), original.workspace(), original.workspaceWriter(), 51L);
        assertThatThrownBy(() -> contract.prepare(invalid)).hasMessageContaining("PARAMETERS_INVALID");
        verify(admission, never()).prepare(any());
    }

    @Test void initializeAndRoutingCannotCompleteWithMissingOrUnconfirmedNativeGroups() {
        for (var stage : List.of(FileParseStageCode.INITIALIZE, FileParseStageCode.ROUTE)) {
            var action = action(stage);
            io.saasforge.fileparsing.port.toolflow.FileParseStageContract contract = stage == FileParseStageCode.INITIALIZE
                    ? new io.saasforge.fileparsing.adapter.toolflow.stage.InitializationStageContract(mock(FileParseFlowStageAdmissionPort.class), action)
                    : new RoutingStageContract(mock(FileParseFlowStageAdmissionPort.class), action);
            var context = context(20L, stage);
            var groups = context.workspace().groups();
            when(context.workspace().groups()).thenReturn(List.of());
            assertThatThrownBy(() -> contract.finish(context, null, empty())).hasMessageContaining("GROUP_ADMISSION");
            when(context.workspace().groups()).thenReturn(groups);
            when(groups.getFirst().state()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseGroupState.DRAFT);
            assertThatThrownBy(() -> contract.finish(context, null, empty())).hasMessageContaining("GROUP_ADMISSION");
            verify(action, never()).execute(any());
        }
    }

    private static FileParseToolResult empty() { return FileParseToolResult.success(JSON.createObjectNode()); }
    private static FileParseStageProcessor action(FileParseStageCode stage) {
        var action = mock(FileParseStageProcessor.class);
        when(action.stageCode()).thenReturn(stage);
        when(action.descriptor()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder("test.required", "1", stage).build());
        return action;
    }
    private static FileParseProcessorContext context(long app, FileParseStageCode stage) {
        var workspace = mock(FileParseStageWorkspaceView.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(app); when(request.requestId()).thenReturn(9L);
        when(workspace.request()).thenReturn(request);
        var group = mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);
        when(group.tenantId()).thenReturn(7L); when(group.sourceAppId()).thenReturn(app); when(group.requestId()).thenReturn(9L);
        when(group.groupId()).thenReturn(41L); when(group.state()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
        when(workspace.groups()).thenReturn(List.of(group));
        return new FileParseProcessorContext(7L, app, 9L, stage, Map.of("candidate", Map.of("amount", 10), "stageAttempt", 1), Map.of(),
                workspace, mock(FileParseWorkspaceWriter.class), 51L);
    }
}
