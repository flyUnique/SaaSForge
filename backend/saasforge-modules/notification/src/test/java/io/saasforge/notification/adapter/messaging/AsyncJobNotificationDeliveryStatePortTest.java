package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncJobNotificationDeliveryStatePortTest {
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final AsyncJobNotificationDeliveryStatePort port = new AsyncJobNotificationDeliveryStatePort(jobs);

    @Test
    void onlyTheAuthoritativeLockedScopedTaskCanCloseTheDelivery() {
        AsyncJob stopped = spy(job("201"));
        when(stopped.status()).thenReturn(AsyncJobStatus.TIMEOUT);
        when(jobs.findByIdempotencyKey(ExecutionScope.APP, 7L, 11L, "notification:delivery:201"))
                .thenReturn(Optional.of(stopped));
        when(jobs.findByIdForUpdate(7L, 11L, 901L)).thenReturn(Optional.of(stopped));
        assertThat(port.lockStoppedJob(7L, 11L, 201L)).get()
                .extracting(value -> value.errorCode()).isEqualTo("NOTIFICATION_JOB_TIMEOUT");
        verify(jobs).findByIdForUpdate(7L, 11L, 901L);
        assertThat(port.lockStoppedJob(7L, 22L, 201L)).isEmpty();
        assertThat(port.lockStoppedJob(8L, 11L, 201L)).isEmpty();

        // A manual retry wins before the lock: the stale terminal lookup must not erase the delivery.
        when(jobs.findByIdForUpdate(7L, 11L, 901L)).thenReturn(Optional.of(job("201")));
        assertThat(port.lockStoppedJob(7L, 11L, 201L)).isEmpty();
    }

    @Test
    void mismatchedPersistedPayloadCannotCloseAnotherDelivery() {
        when(jobs.findByIdempotencyKey(ExecutionScope.APP, 7L, 11L, "notification:delivery:201"))
                .thenReturn(Optional.of(job("201")));
        when(jobs.findByIdForUpdate(7L, 11L, 901L)).thenReturn(Optional.of(job("202")));
        assertThatThrownBy(() -> port.lockStoppedJob(7L, 11L, 201L)).isInstanceOf(IllegalArgumentException.class);
    }

    private AsyncJob job(String payloadId) {
        return AsyncJob.create(7L, 11L, 901L, NotificationSendJobHandler.JOB_TYPE,
                AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE, "201", Map.of("deliveryId", payloadId), 3,
                "notification:delivery:201", AsyncJobTriggerMode.MQ, 0, null, "trace-recovery", Instant.EPOCH);
    }
}
