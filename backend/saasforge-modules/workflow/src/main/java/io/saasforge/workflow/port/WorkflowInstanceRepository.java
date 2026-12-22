package io.saasforge.workflow.port;

import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstancePageQuery;

import java.util.Optional;
import java.util.List;

public interface WorkflowInstanceRepository {

    void save(WorkflowInstance instance);

    Optional<WorkflowInstance> findById(Long instanceId);

    Optional<WorkflowInstance> findById(Long tenantId, Long instanceId);

    default Optional<WorkflowInstance> findById(Long sourceAppId, Long tenantId, Long instanceId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return findById(tenantId, instanceId).filter(instance -> sourceAppId.equals(instance.sourceAppId()));
    }

    Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId);

    WorkflowInstancePage page(WorkflowInstancePageQuery query);

    boolean existsActiveByTemplate(Long sourceAppId, Long tenantId, String flowCode, int flowVersion);

    /** Conservative APP-template archive predicate across tenants; exposes no tenant data. */
    boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion);

    default Optional<WorkflowInstance> findByIdForUpdate(Long sourceAppId, Long tenantId, Long instanceId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return findByIdForUpdate(tenantId, instanceId).filter(instance -> sourceAppId.equals(instance.sourceAppId()));
    }

    default List<WorkflowInstance> findByIds(Long tenantId, List<Long> instanceIds) {
        return java.util.Objects.requireNonNull(instanceIds, "instanceIds must not be null").stream()
                .flatMap(id -> findById(tenantId, id).stream()).toList();
    }

    default List<WorkflowInstance> findByIds(Long sourceAppId, Long tenantId, List<Long> instanceIds) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return java.util.Objects.requireNonNull(instanceIds, "instanceIds must not be null").stream()
                .flatMap(id -> findById(sourceAppId, tenantId, id).stream()).toList();
    }

}
