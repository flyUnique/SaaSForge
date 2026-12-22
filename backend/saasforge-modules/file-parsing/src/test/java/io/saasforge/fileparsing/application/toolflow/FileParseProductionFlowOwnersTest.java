package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionFlowOwnersTest {
    private final FileParseRequestRepository requests=mock(FileParseRequestRepository.class);
    private final FileParseStageReceiptRepository receipts=mock(FileParseStageReceiptRepository.class);
    private record Fixture(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseStageReceiptSnapshot receipt,FileParseRequestSnapshot request) { }
    private Fixture fixture(Long app) {
        var run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.PREPROCESS));
        when(run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
        when(run.activeReceiptId()).thenReturn(40L);when(run.parentJobId()).thenReturn(900L);when(run.ownerGeneration()).thenReturn(7L);
        var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);when(request.profileVersionId()).thenReturn(500L);
        when(request.versionNo()).thenReturn(12L);when(request.currentStageCode()).thenReturn(FileParseStageCode.BUILD_CANDIDATE);
        when(requests.findSnapshotById(7L,app,10L)).thenReturn(Optional.of(request));
        var receipt=mock(FileParseStageReceiptSnapshot.class);when(receipt.receiptId()).thenReturn(40L);when(receipt.tenantId()).thenReturn(7L);when(receipt.sourceAppId()).thenReturn(app);when(receipt.requestId()).thenReturn(10L);
        when(receipt.asyncJobId()).thenReturn(900L);when(receipt.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);when(receipt.processorCode()).thenReturn("flow.preprocess");when(receipt.processorVersion()).thenReturn("1");
        when(receipt.executionTarget()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS);when(receipt.requestGeneration()).thenReturn(7L);
        when(receipts.findById(7L,app,40L)).thenReturn(Optional.of(receipt));return new Fixture(run,receipt,request);
    }
    @Test void historicalOwnerProofUsesTheActualOriginalReceiptRatherThanFabricatingACurrentLease() {
        var owners=new FileParseProductionFlowOwners(requests,receipts);
        for(Long app:List.of(21L,22L))owners.verify(fixture(app).run);
    }
    @Test void historicalGroupStageUsesItsActualTargetDefinitionAndOriginalReceiptInBothApps() {
        var targets=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets.class);
        var owners=new FileParseProductionFlowOwners(requests,receipts,java.util.Optional.of(targets));
        for(long app:List.of(21L,22L))for(boolean rootHost:List.of(true,false)) {
            var f=fixture(app);var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,app,10L);
            when(f.run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,app),10L,FileParseStageCode.CLEAN,31L));
            when(f.run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,600L,null,null));
            when(f.run.planDigest()).thenReturn("a".repeat(64));
            when(f.run.inputPayload()).thenReturn(new FileParseFlowRuntimeRecords.Payload(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"projection\":{\"source\":{\"groupId\":\"31\"}}}"),262144));
            when(f.receipt.stageCode()).thenReturn(FileParseStageCode.CLEAN);when(f.receipt.processorCode()).thenReturn(rootHost?"flow.clean":"builtin.clean");
            var profile=mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);when(profile.profileVersionId()).thenReturn(600L);when(profile.appId()).thenReturn(app);
            var root=mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);when(root.profileVersionId()).thenReturn(500L);
            when(root.stageConfig()).thenReturn(List.of(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN,rootHost?"flow.clean":"builtin.clean","1","native",1,false,java.util.Map.of())));
            var group=mock(io.saasforge.fileparsing.core.workspace.FileParseGroup.class);when(group.groupId()).thenReturn(31L);
            var plan=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);when(plan.digest()).thenReturn("a".repeat(64));when(plan.stageCode()).thenReturn(FileParseStageCode.CLEAN);
            var frozen=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding.class);when(frozen.plan()).thenReturn(plan);
            var stage=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.CLEAN,"flow.clean","1","native",1,false,java.util.Map.of(),null,frozen);
            var selected=new io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets.Target(group,root,profile,profile,stage);
            when(targets.resolve(scope,List.of(31L),500L,FileParseStageCode.CLEAN)).thenReturn(java.util.Map.of(31L,selected));
            owners.verify(f.run);
            when(f.receipt.processorCode()).thenReturn("unrelated.clean");
            assertThatThrownBy(()->owners.verify(f.run)).hasMessage("FLOW_PRODUCTION_OWNER_INVALID");
            when(f.receipt.processorCode()).thenReturn(rootHost?"flow.clean":"builtin.clean");
            when(f.run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null));
            assertThatThrownBy(()->owners.verify(f.run)).hasMessage("FLOW_PRODUCTION_OWNER_INVALID");
        }
    }
    @Test void groupOwnersWithoutTheirActualMetadataResolverCannotAcquireHistoricalAuthority() {
        var f=fixture(21L);when(f.run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,21L),10L,FileParseStageCode.CLEAN,31L));
        assertThatThrownBy(()->new FileParseProductionFlowOwners(requests,receipts).verify(f.run)).hasMessage("FLOW_PRODUCTION_OWNER_INVALID");
    }
    @Test void anotherAppReceiptOrAnUnrelatedDefinitionCannotGrantHistoricalAuthority() {
        var owners=new FileParseProductionFlowOwners(requests,receipts);var f=fixture(21L);
        when(f.receipt.sourceAppId()).thenReturn(22L);
        assertThatThrownBy(()->owners.verify(f.run)).isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_PRODUCTION_OWNER_INVALID");
        when(f.receipt.sourceAppId()).thenReturn(21L);when(f.request.profileVersionId()).thenReturn(501L);
        assertThatThrownBy(()->owners.verify(f.run)).isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_PRODUCTION_OWNER_INVALID");
    }
}
