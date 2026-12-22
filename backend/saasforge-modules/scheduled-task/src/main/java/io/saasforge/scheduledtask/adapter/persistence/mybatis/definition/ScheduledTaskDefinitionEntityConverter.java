package io.saasforge.scheduledtask.adapter.persistence.mybatis.definition;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.ScheduledTaskJsonSupport;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;

import java.util.Map;

public final class ScheduledTaskDefinitionEntityConverter {

    private final ScheduledTaskJsonSupport json;

    public ScheduledTaskDefinitionEntityConverter(ObjectMapper objectMapper) {
        this.json = new ScheduledTaskJsonSupport(objectMapper);
    }

    public ScheduledTaskDefinitionEntity toEntity(ScheduledTaskDefinition definition) {
        ScheduledTaskDefinitionEntity entity = new ScheduledTaskDefinitionEntity();
        entity.setId(definition.id());
        entity.setAppId(definition.appId());
        entity.setMetadataScope(definition.metadataScope().name());
        entity.setCreatedByType(definition.createdBy().type().name());
        entity.setCreatedById(definition.createdBy().id());
        entity.setCreatedByReference(definition.createdBy().reference());
        entity.setUpdatedByType(definition.updatedBy().type().name());
        entity.setUpdatedById(definition.updatedBy().id());
        entity.setUpdatedByReference(definition.updatedBy().reference());
        entity.setTaskCode(definition.taskCode());
        entity.setTaskName(definition.taskName());
        entity.setTaskSource(definition.taskSource().name());
        entity.setHandlerKey(definition.handlerKey());
        entity.setDefaultExecutionMode(definition.defaultExecutionMode().name());
        entity.setDefaultScheduleType(definition.defaultScheduleType().name());
        entity.setDefaultCronExpression(definition.defaultCronExpression());
        entity.setDefaultFixedDelaySeconds(ScheduledTaskJsonSupport.seconds(definition.defaultFixedDelay()));
        entity.setDefaultTimezone(definition.defaultTimezone());
        entity.setParamSchema(json.writeJson(definition.paramSchema()));
        entity.setDefaultPayload(json.writeJson(definition.defaultPayload()));
        entity.setAllowTenantSchedule(definition.allowTenantSchedule());
        entity.setStatus(definition.status().name());
        entity.setCreatedAt(definition.createdAt());
        entity.setUpdatedAt(definition.updatedAt());
        entity.setVersionNo(definition.versionNo());
        return entity;
    }

    public ScheduledTaskDefinition toDomain(ScheduledTaskDefinitionEntity entity) {
        ScheduledTaskDefinitionDescriptor descriptor = new ScheduledTaskDefinitionDescriptor(
                entity.getTaskCode(),
                entity.getTaskName(),
                ScheduledTaskSource.valueOf(entity.getTaskSource()),
                entity.getHandlerKey(),
                ScheduledTaskExecutionMode.valueOf(entity.getDefaultExecutionMode()),
                ScheduledTaskScheduleType.valueOf(entity.getDefaultScheduleType()),
                entity.getDefaultCronExpression(),
                ScheduledTaskJsonSupport.duration(entity.getDefaultFixedDelaySeconds()),
                entity.getDefaultTimezone(),
                json.readJson(entity.getParamSchema(), ScheduledTaskJsonSupport.MAP_TYPE, Map.of()),
                json.readJson(entity.getDefaultPayload(), ScheduledTaskJsonSupport.MAP_TYPE, Map.of()),
                entity.isAllowTenantSchedule()
        );
        return ScheduledTaskDefinition.rehydrate(
                entity.getId(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getAppId(),
                descriptor,
                ScheduledTaskDefinitionStatus.valueOf(entity.getStatus()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                new ScheduledTaskDefinitionActor(PrincipalType.valueOf(entity.getCreatedByType()),
                        entity.getCreatedById(), entity.getCreatedByReference()),
                new ScheduledTaskDefinitionActor(PrincipalType.valueOf(entity.getUpdatedByType()),
                        entity.getUpdatedById(), entity.getUpdatedByReference())
        );
    }
}
