package io.saasforge.app.workflow.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;

import java.util.List;
import java.util.Map;

public final class WorkflowHttpProfileAccess {
    private final CurrentCredentialUser users;
    private final WorkflowHttpExecutionAuthority authority;

    WorkflowHttpProfileAccess(CurrentCredentialUser users, WorkflowHttpExecutionAuthority authority) {
        this.users = users;
        this.authority = authority;
    }

    public static boolean canSelect(SecurityContext context) {
        return context.hasPermission(WorkflowHttpExecutionAuthority.PROFILE_READ)
                && context.hasPermission(WorkflowHttpExecutionAuthority.PROFILE_USE)
                && context.hasPermission(WorkflowHttpExecutionAuthority.MATERIAL_USE)
                && context.hasDataScope(WorkflowHttpExecutionAuthority.PROFILE_RESOURCE, DataScopeType.ALL);
    }

    public static Map<String, Object> catalogProbe() {
        return Map.of("http", Map.of("profileId", "1", "method", "GET", "path", "/", "timeoutSeconds", 1));
    }

    public static List<WorkflowTemplateValidationResult.Error> validateDraftSafety(SecurityContext context,
            WorkflowNodeTemplate node, WorkflowHttpProfileAccess access) {
        if (node.nodeType() != WorkflowNodeType.HTTP) { return List.of(); }
        try {
            WorkflowHttpRequest.validateDraftSafety(node.config(), profileId -> {
                if (access == null || !context.hasDataScope(WorkflowHttpExecutionAuthority.PROFILE_RESOURCE, DataScopeType.ALL)) {
                    throw WorkflowHttpExecutionAuthority.denied();
                }
                var reader = access.users.require(context, WorkflowHttpExecutionAuthority.PROFILE_READ);
                if (!reader.hasDataScope(WorkflowHttpExecutionAuthority.PROFILE_RESOURCE, DataScopeType.ALL)) {
                    throw WorkflowHttpExecutionAuthority.denied();
                }
                return access.authority.profileById(reader, profileId, false);
            });
            return List.of();
        } catch (ApplicationException | IllegalArgumentException | RefreshSessionException invalid) {
            return List.of(new WorkflowTemplateValidationResult.Error(WorkflowHttpRequest.CONFIG_INVALID,
                    "HTTP drafts require a relative path and ordinary headers from the selected Profile. GET cannot include a request body.",
                    node.nodeKey(), null, "http"));
        }
    }

    public String unavailableReason(SecurityContext context, Long tenantId, WorkflowNodeTemplate node) {
        WorkflowHttpRequest request;
        try {
            request = WorkflowHttpRequest.parse(node.config());
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return WorkflowHttpRequest.CONFIG_INVALID;
        }
        try {
            var user = users.require(context, WorkflowHttpExecutionAuthority.PROFILE_READ,
                    WorkflowHttpExecutionAuthority.PROFILE_USE, WorkflowHttpExecutionAuthority.MATERIAL_USE);
            if (!tenantId.equals(user.tenantId()) || !canSelect(user)) {
                return "WORKFLOW_HTTP_PROFILE_UNAVAILABLE";
            }
            authority.profile(user, request, false);
            return null;
        } catch (ApplicationException | IllegalArgumentException unavailable) {
            return "WORKFLOW_HTTP_PROFILE_UNAVAILABLE";
        }
    }
}
