package io.saasforge.app.workflow.authority.persistence;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

public final class WorkflowRunExecutionAuthorityEntityConverter {

    public WorkflowRunExecutionAuthorityEntity toEntity(WorkflowRunExecutionAuthority authority) {
        WorkflowRunExecutionAuthority aggregate = Objects.requireNonNull(
                authority,
                "authority must not be null"
        );
        AgentRunIdentitySnapshot identity = aggregate.identitySnapshot();
        WorkflowRunExecutionAuthorityEntity entity = new WorkflowRunExecutionAuthorityEntity();
        entity.setTenantId(aggregate.tenantId());
        entity.setSourceAppId(aggregate.sourceAppId());
        entity.setWorkflowInstanceId(aggregate.workflowInstanceId());
        entity.setAppCode(identity.appCode());
        entity.setAppName(identity.appName());
        entity.setAppVersion(identity.appVersion());
        entity.setPrincipalType(identity.principalType().name());
        entity.setPrincipalId(identity.principalId());
        entity.setAuthenticationMethod(identity.authenticationMethod().name());
        entity.setSessionId(identity.sessionId());
        entity.setTraceId(identity.traceId());
        entity.setRoleDigest(identity.roleDigest());
        entity.setPermissionDigest(identity.permissionDigest());
        entity.setDataScopeDigest(identity.dataScopeDigest());
        entity.setOrgContextDigest(identity.orgContextDigest());
        entity.setCreatedAt(aggregate.createdAt());
        if (aggregate.manualStart() != null) {
            entity.setManualStartRequestId(aggregate.manualStart().requestId());
            entity.setManualStartDigest(aggregate.manualStart().digest());
        }
        return entity;
    }

    public WorkflowRunExecutionAuthority toAggregate(WorkflowRunExecutionAuthorityEntity entity) {
        WorkflowRunExecutionAuthorityEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowRunExecutionAuthority(
                row.getTenantId(),
                row.getSourceAppId(),
                row.getWorkflowInstanceId(),
                new AgentRunIdentitySnapshot(
                        row.getSourceAppId(),
                        row.getAppCode(),
                        row.getAppName(),
                        row.getAppVersion(),
                        row.getTenantId(),
                        PrincipalType.valueOf(row.getPrincipalType()),
                        row.getPrincipalId(),
                        AuthenticationMethod.valueOf(row.getAuthenticationMethod()),
                        row.getSessionId(),
                        row.getTraceId(),
                        row.getRoleDigest(),
                        row.getPermissionDigest(),
                        row.getDataScopeDigest(),
                        row.getOrgContextDigest()
                ),
                row.getCreatedAt(),
                row.getManualStartRequestId() == null ? null :
                        new WorkflowRunExecutionAuthority.ManualStart(row.getManualStartRequestId(), row.getManualStartDigest())
        );
    }
}
