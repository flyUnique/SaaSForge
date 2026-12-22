package io.saasforge.retention.adapter.asynctask;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;

import org.junit.jupiter.api.Test;

import java.time.Duration;

class DataRetentionScheduledTaskHandlerTest {

    @Test
    void registersPlatformCleanupOnceEveryNight() {
        DataRetentionScheduledTaskHandler handler = new DataRetentionScheduledTaskHandler();

        assertThat(handler.handlerKey()).isEqualTo(DataRetentionAsyncJobHandler.JOB_TYPE);
        assertThat(handler.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
        assertThat(handler.definition().taskCode()).isEqualTo("data-retention-cleanup");
        assertThat(handler.definition().defaultExecutionMode()).isEqualTo(ScheduledTaskExecutionMode.ASYNC_JOB);
        assertThat(handler.definition().defaultCronExpression()).isEqualTo("0 40 3 * * *");
        assertThat(handler.definition().defaultTimezone()).isEqualTo("Asia/Shanghai");
        assertThat(handler.definition().allowTenantSchedule()).isFalse();
        assertThat(handler.supportedExecutionModes()).containsExactly(ScheduledTaskExecutionMode.ASYNC_JOB);
        assertThat(handler.defaultMaxAttempts()).isEqualTo(3);
        assertThat(handler.defaultTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(handler.defaultMisfirePolicy()).isEqualTo(
                io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy.SKIP);
    }
}
