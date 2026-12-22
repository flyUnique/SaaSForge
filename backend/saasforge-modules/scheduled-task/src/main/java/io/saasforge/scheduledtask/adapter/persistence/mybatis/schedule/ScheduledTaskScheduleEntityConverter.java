package io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule;

import io.saasforge.security.ExecutionScope;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.ScheduledTaskJsonSupport;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;

import java.util.Map;

public final class ScheduledTaskScheduleEntityConverter {

    private final ScheduledTaskJsonSupport json;

    public ScheduledTaskScheduleEntityConverter(ObjectMapper objectMapper) {
        this.json = new ScheduledTaskJsonSupport(objectMapper);
    }

    public ScheduledTaskScheduleEntity toEntity(ScheduledTaskSchedule schedule) {
        ScheduledTaskScheduleEntity entity = new ScheduledTaskScheduleEntity();
        entity.setId(schedule.id());
        entity.setTenantId(schedule.tenantId());
        entity.setSourceAppId(schedule.sourceAppId());
        entity.setExecutionScope(schedule.executionScope().name());
        entity.setDefinitionId(schedule.definitionId());
        entity.setScheduleCode(schedule.scheduleCode());
        entity.setScheduleName(schedule.scheduleName());
        entity.setSchedulerType(schedule.schedulerType().name());
        entity.setExecutionMode(schedule.executionMode().name());
        entity.setScheduleType(schedule.scheduleType().name());
        entity.setCronExpression(schedule.cronExpression());
        entity.setFixedDelaySeconds(ScheduledTaskJsonSupport.seconds(schedule.fixedDelay()));
        entity.setTimezone(schedule.timezone());
        entity.setPayload(json.writeJson(schedule.payload()));
        entity.setClusterPolicy(schedule.clusterPolicy().name());
        entity.setConcurrencyPolicy(schedule.concurrencyPolicy().name());
        entity.setMisfirePolicy(schedule.misfirePolicy().name());
        entity.setMaxAttempts(schedule.maxAttempts());
        entity.setTimeoutSeconds(ScheduledTaskJsonSupport.seconds(schedule.timeout()));
        entity.setStatus(schedule.status().name());
        entity.setNextTriggerAt(schedule.nextTriggerAt());
        entity.setLastTriggerAt(schedule.lastTriggerAt());
        entity.setExternalSchedulerJobId(schedule.externalSchedulerJobId());
        entity.setExternalSchedulerSyncStatus(schedule.externalSchedulerSyncStatus().name());
        entity.setExternalSchedulerSyncedAt(schedule.externalSchedulerSyncedAt());
        entity.setExternalSchedulerError(schedule.externalSchedulerError());
        entity.setCreatedAt(schedule.createdAt());
        entity.setUpdatedAt(schedule.updatedAt());
        entity.setVersionNo(schedule.versionNo());
        return entity;
    }

    public ScheduledTaskSchedule toDomain(ScheduledTaskScheduleEntity entity) {
        return ScheduledTaskSchedule.rehydrate(
                entity.getId(),
                entity.getTenantId(),
                entity.getSourceAppId(),
                entity.getDefinitionId(),
                entity.getScheduleCode(),
                entity.getScheduleName(),
                ScheduledTaskSchedulerType.valueOf(entity.getSchedulerType()),
                ScheduledTaskExecutionMode.valueOf(entity.getExecutionMode()),
                ScheduledTaskScheduleType.valueOf(entity.getScheduleType()),
                entity.getCronExpression(),
                ScheduledTaskJsonSupport.duration(entity.getFixedDelaySeconds()),
                entity.getTimezone(),
                json.readJson(entity.getPayload(), ScheduledTaskJsonSupport.MAP_TYPE, Map.of()),
                parseClusterPolicy(entity.getClusterPolicy()),
                ScheduledTaskConcurrencyPolicy.valueOf(entity.getConcurrencyPolicy()),
                ScheduledTaskMisfirePolicy.valueOf(entity.getMisfirePolicy()),
                entity.getMaxAttempts(),
                ScheduledTaskJsonSupport.duration(entity.getTimeoutSeconds()),
                ScheduledTaskScheduleStatus.valueOf(entity.getStatus()),
                entity.getNextTriggerAt(),
                entity.getLastTriggerAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                entity.getExternalSchedulerJobId(),
                parseExternalSyncStatus(entity.getExternalSchedulerSyncStatus()),
                entity.getExternalSchedulerSyncedAt(),
                entity.getExternalSchedulerError(),
                ExecutionScope.valueOf(entity.getExecutionScope())
        );
    }

    private static ScheduledTaskClusterPolicy parseClusterPolicy(String value) {
        return value == null || value.isBlank()
                ? ScheduledTaskClusterPolicy.SINGLETON
                : ScheduledTaskClusterPolicy.valueOf(value);
    }

    private static ScheduledTaskExternalSyncStatus parseExternalSyncStatus(String value) {
        return value == null || value.isBlank()
                ? ScheduledTaskExternalSyncStatus.NOT_SYNCED
                : ScheduledTaskExternalSyncStatus.valueOf(value);
    }
}
