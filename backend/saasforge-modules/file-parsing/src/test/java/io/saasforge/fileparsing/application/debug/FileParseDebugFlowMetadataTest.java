package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseDebugFlowMetadataTest {
    @Test void bothAppsResolveOnlyTheirActualFrozenSideAndRootBeforeAnInvocationExists() {
        for(Long app:List.of(21L,22L)) {
            var f=new FileParseDebugFlowFixture();var child=f.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseStageCode.EXTRACT,app);
            var selected=f.owners.metadata(child.flowRun());
            assertThat(selected.plan().target().appId()).isEqualTo(app);assertThat(selected.root().rootCode()).isEqualTo("root-a");
            verifyNoInteractions(f.authority);
        }
    }
    @Test void retainedSuccessfulProofMetadataNeedsNoExpiredExecutionLeaseAndGrantsNoAuthority() {
        for(Long app:List.of(21L,22L)) {
            var f=new FileParseDebugFlowFixture();var child=f.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseStageCode.EXTRACT,app);
            var flow=spy(child.flowRun());when(flow.state()).thenReturn(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState.SUCCEEDED);
            var reader=new io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter(f.authority,f.repository,f.authorization,
                    java.time.Clock.fixed(FileParseDebugCasePlanTest.NOW.plusSeconds(120),java.time.ZoneOffset.UTC));
            assertThat(reader.metadataForProof(flow).plan().target().appId()).isEqualTo(app);
            assertThatThrownBy(()->reader.metadata(flow)).hasMessage("DEBUG_FLOW_PLAN_MISMATCH");
            when(flow.parentJobId()).thenReturn(999L);
            assertThatThrownBy(()->reader.metadataForProof(flow)).hasMessage("DEBUG_FLOW_PLAN_MISMATCH");
            verifyNoInteractions(f.authority);
        }
    }
    @Test void changedGenerationParentSnapshotReceiptAndDeadlineCannotSupplyMetadataBindings() {
        for(String drift:List.of("generation","parent","snapshot","receipt","deadline")) {
            var f=new FileParseDebugFlowFixture();var child=f.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);var flow=spy(child.flowRun());
            switch(drift) {
                case "generation"->when(flow.ownerGeneration()).thenReturn(999L);
                case "parent"->when(flow.parentJobId()).thenReturn(999L);
                case "snapshot"->when(flow.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:100","b".repeat(64)));
                case "receipt"->when(flow.activeReceiptId()).thenReturn(999L);
                case "deadline"->when(flow.deadline()).thenReturn(child.debugRun().deadline().plusSeconds(1));
                default->throw new AssertionError();
            }
            assertThatThrownBy(()->f.owners.metadata(flow)).hasMessage("DEBUG_FLOW_PLAN_MISMATCH");
            verifyNoInteractions(f.authorization,f.authority);
        }
    }
    @Test void missingNativeRunOrCaseCannotBeRecoveredFromClientOrOtherApplicationCoordinates() {
        for(boolean missingRun:List.of(true,false)) {
            var f=new FileParseDebugFlowFixture();var child=f.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
            if(missingRun)when(f.repository.findRun(child.debugRun().scope(),100L)).thenReturn(Optional.empty());
            else when(f.repository.pageRunCases(child.debugRun().scope(),100L,0,100)).thenReturn(List.of());
            assertThatThrownBy(()->f.owners.metadata(child.flowRun())).hasMessage("DEBUG_FLOW_PLAN_MISMATCH");
            verifyNoInteractions(f.authorization,f.authority);
        }
    }
}
