package io.saasforge.messaging.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobExecutionDispatcher;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncJobMessageHandlerTest {

    private final AsyncJobWorker worker = mock(AsyncJobWorker.class);
    private final AsyncJobMessageHandler handler = new AsyncJobMessageHandler(worker, new tools.jackson.databind.json.JsonMapper(), io.saasforge.messaging.asynctask.MessagingTaskTestTargets.bindings(), null);

    @Test
    void refusesAJobWhosePersistedAppDoesNotMatchTheMessageContext() {
        AsyncJob anotherAppJob = AsyncJob.create(2L, 3L, 9001L, "test-work", "test", "1", Map.of(), 3, Instant.EPOCH);
        when(worker.findById(9001L)).thenReturn(Optional.of(anotherAppJob));

        assertThatThrownBy(() -> handler.handle(envelope("{\"jobId\":\"9001\"}")))
                .isInstanceOf(io.saasforge.messaging.core.MessageException.class);
        org.mockito.Mockito.verify(worker, org.mockito.Mockito.never()).runById(9001L);
    }

    @Test
    void refusesAJobWhosePersistedTenantDoesNotMatchTheMessageContext() {
        AsyncJob anotherTenantJob = AsyncJob.create(4L, 1L, 9001L, "test-work", "test", "1", Map.of(), 3, Instant.EPOCH);
        when(worker.findById(9001L)).thenReturn(Optional.of(anotherTenantJob));

        assertThatThrownBy(() -> handler.handle(envelope("{\"jobId\":\"9001\"}")))
                .isInstanceOf(io.saasforge.messaging.core.MessageException.class);
        org.mockito.Mockito.verify(worker, org.mockito.Mockito.never()).runById(9001L);
    }

    @Test
    void refusesAnotherExistingJobWithTheOriginalMessageKey() {
        var other = AsyncJob.create(2L, 1L, 9002L, "test-work", "test", "2", Map.of(), 3, Instant.EPOCH);
        when(worker.findById(9002L)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> handler.requireProvenance(envelope("{\"jobId\":\"9002\"}")))
                .isInstanceOf(io.saasforge.messaging.core.MessageException.class);
    }

    @Test
    void runsWorkerByIdFromMessagePayload() {
        when(worker.findById(9001L)).thenReturn(Optional.of(AsyncJob.create(2L, 1L, 9001L, "test-work", "test", "1", Map.of(), 3, Instant.EPOCH)));
        assertThat(handler.consumerCode()).isEqualTo("async-job");

        handler.handle(envelope("{\"jobId\":\"9001\"}"));

        verify(worker).runById(9001L);
    }

    @Test
    void dispatchesSpecializedJobsThroughTheirExecutionLane() {
        AsyncJob job = AsyncJob.create(2L, 1L, 9001L, "file-parsing.pipeline", "file-parse", "request-1", Map.of(), 3, Instant.EPOCH);
        AsyncJobExecutionDispatcher dispatcher = mock(AsyncJobExecutionDispatcher.class);
        AtomicReference<Runnable> command = new AtomicReference<>();
        when(worker.findById(9001L)).thenReturn(Optional.of(job));
        when(dispatcher.supportsSpecializedExecution(job)).thenReturn(true);
        when(dispatcher.tryExecute(org.mockito.ArgumentMatchers.eq(job), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    command.set(invocation.getArgument(1));
                    return true;
                });
        AsyncJobMessageHandler specializedHandler = new AsyncJobMessageHandler(worker, new tools.jackson.databind.json.JsonMapper(), io.saasforge.messaging.asynctask.MessagingTaskTestTargets.bindings(), dispatcher);

        specializedHandler.handle(envelope("{\"jobId\":\"9001\"}"));

        verify(dispatcher).tryExecute(org.mockito.ArgumentMatchers.eq(job), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(worker, org.mockito.Mockito.never()).runById(9001L);
        command.get().run();
        verify(worker).runById(9001L);
    }

    private static MessageEnvelope envelope(String payload) {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "message-1",
                "async-job",
                "async-job:9001",
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                Map.of(),
                payload,
                Instant.EPOCH,
                new io.saasforge.messaging.core.MessageTargetReference(io.saasforge.metadata.MetadataOwner.app(1L),103L,101L,102L));
    }
}
