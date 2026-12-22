package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.trigger.CompositeAsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobRepository;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AsyncJobTriggerCapabilityTest {
    @Test
    void scheduledPollingIsARealCapabilityAndAnInstalledMqBridgePublishesExactlyItsOwnMode() {
        var repository = new io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository();
        var published = new java.util.ArrayList<AsyncJob>();
        var mq = new io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger(published::add);
        var scheduled = io.saasforge.asynctask.port.AsyncJobTrigger.scheduled();
        var composite = new CompositeAsyncJobTrigger(List.of(scheduled, mq));
        var ids = new java.util.concurrent.atomic.AtomicLong(40);
        var service = new AsyncJobService(repository, ids::incrementAndGet, Clock.systemUTC(), composite);
        var pollingJob = service.submit(new SubmitAsyncJobCommand(11L, 21L, "work", "resource", "31", Map.of(), 1));
        org.assertj.core.api.Assertions.assertThat(repository.findById(11L, 21L, pollingJob.jobId())).isPresent();
        org.assertj.core.api.Assertions.assertThat(published).isEmpty();
        var mqJob = service.submit(new SubmitAsyncJobCommand(11L, 21L, "work", "resource", "32", Map.of(),
                1, "mq", AsyncJobTriggerMode.MQ, 0, null));
        org.assertj.core.api.Assertions.assertThat(published).containsExactly(mqJob);
        org.assertj.core.api.Assertions.assertThat(scheduled.supports(AsyncJobTriggerMode.MQ)).isFalse();
        org.assertj.core.api.Assertions.assertThat(mq.supports(AsyncJobTriggerMode.SCHEDULED)).isFalse();
        org.assertj.core.api.Assertions.assertThat(io.saasforge.asynctask.port.AsyncJobTrigger.manual()
                .supports(AsyncJobTriggerMode.MANUAL)).isTrue();
        org.assertj.core.api.Assertions.assertThat(new CompositeAsyncJobTrigger(List.of()).supports(AsyncJobTriggerMode.MQ)).isFalse();
    }

    @Test
    void missingMqBridgeRejectsSubmissionBeforeAnyPersistenceOrIdAllocation() {
        var repository = mock(AsyncJobRepository.class);
        var ids = mock(java.util.function.Supplier.class);
        org.mockito.Mockito.when(ids.get()).thenReturn(41L);
        @SuppressWarnings("unchecked")
        var service = new AsyncJobService(repository, ids, Clock.systemUTC(), new CompositeAsyncJobTrigger(List.of(io.saasforge.asynctask.port.AsyncJobTrigger.scheduled())));
        var command = new SubmitAsyncJobCommand(11L, 21L, "work", "resource", "31", Map.of(),
                1, "submission", AsyncJobTriggerMode.MQ, 0, null);
        assertThatThrownBy(() -> service.submit(command, AsyncJobRequester.system()))
                .hasMessage("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: MQ");
        assertThatThrownBy(() -> service.submitOrGet(command, AsyncJobRequester.system()))
                .hasMessage("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: MQ");
        assertThatThrownBy(() -> service.submitWaitingInput(command, AsyncJobRequester.system(), "Awaiting input"))
                .hasMessage("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: MQ");
        verifyNoInteractions(repository, ids);
    }
}
