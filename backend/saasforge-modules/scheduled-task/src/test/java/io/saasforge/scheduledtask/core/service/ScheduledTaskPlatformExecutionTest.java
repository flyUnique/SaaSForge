package io.saasforge.scheduledtask.core.service;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.scheduledtask.adapter.asynctask.ScheduledTaskAsyncJobHook;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleEntityConverter;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordEntityConverter;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantIds;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduledTaskPlatformExecutionTest {
    private static final Long TENANT = TenantIds.DEFAULT_PLATFORM_TENANT_ID;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-20T00:00:00Z"), ZoneOffset.UTC);
    private final ScheduledTaskDefinitionRepository definitions = mock(ScheduledTaskDefinitionRepository.class);
    private final ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
    private final ScheduledTaskTriggerRecordRepository records = mock(ScheduledTaskTriggerRecordRepository.class);
    private final ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(new PlatformHandler()));

    @Test
    void createsPlatformPlanWithNoAppAndKeepsDefinitionVisibilityIndependent() {
        ScheduledTaskDefinition definition = definition();
        when(definitions.findByIdForPlatformExecution(10L)).thenReturn(Optional.of(definition));
        ScheduledTaskScheduleService service = service();
        ScheduledTaskSchedule plan = service.createSchedule(command(null, ExecutionScope.PLATFORM));
        when(schedules.findById(TENANT, plan.id())).thenReturn(Optional.of(plan));
        when(definitions.findVisibleById(2L, 10L)).thenReturn(Optional.of(definition));
        assertThat(plan.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(plan.sourceAppId()).isNull();
        assertThat(service.getVisible(TENANT, 2L, plan.id())).isSameAs(plan);
        assertThatThrownBy(() -> service.getVisible(TENANT, 1L, plan.id()))
                .isInstanceOf(ScheduledTaskNotFoundException.class);
        assertThat(new ScheduledTaskDefinitionService(definitions, handlers, () -> 1L, CLOCK)
                .defaultScheduleSourceAppId(definition)).isNull();
    }

    @Test
    void rejectsAppCommandForPlatformHandlerAndPlatformCommandForUnregisteredHandler() {
        when(definitions.findVisibleById(2L, 10L)).thenReturn(Optional.of(definition()));
        assertThatThrownBy(() -> service().createSchedule(command(2L, ExecutionScope.APP)))
                .isInstanceOf(ScheduledTaskConflictException.class);
        when(definitions.findByIdForPlatformExecution(10L)).thenReturn(Optional.of(definition()));
        ScheduledTaskScheduleService withoutHandler = new ScheduledTaskScheduleService(schedules, definitions, () -> 20L, CLOCK);
        assertThatThrownBy(() -> withoutHandler.createSchedule(command(null, ExecutionScope.PLATFORM)))
                .isInstanceOf(ScheduledTaskConflictException.class);
        verify(schedules, never()).insert(any());
    }

    @Test
    void appCommandsRequireAnAppAndPlatformCommandsRequirePlatformTenant() {
        assertThatThrownBy(() -> new TriggerScheduledTaskCommand(TENANT,
                null,
                20L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                CLOCK.instant(),
                null,
                "test-node",
                "test-fire",
                ScheduledTaskRequester.system(),
                io.saasforge.security.ExecutionScope.APP)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TriggerScheduledTaskCommand(9L,
                null,
                20L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                CLOCK.instant(),
                null,
                "platform-test-node",
                "platform-test-fire",
                ScheduledTaskRequester.system(),
                ExecutionScope.PLATFORM))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> command(2L, ExecutionScope.PLATFORM)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ScheduledTaskRequester.system().actorId()).isNull();
        assertThatThrownBy(() -> new ScheduledTaskRequester(PrincipalType.SYS_USER, 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void creationRequiresExplicitScopeAndClusterPolicy() {
        assertThatThrownBy(() -> command(2L, null)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("executionScope");
        assertThatThrownBy(() -> new CreateScheduledTaskScheduleCommand(TENANT, 2L, 10L,
                "cleanup", "Cleanup", ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(1), "UTC", Map.of(),
                null, ScheduledTaskConcurrencyPolicy.ALLOW, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1, Duration.ofMinutes(5), ExecutionScope.APP)).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("clusterPolicy");
    }

    @Test
    void asyncPlatformTriggerPersistsScopeAndCompletesThroughSeparateHookLookup() {
        ScheduledTaskSchedule schedule = platformSchedule(ScheduledTaskExecutionMode.ASYNC_JOB);
        prepareTrigger(schedule);
        AsyncJobRepository asyncJobs = mock(AsyncJobRepository.class);
        AsyncJobService jobs = new AsyncJobService(
                asyncJobs,
                () -> 40L,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
        ScheduledTaskTriggerOrchestrator orchestrator = orchestrator(jobs, asyncJobs);
        ScheduledTaskTriggerResult result = orchestrator.trigger(trigger());
        ArgumentCaptor<AsyncJob> jobCaptor = ArgumentCaptor.forClass(AsyncJob.class);
        verify(asyncJobs).insert(jobCaptor.capture());
        AsyncJob job = jobCaptor.getValue();
        assertThat(result.asyncJobId()).contains(40L);
        assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(job.sourceAppId()).isNull();
        assertThat(job.requestedBy().actorId()).isNull();
        ArgumentCaptor<ScheduledTaskTriggerRecord> recordCaptor = ArgumentCaptor.forClass(ScheduledTaskTriggerRecord.class);
        verify(records).insertIfAbsent(recordCaptor.capture());
        ScheduledTaskTriggerRecord record = recordCaptor.getValue();
        assertThat(record.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(record.sourceAppId()).isNull();
        when(records.findRunningPlatformByAsyncJobId(TENANT, 40L)).thenReturn(List.of(record));
        new ScheduledTaskAsyncJobHook(records, CLOCK).onSucceeded(job);
        assertThat(record.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
        verify(records, never()).findRunningByAsyncJobId(any(), any(), any());
    }

    @Test
    void directPlatformTriggerRoundTripsBothPersistedModelsWithoutApp() {
        ScheduledTaskSchedule plan = platformSchedule(ScheduledTaskExecutionMode.DIRECT);
        ScheduledTaskScheduleEntityConverter planConverter = new ScheduledTaskScheduleEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ScheduledTaskSchedule restoredPlan = planConverter.toDomain(planConverter.toEntity(plan));
        assertThat(restoredPlan.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(restoredPlan.sourceAppId()).isNull();
        prepareTrigger(restoredPlan);
        orchestrator(null, null).trigger(trigger());
        ArgumentCaptor<ScheduledTaskTriggerRecord> captor = ArgumentCaptor.forClass(ScheduledTaskTriggerRecord.class);
        verify(records).insertIfAbsent(captor.capture());
        ScheduledTaskTriggerRecordEntityConverter converter = new ScheduledTaskTriggerRecordEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ScheduledTaskTriggerRecord restored = converter.toDomain(converter.toEntity(captor.getValue()));
        assertThat(restored.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(restored.sourceAppId()).isNull();
        assertThat(restored.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
        assertThat(restored.resultSummary()).containsEntry("executed", true);
    }

    @Test
    void persistedScopeCannotBypassHandlerDeclaration() {
        prepareTrigger(platformSchedule(ScheduledTaskExecutionMode.DIRECT));
        ScheduledTaskTriggerOrchestrator orchestrator = new ScheduledTaskTriggerOrchestrator(schedules, definitions,
                records, new ScheduledTaskHandlerRegistry(List.of()), Optional.empty(), Optional.empty(), () -> 30L, CLOCK);
        assertThatThrownBy(() -> orchestrator.trigger(trigger())).isInstanceOf(ScheduledTaskConflictException.class);
        verify(records, never()).insertIfAbsent(any());
    }

    private void prepareTrigger(ScheduledTaskSchedule plan) {
        when(schedules.findById(TENANT, 20L)).thenReturn(Optional.of(plan));
        when(definitions.findByIdForPlatformExecution(10L)).thenReturn(Optional.of(definition()));
        when(records.insertIfAbsent(any())).thenAnswer(invocation -> Optional.of(invocation.getArgument(0)));
        when(records.updateIfVersionMatches(any(), anyLong())).thenReturn(true);
    }

    private ScheduledTaskTriggerOrchestrator orchestrator(AsyncJobService jobs, AsyncJobRepository asyncJobs) {
        return new ScheduledTaskTriggerOrchestrator(schedules, definitions, records, handlers, Optional.ofNullable(jobs),
                Optional.ofNullable(asyncJobs), () -> 30L, CLOCK);
    }

    private ScheduledTaskScheduleService service() {
        return new ScheduledTaskScheduleService(schedules, definitions, () -> 20L, CLOCK, handlers);
    }

    private static TriggerScheduledTaskCommand trigger() {
        return new TriggerScheduledTaskCommand(TENANT,
                null,
                20L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                CLOCK.instant(),
                null,
                "platform-test-node",
                "platform-test-fire",
                ScheduledTaskRequester.system(),
                ExecutionScope.PLATFORM);
    }

    private static CreateScheduledTaskScheduleCommand command(Long sourceAppId, ExecutionScope scope) {
        return new CreateScheduledTaskScheduleCommand(TENANT, sourceAppId, 10L, "platform-cleanup", "Cleanup",
                ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(1), "UTC", Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(5), scope);
    }

    private static ScheduledTaskSchedule platformSchedule(ScheduledTaskExecutionMode mode) {
        return ScheduledTaskSchedule.create(20L, TENANT, null, 10L, "platform-cleanup", "Cleanup",
                ScheduledTaskSchedulerType.SPRING, mode, ScheduledTaskScheduleType.FIXED_DELAY, null,
                Duration.ofMinutes(1), "UTC", Map.of(), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.ALLOW, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1, Duration.ofMinutes(5), CLOCK.instant(), ExecutionScope.PLATFORM);
    }

    private static ScheduledTaskDefinition definition() {
        return ScheduledTaskDefinition.create(10L, 2L, new PlatformHandler().definition(), CLOCK.instant());
    }

    private static final class PlatformHandler implements ScheduledTaskHandler {
        public ExecutionScope executionScope() { return ExecutionScope.PLATFORM; }
        public String handlerKey() { return "platform-cleanup"; }
        public ScheduledTaskDefinitionDescriptor definition() {
            return new ScheduledTaskDefinitionDescriptor("platform-cleanup", "Cleanup", ScheduledTaskSource.CODE_REGISTERED,
                    handlerKey(), ScheduledTaskExecutionMode.DIRECT, ScheduledTaskScheduleType.FIXED_DELAY, null,
                    Duration.ofMinutes(1), "UTC", Map.of(), Map.of(), false);
        }
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
            return Set.of(ScheduledTaskExecutionMode.DIRECT, ScheduledTaskExecutionMode.ASYNC_JOB);
        }
        public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext context) {
            return new ScheduledTaskDirectResult(Map.of("executed", true));
        }
    }
}
