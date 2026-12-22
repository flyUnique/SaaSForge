package io.saasforge.sandbox.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultSandboxAsyncJobSubmitterTest {

    @Test
    void rejectsDeliveryWithoutScheduledCapabilityBeforePersisting() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        AsyncJobTrigger delivery = mock(AsyncJobTrigger.class);

        assertThatThrownBy(() -> new DefaultSandboxAsyncJobSubmitter(jobs, delivery))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: SCHEDULED");
        verifyNoInteractions(jobs);
    }

    @Test
    void rejectsManualDeliveryForScheduledSandboxOperations() {
        AsyncJobService jobs = mock(AsyncJobService.class);

        assertThatThrownBy(() -> new DefaultSandboxAsyncJobSubmitter(jobs, AsyncJobTrigger.manual()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE: SCHEDULED");
        verifyNoInteractions(jobs);
    }

    @Test
    void persistsScopedScheduledJobAndUsesConfiguredDelivery() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        AsyncJobTrigger delivery = mock(AsyncJobTrigger.class);
        when(delivery.supports(AsyncJobTriggerMode.SCHEDULED)).thenReturn(true);
        AsyncJob job = mock(AsyncJob.class);
        when(jobs.submitOrGet(any())).thenReturn(job);
        SandboxAsyncJobSubmission submission = new SandboxAsyncJobSubmission(
                new SandboxRuntimeScope(10L, 2L), 31L, 41L, SandboxOperationType.SANDBOX_CREATE,
                "sandbox-operation-41", SandboxAsyncJobSubmission.payloadFor(41L));

        new DefaultSandboxAsyncJobSubmitter(jobs, delivery).submit(submission);

        ArgumentCaptor<SubmitAsyncJobCommand> command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobs).submitOrGet(command.capture());
        assertThat(command.getValue().tenantId()).isEqualTo(10L);
        assertThat(command.getValue().sourceAppId()).isEqualTo(2L);
        assertThat(command.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
        assertThat(command.getValue().bizId()).isEqualTo("41");
        verify(delivery).trigger(job);
    }
}
