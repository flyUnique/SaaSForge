package io.saasforge.app.credentials.maintenance;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.NotificationSecretCandidateRow;
import io.saasforge.notification.application.NotificationSecretCleanupService;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.security.ExecutionScope;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import io.saasforge.verification.application.VerificationSecretCleanupService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CredentialMaintenanceApplicationContextSmokeTest {
    private static final Instant NOW = Instant.parse("2026-10-16T03:00:00Z");
    private final VerificationChallengeMapper challenges = mock(VerificationChallengeMapper.class);
    private final VerificationGrantMapper grants = mock(VerificationGrantMapper.class);
    private final MessageRequestMapper requests = mock(MessageRequestMapper.class);
    private final MessageDeliveryMapper deliveries = mock(MessageDeliveryMapper.class);
    private final InboxMessageMapper inbox = mock(InboxMessageMapper.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CredentialMaintenanceConfiguration.class)
            .withBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC))
            .withBean(VerificationSecretCleanupService.class, () -> new VerificationSecretCleanupService(grants, challenges))
            .withBean(NotificationSecretCleanupService.class, () -> new NotificationSecretCleanupService(requests, deliveries, inbox));

    @Test
    void wiresIndependentPlatformNightlyMaintenanceWithTheExistingFrequencyAndSkipPolicy() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(CredentialMaintenanceScheduledTaskHandler.class)
                    .hasSingleBean(CredentialMaintenanceAsyncJobHandler.class);
            var schedule = context.getBean(CredentialMaintenanceScheduledTaskHandler.class);
            assertThat(schedule.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(schedule.definition().defaultCronExpression()).isEqualTo("0 40 3 * * *");
            assertThat(schedule.definition().defaultTimezone()).isEqualTo("Asia/Shanghai");
            assertThat(schedule.defaultMisfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.SKIP);
            assertThat(schedule.supportedExecutionModes()).containsExactly(ScheduledTaskExecutionMode.ASYNC_JOB);
            assertThat(schedule.autoCreateDefaultSchedule()).isTrue();
            assertThat(schedule.defaultScheduleAppIds()).isEmpty();
        });
    }

    @Test
    void yieldsAFullBatchAndResumesRemainingPersistedCandidatesBeforeReportingSuccess() {
        var full = LongStream.rangeClosed(1, 200).mapToObj(id -> new NotificationSecretCandidateRow(id, 7L, 11L)).toList();
        when(requests.findPlatformDueSecrets(NOW, 200)).thenReturn(full, List.of());
        runner.run(context -> {
            var handler = context.getBean(CredentialMaintenanceAsyncJobHandler.class);
            var execution = job(ExecutionScope.PLATFORM, null);
            execution.markRunning(NOW);
            var first = handler.handle(execution);
            assertThat(first.outcome()).isEqualTo(AsyncJobResultOutcome.RESCHEDULE);
            assertThat(first.nextRunAt()).isEqualTo(NOW);
            new AsyncJobResultTransitionService(Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofSeconds(1),
                    AsyncHookDispatcher.noop()).apply(execution, first);
            assertThat(execution.status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(execution.retryAttempts()).isZero();
            assertThat(execution.nextRunAt()).isEqualTo(NOW);
            assertThat(first.resultPayload()).containsEntry("notificationCandidateCount", 200);
            assertThat(handler.handle(job(ExecutionScope.PLATFORM, null)).succeeded()).isTrue();
        });
    }

    @Test
    void rejectsAppScopedAndPayloadSpoofedExecutionsBeforeReadingOwnerData() {
        runner.run(context -> {
            var handler = context.getBean(CredentialMaintenanceAsyncJobHandler.class);
            assertThat(handler.handle(job(ExecutionScope.APP, 11L)).retryable()).isFalse();
            assertThat(handler.handle(job(ExecutionScope.APP, 11L)).outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
            var spoofed = job(ExecutionScope.PLATFORM, null, Map.of("sourceAppId", "11", "tenantId", "7"));
            assertThat(handler.handle(spoofed).errorMessage()).isEqualTo("CREDENTIAL_MAINTENANCE_PAYLOAD_INVALID");
            verifyNoInteractions(challenges, grants, requests, deliveries, inbox);
        });
    }

    private static AsyncJob job(ExecutionScope scope, Long appId) {
        return job(scope, appId, Map.of());
    }

    private static AsyncJob job(ExecutionScope scope, Long appId, Map<String, Object> payload) {
        var command = new SubmitAsyncJobCommand(1L, appId, CredentialMaintenanceAsyncJobHandler.JOB_TYPE,
                "credential_maintenance", "nightly", payload, 3, "test-credential-maintenance", AsyncJobTriggerMode.SCHEDULED,
                0, Duration.ofMinutes(10), null, false, scope);
        return AsyncJob.create(command, 91L, AsyncJobRequester.system(), null, NOW);
    }
}
