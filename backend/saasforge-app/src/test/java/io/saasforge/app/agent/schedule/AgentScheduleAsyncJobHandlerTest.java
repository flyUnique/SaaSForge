package io.saasforge.app.agent.schedule;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentScheduleAsyncJobHandlerTest {

    private static final Instant NOW = Instant.parse("2026-09-17T02:00:00Z");

    @Test
    void restoresScheduledExecutionContextAndReturnsDispatchSummary() {
        ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
        AgentRunScheduledTaskHandler dispatcher = mock(AgentRunScheduledTaskHandler.class);
        ScheduledTaskSchedule schedule = schedule();
        when(schedules.get(22L, 11L)).thenReturn(schedule);
        when(dispatcher.executeDirect(any())).thenReturn(new ScheduledTaskDirectResult(Map.of("agentRunId", "99")));
        AgentScheduleAsyncJobHandler handler = new AgentScheduleAsyncJobHandler(schedules, dispatcher);

        AsyncJobResult result = handler.handle(job(Map.of(
                "scheduleId", "11",
                "triggerRecordId", "55",
                "scheduledFireAt", "2026-09-17T01:00:00Z",
                "agentScheduleBindingId", "77"
        ), 33L));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("agentRunId", "99");
        ArgumentCaptor<ScheduledTaskExecutionContext> execution =
                ArgumentCaptor.forClass(ScheduledTaskExecutionContext.class);
        verify(dispatcher).executeDirect(execution.capture());
        assertThat(execution.getValue().triggerRecordId()).isEqualTo(55L);
        assertThat(execution.getValue().scheduledFireAt()).isEqualTo(Instant.parse("2026-09-17T01:00:00Z"));
        assertThat(execution.getValue().payload()).containsEntry("agentScheduleBindingId", "77");
        assertThat(execution.getValue().requester().actorId()).isEqualTo(7L);
    }

    @Test
    void systemRequesterWithoutRegisteredIdentityStillDispatches() {
        ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
        AgentRunScheduledTaskHandler dispatcher = mock(AgentRunScheduledTaskHandler.class);
        when(schedules.get(22L, 11L)).thenReturn(schedule());
        when(dispatcher.executeDirect(any())).thenReturn(new ScheduledTaskDirectResult(Map.of("agentRunId", "99")));
        AsyncJob legacy = job(Map.of("scheduleId", "11", "triggerRecordId", "55",
                "scheduledFireAt", "2026-09-17T01:00:00Z"), 33L,
                AsyncJobRequester.system());

        assertThat(new AgentScheduleAsyncJobHandler(schedules, dispatcher).handle(legacy).succeeded()).isTrue();
        ArgumentCaptor<ScheduledTaskExecutionContext> execution =
                ArgumentCaptor.forClass(ScheduledTaskExecutionContext.class);
        verify(dispatcher).executeDirect(execution.capture());
        assertThat(execution.getValue().requester().actorId()).isNull();
    }

    @Test
    void marksMalformedPayloadPermanentAndTransientDispatchFailureRetryable() {
        ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
        AgentRunScheduledTaskHandler dispatcher = mock(AgentRunScheduledTaskHandler.class);
        AgentScheduleAsyncJobHandler handler = new AgentScheduleAsyncJobHandler(schedules, dispatcher);

        AsyncJobResult malformed = handler.handle(job(Map.of("scheduleId", "bad"), 33L));
        assertThat(malformed.retryable()).isFalse();
        assertThat(malformed.errorMessage()).isEqualTo("scheduleId must be positive");

        when(schedules.get(22L, 11L)).thenReturn(schedule());
        when(dispatcher.executeDirect(any())).thenThrow(new IllegalStateException("AGENT_PROVIDER_TEMPORARY_FAILURE"));
        AsyncJobResult failed = handler.handle(job(Map.of(
                "scheduleId", "11",
                "triggerRecordId", "55",
                "scheduledFireAt", "2026-09-17T01:00:00Z"
        ), 33L));
        assertThat(failed.retryable()).isTrue();
        assertThat(failed.errorMessage()).isEqualTo("AGENT_PROVIDER_TEMPORARY_FAILURE");
    }

    private static AsyncJob job(Map<String, Object> payload, Long sourceAppId) {
        return job(payload, sourceAppId, new AsyncJobRequester(PrincipalType.SYS_USER, 7L));
    }

    private static AsyncJob job(Map<String, Object> payload, Long sourceAppId, AsyncJobRequester requester) {
        return AsyncJob.create(
                22L,
                sourceAppId,
                100L,
                requester,
                AgentRunScheduledTaskHandler.HANDLER_KEY,
                "scheduled_task",
                "11",
                payload,
                3,
                "scheduled_task:11:2026-09-17T01:00:00Z",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofSeconds(30),
                "trace-schedule",
                NOW
        );
    }

    private static ScheduledTaskSchedule schedule() {
        return ScheduledTaskSchedule.create(
                11L, 22L, 33L, 44L, "agent-test", "Agent test", ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskScheduleType.CRON, "0 0 9 * * ?", null,
                "Asia/Shanghai", Map.of("agentScheduleBindingId", "77"), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3, Duration.ofSeconds(30), NOW
        , io.saasforge.security.ExecutionScope.APP);
    }
}
