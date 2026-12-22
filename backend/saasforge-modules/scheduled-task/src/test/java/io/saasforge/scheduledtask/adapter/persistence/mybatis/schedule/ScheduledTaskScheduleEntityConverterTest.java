package io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ScheduledTaskScheduleEntityConverterTest {

    @Test
    void convertsExternalSchedulerSyncFields() {
        ScheduledTaskSchedule schedule = schedule();
        schedule.markExternalSchedulerSynced("888", Instant.parse("2026-07-22T08:00:00Z"));

        ScheduledTaskScheduleEntityConverter converter = new ScheduledTaskScheduleEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ScheduledTaskScheduleEntity entity = converter.toEntity(schedule);
        ScheduledTaskSchedule converted = converter.toDomain(entity);

        assertThat(entity.getExternalSchedulerJobId()).isEqualTo("888");
        assertThat(entity.getExternalSchedulerSyncStatus()).isEqualTo("SYNCED");
        assertThat(entity.getExternalSchedulerSyncedAt()).isEqualTo(Instant.parse("2026-07-22T08:00:00Z"));
        assertThat(converted.externalSchedulerJobId()).isEqualTo("888");
        assertThat(converted.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.SYNCED);
        assertThat(converted.externalSchedulerSyncedAt()).isEqualTo(Instant.parse("2026-07-22T08:00:00Z"));
    }

    @Test
    void defaultsBlankExternalSchedulerSyncStatusToNotSynced() {
        ScheduledTaskScheduleEntityConverter converter = new ScheduledTaskScheduleEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ScheduledTaskScheduleEntity entity = converter.toEntity(schedule());
        entity.setExternalSchedulerSyncStatus(" ");

        assertThat(converter.toDomain(entity).externalSchedulerSyncStatus())
                .isEqualTo(ScheduledTaskExternalSyncStatus.NOT_SYNCED);
    }

    @Test
    void redactsExternalSchedulerSyncFailureDetails() {
        ScheduledTaskSchedule schedule = schedule();

        schedule.markExternalSchedulerSyncFailed(
                "HTTP 401\nAuthorization: Basic admin:password Cookie: session=secret-token",
                Instant.parse("2026-07-22T08:00:00Z")
        );

        assertThat(schedule.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.FAILED);
        assertThat(schedule.externalSchedulerError()).isEqualTo("external scheduler sync failed");
        assertThat(schedule.externalSchedulerError()).hasSizeLessThanOrEqualTo(512);
        assertThat(schedule.externalSchedulerError()).doesNotContain("\n", "\r", "admin", "password", "secret-token");
    }

    @Test
    void clearsExternalSchedulerErrorWhenDisabled() {
        ScheduledTaskSchedule schedule = schedule();
        schedule.markExternalSchedulerSyncFailed("HTTP 500", Instant.parse("2026-07-22T08:00:00Z"));

        schedule.markExternalSchedulerDisabled(Instant.parse("2026-07-22T08:01:00Z"));

        assertThat(schedule.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.DISABLED);
        assertThat(schedule.externalSchedulerError()).isNull();
    }

    @Test
    void rejectsExternalSchedulerJobIdLongerThanDatabaseColumn() {
        ScheduledTaskSchedule schedule = schedule();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> schedule.markExternalSchedulerSynced("x".repeat(65), Instant.parse("2026-07-22T08:00:00Z")))
                .withMessage("jobId must not exceed 64 characters");
    }

    @Test
    void convertsScheduleJsonDurationsAndEnumsRoundTrip() {
        Instant now = Instant.parse("2026-07-22T04:00:00Z");
        ScheduledTaskSchedule schedule = ScheduledTaskSchedule.rehydrate(
                101L,
                2L,
                1L,
                201L,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofMinutes(15),
                "UTC",
                Map.of("retentionDays", 30, "dryRun", false),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(5),
                ScheduledTaskScheduleStatus.ENABLED,
                now.plus(Duration.ofMinutes(15)),
                now.minus(Duration.ofMinutes(15)),
                now.minus(Duration.ofHours(1)),
                now,
                4
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
        ScheduledTaskScheduleEntityConverter converter = new ScheduledTaskScheduleEntityConverter(new tools.jackson.databind.json.JsonMapper());

        ScheduledTaskScheduleEntity entity = converter.toEntity(schedule);
        ScheduledTaskSchedule restored = converter.toDomain(entity);

        assertThat(entity.getFixedDelaySeconds()).isEqualTo(900);
        assertThat(entity.getTimeoutSeconds()).isEqualTo(300);
        assertThat(entity.getClusterPolicy()).isEqualTo("BROADCAST");
        assertThat(entity.getPayload()).contains("\"retentionDays\":30");
        assertThat(restored.id()).isEqualTo(101L);
        assertThat(restored.tenantId()).isEqualTo(2L);
        assertThat(restored.sourceAppId()).isEqualTo(1L);
        assertThat(restored.executionMode()).isEqualTo(ScheduledTaskExecutionMode.ASYNC_JOB);
        assertThat(restored.clusterPolicy()).isEqualTo(ScheduledTaskClusterPolicy.BROADCAST);
        assertThat(restored.concurrencyPolicy()).isEqualTo(ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING);
        assertThat(restored.payload()).containsEntry("retentionDays", 30);
        assertThat(restored.payload()).containsEntry("dryRun", false);
        assertThat(restored.fixedDelay()).isEqualTo(Duration.ofMinutes(15));
        assertThat(restored.timeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(restored.versionNo()).isEqualTo(4);
    }

    private static ScheduledTaskSchedule schedule() {
        Instant now = Instant.parse("2026-07-22T04:00:00Z");
        return ScheduledTaskSchedule.rehydrate(
                101L,
                2L,
                1L,
                201L,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofMinutes(15),
                "UTC",
                Map.of("retentionDays", 30, "dryRun", false),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(5),
                ScheduledTaskScheduleStatus.ENABLED,
                now.plus(Duration.ofMinutes(15)),
                now.minus(Duration.ofMinutes(15)),
                now.minus(Duration.ofHours(1)),
                now,
                4
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }
}
