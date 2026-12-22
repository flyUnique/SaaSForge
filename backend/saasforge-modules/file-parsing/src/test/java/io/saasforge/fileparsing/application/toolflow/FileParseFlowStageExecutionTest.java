package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExecution;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class FileParseFlowStageExecutionTest {
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    private final FileParseFlowScope scope=new FileParseFlowScope(7L,10L);
    private final FileParseFlowRunRef ref=new FileParseFlowRunRef(scope,1000L);
    private final FileParseFlowOwner owner=new FileParseFlowOwner.StageOwner(scope,100L,FileParseStageCode.EXTRACT);
    private final FileParseFlowAdmission admission=mock(FileParseFlowAdmission.class);
    private final FileParseFlowExecutionService execution=mock(FileParseFlowExecutionService.class);
    private final io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository runs=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class);
    private final AsyncJobRepository jobs=mock(AsyncJobRepository.class);
    private final FileParseFlowProofVerifier proofs=mock(FileParseFlowProofVerifier.class);
    private final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
    private final AsyncJob job=mock(AsyncJob.class);
    FileParseFlowStageExecutionTest() {
        var window=new FileParseFlowExecutionWindow(7,900L,400L,1,NOW.plusSeconds(60),null,null,"async-job:900");
        var plan=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan.class);
        var input=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot.class);
        when(plan.digest()).thenReturn("a".repeat(64));when(input.digest()).thenReturn("b".repeat(64));
        when(admission.owner()).thenReturn(owner);when(admission.window()).thenReturn(window);when(admission.plan()).thenReturn(plan);when(admission.input()).thenReturn(input);

        when(run.id()).thenReturn(1000L);when(run.owner()).thenReturn(owner);when(run.ownerGeneration()).thenReturn(7L);when(run.parentJobId()).thenReturn(900L);when(run.activeReceiptId()).thenReturn(400L);
        when(run.executionWindowNo()).thenReturn(1);when(run.generation()).thenReturn(1L);when(run.deadline()).thenReturn(window.deadline());
        when(run.planDigest()).thenReturn("a".repeat(64));when(run.inputDigest()).thenReturn("b".repeat(64));
        when(execution.open(admission)).thenReturn(ref);when(runs.find(ref)).thenReturn(Optional.of(run));
        when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(10L);when(job.jobId()).thenReturn(900L);
        when(job.executionScope()).thenReturn(ExecutionScope.APP);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(2);
        when(jobs.findById(7L,10L,900L)).thenReturn(Optional.of(job));
    }
    private FileParseFlowStageExecution service() {return new FileParseFlowStageExecution(execution,runs,jobs,proofs,Clock.fixed(NOW,ZoneOffset.UTC));}
    @Test void physicalAttemptIsCapturedIndependentlyOfTheLogicalWindowAndPendingRemainsOwned() {
        when(execution.advance(eq(ref),any())).thenReturn(new FileParseFlowAdvanceResult.Pending(ref,NOW.plusSeconds(2),"NODES"));
        assertThatThrownBy(()->service().execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,2))).isInstanceOfSatisfying(FileParseFlowPending.class,pending->{
            assertThat(pending.flows()).containsExactly(ref);assertThat(pending.reason()).isEqualTo("NODES");});
        var authority=ArgumentCaptor.forClass(FlowExecutionAuthority.class);verify(execution).advance(eq(ref),authority.capture());
        assertThat(authority.getValue().executionWindowNo()).isEqualTo(1);assertThat(authority.getValue().childJobAttempt()).isEqualTo(2);
    }
    @Test void aDifferentPhysicalClaimCannotOpenOrCoordinateTheOriginalAdmission() {
        when(job.attempts()).thenReturn(3);
        assertThatThrownBy(()->service().execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,2))).hasMessage("FLOW_PARENT_EXECUTION_STALE");
        verify(execution,never()).open(any());verify(proofs,never()).prove(any(),any());
    }
    @Test void aCompletedControlTickStillNeedsCurrentParentAndIndependentlyReconstructedProof() {
        var value=io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode();
        when(execution.advance(eq(ref),any())).thenAnswer(call->{when(job.attempts()).thenReturn(3);
            return new FileParseFlowAdvanceResult.Complete(ref,new FileParseFlowRuntimeRecords.Payload(value,262144));});
        assertThatThrownBy(()->service().execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,2))).hasMessage("FLOW_PARENT_EXECUTION_STALE");
        verify(proofs,never()).prove(any(),any());
    }
    @Test void completionReturnsTheIndependentProofAndAcceptedOutputAfterTheFinalParentCheck() {
        var value=io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode();
        when(execution.advance(eq(ref),any())).thenReturn(new FileParseFlowAdvanceResult.Complete(ref,new FileParseFlowRuntimeRecords.Payload(value,262144)));
        var verified=mock(io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult.class);
        var proof=mock(io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof.class);
        var output=io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(value);
        when(verified.proof()).thenReturn(proof);when(verified.result()).thenReturn(output);when(proofs.prove(owner,ref)).thenReturn(verified);
        var completed=service().execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,2));
        assertThat(completed.proof()).isSameAs(proof);assertThat(completed.output()).isSameAs(output);
    }

    @Test void severalNativeRootsCanUseOneCapturedCoordinationStop() {
        var stop=NOW.plusMillis(100);
        when(execution.advanceUntil(eq(ref),any(),eq(stop))).thenReturn(new FileParseFlowAdvanceResult.Pending(ref,NOW.plusSeconds(2),"CONTROL"));
        assertThatThrownBy(()->service().execute(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation(admission,2,stop)))
                .isInstanceOf(FileParseFlowPending.class);
        verify(execution).advanceUntil(eq(ref),any(),eq(stop));verify(execution,never()).advance(any(),any());
    }

}
