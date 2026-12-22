package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;

import java.util.Objects;

/** Shared trusted identity checks for preparation, finalization and persisted transition validation. */
public final class WorkflowTemplateReleaseAuthority {
    private WorkflowTemplateReleaseAuthority() { }

    public static void requireActor(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        PrincipalType type = context.actor().actorType();
        if (context.appId() <= 0 || context.tenantId() <= 0 || context.actor().actorId() == null || context.actor().actorId() <= 0
                || type != PrincipalType.SYS_USER) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "WORKFLOW_TEMPLATE_ACTOR_INVALID",
                    "Workflow template changes require a trusted SYS_USER");
        }
    }

    public static Long owner(SecurityContext context, MetadataScope scope) {
        requireActor(context);
        return new io.saasforge.metadata.MetadataOwner(scope, context.appId(), scope == MetadataScope.TENANT ? context.tenantId() : null)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT)).tenantId();
    }

    public static void requireScope(SecurityContext context, Long appId, Long ownerTenantId) {
        requireActor(context);
        if (!context.appId().equals(appId) || ownerTenantId != null && !context.tenantId().equals(ownerTenantId)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "WORKFLOW_TEMPLATE_SCOPE_MISMATCH",
                    "Workflow template scope does not match trusted context");
        }
    }

    public static void requirePersistedTarget(SecurityContext context, WorkflowTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        requireScope(context, template.appId(), template.tenantId());
        if (template.id() == null || template.id() <= 0) {
            throw new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_IDENTITY_INVALID",
                    "Workflow template requires a persisted identity");
        }
    }

    public static void requireExact(WorkflowTemplate template, Long appId, Long owner, String flowCode, int version) {
        if (!Objects.equals(template.appId(), appId) || !Objects.equals(template.tenantId(), owner)
                || !template.flowCode().equals(flowCode) || template.version() != version) {
            throw versionConflict();
        }
    }

    public static ApplicationException versionConflict() {
        return new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_VERSION_CONFLICT",
                "Workflow template changed concurrently; retry the request");
    }
}
