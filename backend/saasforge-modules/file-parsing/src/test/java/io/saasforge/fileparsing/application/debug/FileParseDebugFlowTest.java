package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.SCOPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugFlowTest extends FileParseDebugFlowFixture {
    @Test void childSelectsItsActualFrozenSideAndRootWhileTheCaseHasNoParentLease() {
        var child=child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        when(authority.requireCurrent(child.lease())).thenReturn(child);
        assertThat(owners.requireFlowChild(child.lease())).isEqualTo(child);
        var wrongRoot=child("another-root",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        when(authority.requireCurrent(wrongRoot.lease())).thenReturn(wrongRoot);
        assertThatThrownBy(() -> owners.requireFlowChild(wrongRoot.lease())).hasMessageContaining("DEBUG_FLOW_PLAN");
        var wrongPlan=child("root-a","b".repeat(64),FileParseDebugRecords.Mode.PARSE_COMPARE);
        when(authority.requireCurrent(wrongPlan.lease())).thenReturn(wrongPlan);
        assertThatThrownBy(() -> owners.requireFlowChild(wrongPlan.lease())).hasMessageContaining("DEBUG_FLOW_PLAN");
    }
    @Test void replayOwnerCannotEnterTheProviderPath() {
        var child=child("root-a",HASH,FileParseDebugRecords.Mode.RULE_REPLAY);
        when(authority.requireCurrent(child.lease())).thenReturn(child);
        assertThat(owners.requireFlowChild(child.lease())).isEqualTo(child);
        assertThatThrownBy(() -> owners.requireProvider(child.lease())).hasMessage("RULE_REPLAY forbids provider calls");
    }
    @Test void actualPreclaimFactsQualifyTheFrozenRootAndReplayStillCannotAcquireProviderAuthority() {
        var child=child("root-a",HASH,FileParseDebugRecords.Mode.RULE_REPLAY);
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
        when(node.scope()).thenReturn(child.owner().scope()); when(node.flowRunId()).thenReturn(child.flowRun().id());
        when(node.currentJobId()).thenReturn(child.lease().authority().childJobId());
        var facts=new io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim(child.flowRun(),node,child.debugRun(),child.runCase(),
                child.lease().authority().childJobId(),1,"async-job:"+child.lease().authority().childJobId()+"/attempt:1");
        var job=mock(io.saasforge.asynctask.core.AsyncJob.class);
        when(authority.requirePreclaim(child.lease().node(),job)).thenReturn(facts);
        assertThat(owners.requirePreclaim(child.lease().node(),job)).isEqualTo(facts);
        assertThatThrownBy(() -> owners.requireProviderPreclaim(child.lease().node(),job)).hasMessage("RULE_REPLAY forbids provider calls");
    }
}
