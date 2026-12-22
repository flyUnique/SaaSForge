package io.saasforge.workflow.adapter.memory;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.port.WorkflowInstanceRepository;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class InMemoryWorkflowInstanceRepository implements WorkflowInstanceRepository {
        @Override
        public io.saasforge.workflow.core.WorkflowInstancePage page(io.saasforge.workflow.core.WorkflowInstancePageQuery query) {
            throw new AssertionError("Unused test capability: WorkflowInstanceRepository.page");
        }




    private final Map<Long, WorkflowInstance> instances = new LinkedHashMap<>();

    @Override
    public synchronized void save(WorkflowInstance instance) {
        WorkflowInstance existing = instances.get(instance.instanceId());
        if (existing != null && (!existing.sourceAppId().equals(instance.sourceAppId())
                || !existing.tenantId().equals(instance.tenantId())
                || !existing.flowCode().equals(instance.flowCode())
                || existing.flowVersion() != instance.flowVersion()
                || existing.flowMode() != instance.flowMode()
                || !Objects.equals(existing.templateId(), instance.templateId())
                || !Objects.equals(existing.expectedContentHash(), instance.expectedContentHash()))) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_INSTANCE_IDENTITY_CONFLICT",
                    "Workflow instance identity cannot be changed");
        }
        instances.put(instance.instanceId(), instance);
    }

    @Override
    public synchronized Optional<WorkflowInstance> findById(Long instanceId) {
        return Optional.ofNullable(instances.get(instanceId));
    }

    @Override
    public synchronized Optional<WorkflowInstance> findById(Long tenantId, Long instanceId) {
        return Optional.ofNullable(instances.get(instanceId))
                .filter(instance -> instance.tenantId().equals(tenantId));
    }

    @Override
    public synchronized Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId) {
        return findById(tenantId, instanceId);
    }

    @Override
    public synchronized boolean existsActiveByTemplate(
            Long sourceAppId,
            Long tenantId,
            String flowCode,
            int flowVersion
    ) {
        return instances.values().stream()
                .anyMatch(instance -> instance.sourceAppId().equals(sourceAppId)
                        && instance.tenantId().equals(tenantId)
                        && instance.flowCode().equals(flowCode)
                        && instance.flowVersion() == flowVersion
                        && instance.status() == WorkflowInstanceStatus.ACTIVE);
    }

    @Override
    public synchronized boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion) {
        if (sourceAppId == null || sourceAppId <= 0 || flowCode == null || flowCode.isBlank() || flowVersion <= 0) {
            throw new IllegalArgumentException("App-wide active workflow predicate requires a positive App/version and nonblank flowCode");
        }
        return instances.values().stream().anyMatch(instance -> instance.sourceAppId().equals(sourceAppId)
                && instance.flowCode().equals(flowCode) && instance.flowVersion() == flowVersion
                && instance.status() == WorkflowInstanceStatus.ACTIVE);
    }
}
