package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;

import java.util.Objects;

public final class WorkflowInstanceEntityConverter {


    public WorkflowInstanceEntity toInstanceEntity(WorkflowInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        WorkflowInstanceEntity entity = new WorkflowInstanceEntity();
        entity.setId(instance.instanceId());
        entity.setTenantId(instance.tenantId());
        entity.setSourceAppId(instance.sourceAppId());
        entity.setFlowCode(instance.flowCode());
        entity.setFlowMode(instance.flowMode().name());
        entity.setFlowVersion(instance.flowVersion());
        entity.setTemplateId(instance.templateId());
        entity.setExpectedContentHash(instance.expectedContentHash());
        entity.setStatus(instance.status().name());
        entity.setStartedAt(instance.startedAt());
        entity.setCompletedAt(instance.completedAt());
        entity.setCancelledAt(instance.cancelledAt());
        entity.setCreatedAt(instance.createdAt());
        entity.setUpdatedAt(instance.updatedAt());
        entity.setVersionNo(instance.versionNo());
        return entity;
    }

    public WorkflowInstance toDomain(WorkflowInstanceEntity instanceEntity) {
        Objects.requireNonNull(instanceEntity, "instanceEntity must not be null");
        return new WorkflowInstance(instanceEntity.getTenantId(),
                instanceEntity.getSourceAppId(),
                instanceEntity.getId(),
                instanceEntity.getFlowCode(),
                WorkflowFlowMode.valueOf(Objects.requireNonNull(instanceEntity.getFlowMode(), "flowMode")),
                instanceEntity.getFlowVersion(),
                WorkflowInstanceStatus.valueOf(instanceEntity.getStatus()),
                instanceEntity.getStartedAt(),
                instanceEntity.getCompletedAt(),
                instanceEntity.getCancelledAt(),
                instanceEntity.getCreatedAt(),
                instanceEntity.getUpdatedAt(),
                instanceEntity.getVersionNo(),
                instanceEntity.getTemplateId(),
                instanceEntity.getExpectedContentHash());
    }

}
