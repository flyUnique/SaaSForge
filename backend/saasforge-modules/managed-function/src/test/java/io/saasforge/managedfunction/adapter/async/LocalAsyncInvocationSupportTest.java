package io.saasforge.managedfunction.adapter.async;

import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalAsyncInvocationSupportTest {
    private static final Instant NOW = Instant.parse("2026-10-17T01:00:00Z");
    private static final AsyncJobInvocationLease LEASE = new AsyncJobInvocationLease(7L, 42L, 9001L, 1,
            "inv-1", NOW, NOW.plusSeconds(60));
    private final AsyncJobLocalExecutionUseCase completion = mock(AsyncJobLocalExecutionUseCase.class);
    private final AtomicReference<Runnable> queued = new AtomicReference<>();
    private final LocalAsyncInvocationSupport support = new LocalAsyncInvocationSupport(completion,
            new ManagedFunctionEnvelopeCodec(new JsonMapper()).payloadValidator(), queued::set);

    @Test
    void rejectsUnverifiedExecutionBeforeSchedulingAnyTask() {
        when(completion.prepare(7L, 42L, 9001L, "inv-1")).thenThrow(new IllegalStateException("wrong source app"));
        assertThatThrownBy(() -> support.executeLocalAsync(command(), definition(1024), Map::of))
                .hasMessageContaining("wrong source app");
        assertThat(queued).hasValue(null);
    }

    @Test
    void completionKeepsTheCapturedAttemptAndDoesNotRetryAsFailureWhenRejected() {
        when(completion.prepare(7L, 42L, 9001L, "inv-1")).thenReturn(LEASE);
        doThrow(new IllegalStateException("stale attempt")).when(completion).complete(eq(LEASE), any());
        support.executeLocalAsync(command(), definition(1024), () -> Map.of("ok", true));
        queued.get().run();
        var result = ArgumentCaptor.forClass(AsyncJobResult.class);
        verify(completion, times(1)).complete(eq(LEASE), result.capture());
        assertThat(result.getValue().outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
    }

    @Test
    void validatesActualJsonOutputBytesBeforeCompleting() {
        when(completion.prepare(7L, 42L, 9001L, "inv-1")).thenReturn(LEASE);
        support.executeLocalAsync(command(), definition(40), () -> Map.of("value", "\\".repeat(30)));
        queued.get().run();
        var result = ArgumentCaptor.forClass(AsyncJobResult.class);
        verify(completion).complete(eq(LEASE), result.capture());
        assertThat(result.getValue().outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.getValue().errorMessage()).contains("OUTPUT_TOO_LARGE");
    }

    @Test
    void rejectsMissingAppAndInvocationIdentity() {
        var missingApp = new ManagedFunctionInvokeCommand("demo.echo", InvocationMode.ASYNC, Map.of(), "inv-1",
                "9001", "7", null, null);
        assertThatThrownBy(() -> support.executeLocalAsync(missingApp, definition(100), Map::of))
                .hasMessageContaining("appId");
    }

    @Test
    void createWritebackIsUnsupported() {
        assertThatThrownBy(() -> support.createWriteback(command())).isInstanceOf(UnsupportedOperationException.class);
    }

    private static FunctionDefinition definition(int outputLimit) {
        return new FunctionDefinition("demo.echo", Set.of(InvocationMode.ASYNC), Set.of(ManagedFunctionTransport.LOCAL),
                Duration.ofSeconds(30), 1024, outputLimit, input -> true, output -> true);
    }

    private static ManagedFunctionInvokeCommand command() {
        return new ManagedFunctionInvokeCommand("demo.echo", InvocationMode.ASYNC, Map.of(), "inv-1",
                "9001", "7", "42", null);
    }
}
