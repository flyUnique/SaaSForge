package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowCallIdentity;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseFlowNativeOutcomeTest {
    static final String HASH = "a".repeat(64);
    static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    static final FileParseFlowScope SCOPE = new FileParseFlowScope(7L,11L);
    static FileParseFlowNodeLease lease(long node,long attempt) {
        var authority = new FlowExecutionAuthority(4,1,41L,1,NOW.plusSeconds(600),42L,1,null,null,HASH,HASH,NOW.plusSeconds(60));
        return new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(SCOPE,21L),node),attempt,1,authority,"actual-token","async-job:42/attempt:1");
    }
    static NativeCallPlan plan() {
        return new NativeCallPlan("AI_INVOCATION","test.provider","1",HASH,HASH,"recognition",1,NOW.plusSeconds(60));
    }
    static FileParseFlowRuntimeRecords.NativeReference reference() {
        return new FileParseFlowRuntimeRecords.NativeReference("AI_INVOCATION",501L,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"recognition:1",HASH);
    }

    @Test void callIdentitySeparatesToolsAttemptsOwnersAndNativeInputs() {
        var owner = new FileParseFlowOwner.StageOwner(SCOPE,51L,FileParseStageCode.EXTRACT);
        String first = FileParseFlowCallIdentity.of(owner,lease(31,61),plan());
        assertThat(first).isNotEqualTo(FileParseFlowCallIdentity.of(owner,lease(32,61),plan()));
        assertThat(first).isNotEqualTo(FileParseFlowCallIdentity.of(owner,lease(31,62),plan()));
        assertThat(first).isNotEqualTo(FileParseFlowCallIdentity.of(new FileParseFlowOwner.StageOwner(SCOPE,52L,FileParseStageCode.EXTRACT),lease(31,61),plan()));
        var changedInput = new NativeCallPlan("AI_INVOCATION","test.provider","1",HASH,"b".repeat(64),"recognition",1,NOW.plusSeconds(60));
        assertThat(first).isNotEqualTo(FileParseFlowCallIdentity.of(owner,lease(31,61),changedInput));
        assertThat(first).isEqualTo(FileParseFlowCallIdentity.of(owner,lease(31,61),plan()));
    }

    @Test void uncertainNativeCallIsInspectedAfterRestartAndNeverDispatchedTwice() {
        var repository = mock(FileParseFlowNativeCallRepository.class);
        var operation = mock(NativeCallOperation.class);
        var ref = reference(); var lease = lease(31,61); var plan = plan();
        when(repository.reserve(lease,plan,operation))
                .thenReturn(new FileParseFlowNativeCallRepository.Reservation(ref,plan,"flow-call:fixture",true))
                .thenReturn(new FileParseFlowNativeCallRepository.Reservation(ref,plan,"flow-call:fixture",false));
        when(operation.dispatch(ref,plan)).thenThrow(new IllegalStateException("response lost"));
        when(operation.lookup(ref,plan)).thenReturn(new NativeCallOutcome.Unknown(ref,"NATIVE_RESPONSE_UNCONFIRMED"));
        assertThat(new FileParseFlowNativeCallService(repository).execute(lease,plan,operation)).isInstanceOf(NativeCallOutcome.Unknown.class);
        assertThat(new FileParseFlowNativeCallService(repository).execute(lease,plan,operation)).isInstanceOf(NativeCallOutcome.Unknown.class);
        verify(operation,times(1)).dispatch(ref,plan);
        verify(repository,times(2)).observe(any(),any(),any());
    }

    @Test void nativeKnownReturnSurvivesAFailedFlowObservationAndIsReusedOnRestart() {
        var repository = mock(FileParseFlowNativeCallRepository.class);
        var operation = mock(NativeCallOperation.class);
        var ref = reference(); var lease = lease(31,61); var plan = plan();
        when(repository.reserve(lease,plan,operation)).thenReturn(new FileParseFlowNativeCallRepository.Reservation(ref,plan,"flow-call:fixture",true))
                .thenReturn(new FileParseFlowNativeCallRepository.Reservation(ref,plan,"flow-call:fixture",false));
        var returned = new NativeCallOutcome.KnownReturned(ref,new JsonMapper().readTree("{\"nativeReceipt\":\"retained\"}"));
        when(operation.dispatch(ref,plan)).thenReturn(returned);
        when(operation.lookup(ref,plan)).thenReturn(returned);
        org.mockito.Mockito.doThrow(new IllegalStateException("controlled acceptance transaction failure"))
                .doNothing().when(repository).observe(any(),any(),any());
        assertThatThrownBy(() -> new FileParseFlowNativeCallService(repository).execute(lease,plan,operation))
                .hasMessage("controlled acceptance transaction failure");
        assertThat(new FileParseFlowNativeCallService(repository).execute(lease,plan,operation)).isEqualTo(returned);
        verify(operation,times(1)).dispatch(ref,plan);
    }
    @Test void theNativeReservationCommitsBeforeTheBoundedExecutorCanTimeOut() {
        var repository=mock(FileParseFlowNativeCallRepository.class);var operation=mock(NativeCallOperation.class);
        var lease=lease(31,61);var plan=plan();var ref=reference();
        when(repository.reserve(lease,plan,operation)).thenReturn(new FileParseFlowNativeCallRepository.Reservation(ref,plan,"flow-call:timeout",true));
        when(operation.lookup(ref,plan)).thenReturn(new NativeCallOutcome.Unknown(ref,"NATIVE_OUTCOME_UNCONFIRMED"));
        var result=new FileParseFlowNativeCallService(repository).execute(lease,plan,operation,(deadline,dispatch) -> {
            verify(repository).reserve(lease,plan,operation);assertThat(deadline).isEqualTo(plan.deadline());
            throw new IllegalStateException("controlled shared executor timeout");
        });
        assertThat(result).isInstanceOf(NativeCallOutcome.Unknown.class);
        verify(operation,org.mockito.Mockito.never()).dispatch(any(),any());verify(repository).observe(any(),any(),any());
    }
}
