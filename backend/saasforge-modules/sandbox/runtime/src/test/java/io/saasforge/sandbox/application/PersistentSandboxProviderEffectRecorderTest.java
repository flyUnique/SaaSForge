package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersistentSandboxProviderEffectRecorderTest {
    @Test void revokedNativeParentStopsEachNewIoPhaseBeforeTheEffectAdvanceIsRecorded() {
        var scope=new SandboxRuntimeScope(7L,10L);var now=Instant.parse("2026-10-31T00:00:00Z");
        var operation=SandboxOperation.pending(104L,scope,100L,SandboxOperationType.FILE_READ,"sha256:"+"a".repeat(64),"actual",now);
        operation.recordOrigin(new SandboxOperationOrigin("SYSTEM",null,"sandbox-execution:300","NATIVE_EXECUTION"));
        var operations=mock(SandboxOperationRepository.class);when(operations.findById(scope,104L)).thenReturn(Optional.of(operation));
        var guard=mock(SandboxNativeDispatchGuard.class);doThrow(new SandboxLeaseLostException("SANDBOX_NATIVE_DISPATCH_REVOKED")).when(guard).requireDispatch(any(),any(),any());
        var recorder=new PersistentSandboxProviderEffectRecorder(operations,scope,104L,Clock.fixed(now,ZoneOffset.UTC),guard);
        assertThatThrownBy(() -> recorder.advance(0,SandboxProviderEffectPhase.CONTROL_PLANE_PENDING,null)).hasMessageContaining("SANDBOX_NATIVE_DISPATCH_REVOKED");
        verify(operations,never()).advanceProviderEffect(any(),any(),anyLong(),any(),any(),any(),any());
    }
}
