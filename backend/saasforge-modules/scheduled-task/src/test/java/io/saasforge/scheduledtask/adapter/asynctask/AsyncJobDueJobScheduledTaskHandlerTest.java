package io.saasforge.scheduledtask.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobSchedulerRunSummary;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeProperties;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncJobDueJobScheduledTaskHandlerTest {

    @Test
    void registersGenericPlatformOnlyDirectScannerDefinition() {
        AsyncJobDueJobScheduledTaskHandler handler = handler(10);

        assertThat(handler.handlerKey()).isEqualTo("async-job-due-job-scanner");
        assertThat(handler.definition().taskCode()).isEqualTo("async-job-due-job-scanner");
        assertThat(handler.definition().taskSource()).isEqualTo(ScheduledTaskSource.CODE_REGISTERED);
        assertThat(handler.definition().defaultExecutionMode()).isEqualTo(ScheduledTaskExecutionMode.DIRECT);
        assertThat(handler.definition().defaultScheduleType()).isEqualTo(ScheduledTaskScheduleType.FIXED_DELAY);
        assertThat(handler.definition().defaultFixedDelay()).isEqualTo(Duration.ofSeconds(30));
        assertThat(handler.definition().defaultTimezone()).isEqualTo("UTC");
        assertThat(handler.definition().defaultPayload()).containsEntry("maxJobsPerRun", 10);
        assertThat(handler.definition().allowTenantSchedule()).isFalse();
        assertThat(handler.supportedExecutionModes()).containsExactly(ScheduledTaskExecutionMode.DIRECT);
        assertThat(handler.defaultMaxAttempts()).isEqualTo(1);
        assertThat(handler.defaultTimeout()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void runsDueJobsWithConfiguredBatchSizeWhenPayloadIsEmpty() {
        AsyncJobScheduler scheduler = mock(AsyncJobScheduler.class);
        ScheduledTaskRuntimeProperties properties = properties(25);
        AsyncJobDueJobScheduledTaskHandler handler = new AsyncJobDueJobScheduledTaskHandler(scheduler, properties);
        when(scheduler.runDueJobsWithSummary(25)).thenReturn(new AsyncJobSchedulerRunSummary(
                25,
                1,
                2,
                3,
                5,
                2,
                4
        ));

        ScheduledTaskDirectResult result = handler.executeDirect(context(Map.of()));

        verify(scheduler).runDueJobsWithSummary(25);
        assertThat(result.summary())
                .containsEntry("maxJobsPerRun", 25)
                .containsEntry("processedJobs", 17)
                .containsEntry("timedOutWaitingInputJobs", 1)
                .containsEntry("timedOutWaitingCallbackJobs", 2)
                .containsEntry("timedOutRunningJobs", 3)
                .containsEntry("timedOutQueuedJobs", 5)
                .containsEntry("dispatchedRunnableJobs", 2)
                .containsEntry("executedRunnableJobs", 4);
    }

    @Test
    void schedulePayloadCanOverrideBatchSize() {
        AsyncJobScheduler scheduler = mock(AsyncJobScheduler.class);
        AsyncJobDueJobScheduledTaskHandler handler = new AsyncJobDueJobScheduledTaskHandler(scheduler, properties(25));
        when(scheduler.runDueJobsWithSummary(7)).thenReturn(new AsyncJobSchedulerRunSummary(
                7,
                0,
                0,
                1,
                1
        ));

        ScheduledTaskDirectResult result = handler.executeDirect(context(Map.of("maxJobsPerRun", 7)));

        verify(scheduler).runDueJobsWithSummary(7);
        assertThat(result.summary())
                .containsEntry("maxJobsPerRun", 7)
                .containsEntry("processedJobs", 2)
                .containsEntry("timedOutRunningJobs", 1)
                .containsEntry("executedRunnableJobs", 1);
    }

    @Test
    void explicitInvalidBatchSizeIsRejectedInsteadOfCoercedOrReplacedByTheDefault() {
        var scheduler = mock(AsyncJobScheduler.class);
        var handler = new AsyncJobDueJobScheduledTaskHandler(scheduler, properties(25));
        when(scheduler.runDueJobsWithSummary(anyInt())).thenReturn(new AsyncJobSchedulerRunSummary(7, 0, 0, 0, 1));
        for (Object value : java.util.List.of("7", "bad", 0, -1, 7.5, 4294967303L, true)) {
            assertThatThrownBy(() -> handler.executeDirect(context(Map.of("maxJobsPerRun", value))))
                    .as(String.valueOf(value)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(scheduler);
    }

    @Test
    void resultUsesOnlyTheCurrentRunnableExecutionCount() {
        var scheduler = mock(AsyncJobScheduler.class);
        var handler = new AsyncJobDueJobScheduledTaskHandler(scheduler, properties(25));
        when(scheduler.runDueJobsWithSummary(25)).thenReturn(new AsyncJobSchedulerRunSummary(25, 0, 0, 0, 1));
        assertThat(handler.executeDirect(context(Map.of())).summary()).containsEntry("executedRunnableJobs", 1)
                .doesNotContainKey("executedJobs");
    }

    private static AsyncJobDueJobScheduledTaskHandler handler(int maxJobsPerRun) {
        return new AsyncJobDueJobScheduledTaskHandler(mock(AsyncJobScheduler.class), properties(maxJobsPerRun));
    }

    private static ScheduledTaskRuntimeProperties properties(int maxJobsPerRun) {
        ScheduledTaskRuntimeProperties properties = new ScheduledTaskRuntimeProperties();
        properties.getAsyncJobScanner().setMaxJobsPerRun(maxJobsPerRun);
        return properties;
    }

    private static ScheduledTaskExecutionContext context(Map<String, Object> payload) {
        return new ScheduledTaskExecutionContext(
                ScheduledTaskSchedule.create(
                        201L,
                        1L,
                        1L,
                        101L,
                        "async-job-due-job-scanner",
                        "异步任务到期扫描",
                        ScheduledTaskSchedulerType.SPRING,
                        ScheduledTaskExecutionMode.DIRECT,
                        ScheduledTaskScheduleType.FIXED_DELAY,
                        null,
                        Duration.ofSeconds(30),
                        "UTC",
                        payload,
                        ScheduledTaskClusterPolicy.SINGLETON,
                        ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                        ScheduledTaskMisfirePolicy.FIRE_ONCE,
                        1,
                        Duration.ofMinutes(5),
                        Instant.parse("2026-08-28T00:00:00Z")
                , io.saasforge.security.ExecutionScope.APP),
                301L,
                Instant.parse("2026-08-28T00:00:30Z"),
                payload,
                ScheduledTaskRequester.system()
        );
    }
}
