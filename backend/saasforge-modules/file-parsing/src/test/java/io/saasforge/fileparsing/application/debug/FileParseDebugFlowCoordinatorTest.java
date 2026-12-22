package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseDebugFlowCoordinatorTest {
    @Test void waitingCaseCoordinatesWithCurrentPhysicalParentAndOriginalCaseSupervision() {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var run=child.debugRun(); var parent=parent(run,2);
        var owners=mock(FileParseDebugExecutionOwner.class);
        when(owners.requireParent(parent)).thenReturn(run);
        var runs=mock(FileParseFlowRunRepository.class);
        when(runs.find(child.lease().node().run())).thenReturn(Optional.of(child.flowRun()));
        var engine=mock(FileParseFlowExecutionService.class);
        when(engine.advanceUntil(any(),any(),any())).thenReturn(new FileParseFlowAdvanceResult.Pending(child.lease().node().run(),NOW.plusSeconds(2),"NODES"));
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),child.runCase().runCaseId(),run.generation(),
                child.runCase().attempt(),1,run.deadline(),List.of(child.lease().node().run()));
        when(fixture.repository.flowSupervision(run.scope(),run.runId(),child.runCase().runCaseId())).thenReturn(Optional.of(supervision));
        var coordinator=new FileParseDebugFlowCoordinator(fixture.repository,owners,runs,engine,Clock.fixed(NOW,ZoneOffset.UTC));
        assertThat(coordinator.advance(supervision,parent)).isInstanceOf(FileParseDebugFlowCoordinator.Waiting.class);
        var captured=ArgumentCaptor.forClass(FlowExecutionAuthority.class);
        verify(engine).advanceUntil(eq(child.lease().node().run()),captured.capture(),eq(NOW.plusSeconds(2)));
        assertThat(captured.getValue().childJobId()).isEqualTo(parent.jobId());
        assertThat(captured.getValue().childJobAttempt()).isEqualTo(2);
        assertThat(captured.getValue().supervisionAttempt()).isEqualTo(1);
        assertThat(captured.getValue().deadline()).isEqualTo(run.deadline());
        var item=new FileParseDebugRecords.RunCase(child.runCase().runCaseId(),run.scope(),run.runId(),0,child.runCase().revisionId(),
                FileParseDebugRecords.CaseState.RUNNING,1,"fresh-finalize-token",NOW.plusSeconds(30),null,null,null,null,null,0,null,null);
        var finalizeLease=new FileParseDebugRepository.CaseFinalizeLease(new FileParseDebugRecords.Lease(item,run.generation()),2);
        when(fixture.repository.flowDrained(supervision)).thenReturn(true);
        when(fixture.repository.resumeCaseFlow(supervision,parent,NOW)).thenReturn(finalizeLease);
        assertThat(((FileParseDebugFlowCoordinator.Ready)coordinator.advance(supervision,parent)).finalizeLease()).isEqualTo(finalizeLease);
    }
    @Test void staleSupervisionIsRejectedBeforeAnyFlowOrProviderWork() {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var parent=parent(child.debugRun(),2); var owners=mock(FileParseDebugExecutionOwner.class);
        when(owners.requireParent(parent)).thenReturn(child.debugRun());
        var runs=mock(FileParseFlowRunRepository.class); var engine=mock(FileParseFlowExecutionService.class);
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(child.debugRun().scope(),child.debugRun().runId(),child.runCase().runCaseId(),0,1,1,
                child.debugRun().deadline(),List.of(new FileParseFlowRunRef(child.owner().scope(),9999L)));
        assertThatThrownBy(() -> new FileParseDebugFlowCoordinator(fixture.repository,owners,runs,engine,Clock.fixed(NOW,ZoneOffset.UTC)).advance(supervision,parent))
                .hasMessage("DEBUG_FLOW_SUPERVISION_CHANGED");
        verifyNoInteractions(runs,engine);
    }
    private static AsyncJob parent(FileParseDebugRecords.Run run,int physicalAttempt) {
        var created=NOW.minusSeconds(1);
        var job=AsyncJob.create(new SubmitAsyncJobCommand(run.scope().tenantId(),run.scope().sourceAppId(),FileParseDebugExecutionOwner.JOB_TYPE,
                FileParseDebugExecutionOwner.BIZ_TYPE,run.runId().toString(),Map.of("runId",run.runId().toString(),"frozenDigest",run.frozenDigest()),3,
                "golden-flow-parent",AsyncJobTriggerMode.SCHEDULED,0,Duration.between(created,run.deadline())),run.asyncJobId(),
                new AsyncJobRequester(PrincipalType.SYS_USER,run.requestedBy()),null,created);
        for(int i=0;i<physicalAttempt;i++)job.markRunning(NOW);
        return job;
    }
}
