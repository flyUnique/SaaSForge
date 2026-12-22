package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseDebugFlowRunExecutorTest {
    @Test void freshFlowCasePersistsItsSupervisorBeforeAnyCoordinationOrSynchronousEvaluation() {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE);
        var itemJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.runCase());
        itemJson.put("state","RUNNING");itemJson.put("leaseToken","new-case-token");itemJson.put("leaseUntil",child.debugRun().deadline().toString());
        var item=JSON.treeToValue(itemJson,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase.class);
        var lease=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease(item,child.debugRun().generation());
        var repository=fixture.repository;var run=child.debugRun();
        var owners=mock(FileParseDebugExecutionOwner.class);var parent=mock(AsyncJob.class);
        when(parent.status()).thenReturn(AsyncJobStatus.RUNNING);when(parent.jobId()).thenReturn(run.asyncJobId());when(parent.attempts()).thenReturn(2);
        when(owners.requireParent(parent)).thenReturn(run);when(repository.findRun(run.scope(),run.runId())).thenReturn(Optional.of(run));
        when(repository.pageRunCases(run.scope(),run.runId(),0,100)).thenReturn(List.of(item));
        when(repository.claimCase(any(),any(),any(),org.mockito.ArgumentMatchers.anyLong(),any(),any(),org.mockito.ArgumentMatchers.anyInt())).thenReturn(Optional.of(lease));
        var coordinator=mock(FileParseDebugFlowCoordinator.class);var starter=mock(FileParseDebugRunExecutor.FlowStarter.class);
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),item.runCaseId(),run.generation(),item.attempt(),1,run.deadline(),
                List.of(new FileParseFlowRunRef(child.owner().scope(),child.flowRun().id())));
        when(starter.start(lease,parent)).thenReturn(Optional.of(supervision));
        var replay=mock(FileParseRuleReplayService.class);var compare=mock(FileParseDebugCompareService.class);var outputs=mock(FileParseDebugOutputService.class);
        var evaluation=mock(FileParseDebugEvaluation.class);var transactions=mock(TransactionTemplate.class);
        var resolutions=new java.util.concurrent.atomic.AtomicInteger();
        var executor=new FileParseDebugRunExecutor(repository,mock(AsyncJobRepository.class),owners,replay,compare,outputs,evaluation,transactions,JSON,Clock.fixed(NOW,ZoneOffset.UTC))
                .withFlowExecutionSupplier(()->{
                    resolutions.incrementAndGet();return new FileParseDebugRunExecutor.FlowExecution(coordinator,starter,(finalizeLease,job)->{throw new AssertionError("new frontier cannot finalize");});
                });
        assertThat(resolutions).hasValue(0);
        var result=executor.execute(parent);assertThat(resolutions).hasValue(1);
        assertThat(result.preserveRetryBudget()).isTrue();assertThat(result.resultPayload()).containsEntry("reason","FLOW_NODES");
        verify(starter).start(lease,parent);verifyNoInteractions(coordinator,replay,compare,outputs,evaluation,transactions);
    }

    @Test void finalizationResourceWaitDefersTheActualFinalizeLeaseWithoutANewCaseAttempt() {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE);
        var run=child.debugRun();var repository=fixture.repository;var owners=mock(FileParseDebugExecutionOwner.class);var parent=mock(AsyncJob.class);
        when(parent.status()).thenReturn(AsyncJobStatus.RUNNING);when(parent.jobId()).thenReturn(run.asyncJobId());when(parent.attempts()).thenReturn(2);
        when(owners.requireParent(parent)).thenReturn(run);when(repository.findRun(run.scope(),run.runId())).thenReturn(Optional.of(run));
        when(repository.pageRunCases(run.scope(),run.runId(),0,100)).thenReturn(List.of(child.runCase()));
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),child.runCase().runCaseId(),run.generation(),1,1,run.deadline(),
                List.of(new FileParseFlowRunRef(child.owner().scope(),child.flowRun().id())));
        when(repository.flowSupervision(run.scope(),run.runId(),child.runCase().runCaseId())).thenReturn(Optional.of(supervision));
        var itemJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.runCase());
        itemJson.put("state","RUNNING");itemJson.put("leaseToken","finalize-token");itemJson.put("leaseUntil",NOW.plusSeconds(30).toString());
        var item=JSON.treeToValue(itemJson,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase.class);
        var lease=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease(item,run.generation());
        var coordinator=mock(FileParseDebugFlowCoordinator.class);
        when(coordinator.advance(supervision,parent)).thenReturn(new FileParseDebugFlowCoordinator.Ready(new FileParseDebugRepository.CaseFinalizeLease(lease,2)));
        var replay=mock(FileParseRuleReplayService.class);var compare=mock(FileParseDebugCompareService.class);var outputs=mock(FileParseDebugOutputService.class);
        var evaluation=mock(FileParseDebugEvaluation.class);var transactions=mock(TransactionTemplate.class);
        org.mockito.Mockito.doAnswer(call -> {call.getArgument(0,java.util.function.Consumer.class).accept(mock(org.springframework.transaction.TransactionStatus.class));return null;})
                .when(transactions).executeWithoutResult(any());
        when(repository.deferCase(lease,NOW.plusSeconds(4),NOW)).thenReturn(true);
        var executor=new FileParseDebugRunExecutor(repository,mock(AsyncJobRepository.class),owners,replay,compare,outputs,evaluation,transactions,JSON,Clock.fixed(NOW,ZoneOffset.UTC))
                .withFlowExecution(coordinator,(finalizeLease,job) -> {throw new io.saasforge.fileparsing.application.scheduling.FileParseResourceWait(NOW.plusSeconds(4));});
        var result=executor.execute(parent);
        assertThat(result.preserveRetryBudget()).isTrue();assertThat(result.nextRunAt()).isEqualTo(NOW.plusSeconds(4));
        assertThat(result.resultPayload()).containsEntry("reason","FLOW_FINALIZE_RESOURCE_WAIT");
        verify(repository).deferCase(lease,NOW.plusSeconds(4),NOW);
        verify(repository,never()).claimCase(any(),any(),any(),org.mockito.ArgumentMatchers.anyLong(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
        verifyNoInteractions(replay,compare,outputs,evaluation);
    }

    @Test void finalizerOpeningTheNextFrontierContinuesNodeWaitInsteadOfResourceWait() {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE);
        var run=child.debugRun();var repository=fixture.repository;var owners=mock(FileParseDebugExecutionOwner.class);var parent=mock(AsyncJob.class);
        when(parent.status()).thenReturn(AsyncJobStatus.RUNNING);when(parent.jobId()).thenReturn(run.asyncJobId());when(parent.attempts()).thenReturn(2);
        when(owners.requireParent(parent)).thenReturn(run);when(repository.findRun(run.scope(),run.runId())).thenReturn(Optional.of(run));
        when(repository.pageRunCases(run.scope(),run.runId(),0,100)).thenReturn(List.of(child.runCase()));
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),child.runCase().runCaseId(),run.generation(),1,1,run.deadline(),
                List.of(new FileParseFlowRunRef(child.owner().scope(),child.flowRun().id())));
        var next=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),child.runCase().runCaseId(),run.generation(),1,2,run.deadline(),
                List.of(new FileParseFlowRunRef(child.owner().scope(),1042L)));
        when(repository.flowSupervision(run.scope(),run.runId(),child.runCase().runCaseId())).thenReturn(Optional.of(supervision));
        var itemJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.runCase());itemJson.put("state","RUNNING");
        itemJson.put("leaseToken","finalize-token");itemJson.put("leaseUntil",NOW.plusSeconds(30).toString());
        var item=JSON.treeToValue(itemJson,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase.class);
        var coordinator=mock(FileParseDebugFlowCoordinator.class);
        when(coordinator.advance(supervision,parent)).thenReturn(new FileParseDebugFlowCoordinator.Ready(
                new FileParseDebugRepository.CaseFinalizeLease(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease(item,run.generation()),2)));
        var replay=mock(FileParseRuleReplayService.class);var compare=mock(FileParseDebugCompareService.class);var outputs=mock(FileParseDebugOutputService.class);
        var evaluation=mock(FileParseDebugEvaluation.class);var transactions=mock(TransactionTemplate.class);
        var executor=new FileParseDebugRunExecutor(repository,mock(AsyncJobRepository.class),owners,replay,compare,outputs,evaluation,transactions,JSON,Clock.fixed(NOW,ZoneOffset.UTC))
                .withFlowExecution(coordinator,(finalizeLease,job) -> when(repository.flowSupervision(run.scope(),run.runId(),child.runCase().runCaseId())).thenReturn(Optional.of(next)));
        var result=executor.execute(parent);
        assertThat(result.preserveRetryBudget()).isTrue();assertThat(result.resultPayload()).containsEntry("reason","FLOW_NODES");
        verify(repository,never()).markWaiting(any(),any(),org.mockito.ArgumentMatchers.anyLong(),any());
        verifyNoInteractions(replay,compare,outputs,evaluation,transactions);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value=io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.class,names={"WAITING_NODES","BLOCKED_UNKNOWN","RUNNING","WAITING_RESOURCE"})
    void flowCaseAdvancesItsActualSupervisorWithoutClaimingAnotherAttemptOrCallingSynchronousProviders(
            io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState state) {
        var fixture=new FileParseDebugFlowFixture();
        var child=fixture.child("root-a",HASH,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE);
        var run=child.debugRun();var itemJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.runCase());itemJson.put("state",state.name());
        if(state==io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.RUNNING) {
            itemJson.put("leaseToken","actual-finalize-token");itemJson.put("leaseUntil",NOW.plusSeconds(30).toString());
        }
        if(state==io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState.WAITING_RESOURCE)itemJson.put("nextRunAt",NOW.toString());
        var item=JSON.treeToValue(itemJson,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase.class);var repository=fixture.repository;
        var owners=mock(FileParseDebugExecutionOwner.class);var parent=mock(AsyncJob.class);
        when(parent.status()).thenReturn(AsyncJobStatus.RUNNING);when(parent.jobId()).thenReturn(run.asyncJobId());when(parent.attempts()).thenReturn(2);
        when(owners.requireParent(parent)).thenReturn(run);
        when(repository.findRun(run.scope(),run.runId())).thenReturn(Optional.of(run));
        when(repository.pageRunCases(run.scope(),run.runId(),0,100)).thenReturn(List.of(item));
        var supervision=new FileParseDebugRepository.DebugFlowSupervision(run.scope(),run.runId(),item.runCaseId(),run.generation(),item.attempt(),1,run.deadline(),
                List.of(new FileParseFlowRunRef(child.owner().scope(),child.flowRun().id())));
        when(repository.flowSupervision(run.scope(),run.runId(),item.runCaseId())).thenReturn(Optional.of(supervision));
        var coordinator=mock(FileParseDebugFlowCoordinator.class);
        when(coordinator.advance(supervision,parent)).thenReturn(new FileParseDebugFlowCoordinator.Waiting(supervision,NOW.plusSeconds(2),"NODES"));
        var replay=mock(FileParseRuleReplayService.class);var compare=mock(FileParseDebugCompareService.class);var outputs=mock(FileParseDebugOutputService.class);
        var evaluation=mock(FileParseDebugEvaluation.class);var transactions=mock(TransactionTemplate.class);
        var executor=new FileParseDebugRunExecutor(repository,mock(AsyncJobRepository.class),owners,replay,compare,outputs,evaluation,transactions,JSON,Clock.fixed(NOW,ZoneOffset.UTC))
                .withFlowExecution(coordinator,(lease,job) -> {throw new AssertionError("waiting Flow cannot finalize");});
        var result=executor.execute(parent);
        assertThat(result.nextRunAt()).isEqualTo(NOW.plusSeconds(2));assertThat(result.preserveRetryBudget()).isTrue();
        assertThat(result.resultPayload()).containsEntry("reason","FLOW_NODES");
        verify(coordinator).advance(supervision,parent);
        verify(repository,never()).claimCase(any(),any(),any(),org.mockito.ArgumentMatchers.anyLong(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
        verify(repository,never()).markWaiting(any(),any(),org.mockito.ArgumentMatchers.anyLong(),any());
        verifyNoInteractions(replay,compare,outputs,evaluation,transactions);
    }
}
