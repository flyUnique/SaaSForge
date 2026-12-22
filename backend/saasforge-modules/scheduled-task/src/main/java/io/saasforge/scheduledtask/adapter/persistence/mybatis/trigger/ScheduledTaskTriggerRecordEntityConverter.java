package io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger;

import io.saasforge.security.ExecutionScope;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.ScheduledTaskJsonSupport;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;

import java.util.Map;

public final class ScheduledTaskTriggerRecordEntityConverter {

    private final ScheduledTaskJsonSupport json;

    public ScheduledTaskTriggerRecordEntityConverter(ObjectMapper objectMapper) {
        this.json = new ScheduledTaskJsonSupport(objectMapper);
    }

    public ScheduledTaskTriggerRecordEntity toEntity(ScheduledTaskTriggerRecord record) {
        ScheduledTaskTriggerRecordEntity entity = new ScheduledTaskTriggerRecordEntity();
        entity.setId(record.id());
        entity.setTenantId(record.tenantId());
        entity.setSourceAppId(record.sourceAppId());
        entity.setExecutionScope(record.executionScope().name());
        entity.setScheduleId(record.scheduleId());
        entity.setDefinitionId(record.definitionId());
        entity.setSchedulerType(record.schedulerType().name());
        entity.setExecutionMode(record.executionMode().name());
        entity.setTriggerType(record.triggerType().name());
        entity.setScheduledFireAt(record.scheduledFireAt());
        entity.setActualFireAt(record.actualFireAt());
        entity.setNodeId(record.nodeId());
        entity.setFireInstanceKey(record.fireInstanceKey());
        entity.setTraceId(record.traceId());
        entity.setStatus(record.status().name());
        entity.setAsyncJobId(record.asyncJobId());
        entity.setResultSummary(json.writeJson(record.resultSummary()));
        entity.setErrorCode(record.errorCode());
        entity.setErrorMessage(record.errorMessage());
        entity.setFinishedAt(record.finishedAt());
        entity.setCreatedAt(record.createdAt());
        entity.setUpdatedAt(record.updatedAt());
        entity.setVersionNo(record.versionNo());
        return entity;
    }

    public ScheduledTaskTriggerRecord toDomain(ScheduledTaskTriggerRecordEntity entity) {
        return ScheduledTaskTriggerRecord.rehydrate(
                entity.getId(),
                entity.getTenantId(),
                entity.getSourceAppId(),
                entity.getScheduleId(),
                entity.getDefinitionId(),
                ScheduledTaskSchedulerType.valueOf(entity.getSchedulerType()),
                ScheduledTaskExecutionMode.valueOf(entity.getExecutionMode()),
                ScheduledTaskTriggerType.valueOf(entity.getTriggerType()),
                entity.getScheduledFireAt(),
                entity.getActualFireAt(),
                entity.getNodeId(),
                entity.getFireInstanceKey(),
                requireTraceId(entity.getTraceId()),
                ScheduledTaskTriggerStatus.valueOf(entity.getStatus()),
                entity.getAsyncJobId(),
                json.readJson(entity.getResultSummary(), ScheduledTaskJsonSupport.MAP_TYPE, Map.of()),
                entity.getErrorCode(),
                entity.getErrorMessage(),
                entity.getFinishedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                ExecutionScope.valueOf(entity.getExecutionScope())
        );
    }



    private static String requireTraceId(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("traceId must not be blank");
        }
        return value;
    }
}
