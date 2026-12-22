package io.saasforge.app.workflow.authority;

import java.util.Optional;

public interface WorkflowRunExecutionAuthorityRepository {

    void insert(WorkflowRunExecutionAuthority authority);

    Optional<WorkflowRunExecutionAuthority> find(Long tenantId, Long sourceAppId, Long workflowInstanceId);
}
