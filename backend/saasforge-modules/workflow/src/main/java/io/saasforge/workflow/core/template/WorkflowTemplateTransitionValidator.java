package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.workflow.port.WorkflowTemplateRepository;

import java.util.Objects;

/** Verifies that an exact native transition was persisted before returning it to its caller. */
public final class WorkflowTemplateTransitionValidator {

    private final WorkflowTemplateRepository templates;

    public WorkflowTemplateTransitionValidator(WorkflowTemplateRepository templates) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
    }

    public void verify(
            SecurityContext context,
            WorkflowTemplate before,
            WorkflowTemplate template,
            WorkflowTemplateChangeAction action
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(template, "template must not be null");
        Objects.requireNonNull(action, "action must not be null");
        WorkflowTemplateReleaseAuthority.requirePersistedTarget(context, template);
        verifyPersisted(before, template, action);
    }

    public void verifyInstallation(SecurityContext original, MetadataOwnerAuthorizationPort.Authorization authorization,
            WorkflowTemplate before, WorkflowTemplate template, WorkflowTemplateChangeAction action) {
        Objects.requireNonNull(authorization, "authorization");
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(action, "action");
        WorkflowTemplateReleaseAuthority.requireActor(original);
        var owner = authorization.owner();
        if (owner.scope().equals(MetadataScope.GLOBAL) || !original.appId().equals(owner.appId()) || !template.appId().equals(owner.appId())
                || !Objects.equals(template.tenantId(), owner.tenantId()) || template.id() == null || template.id() <= 0
                || action != WorkflowTemplateChangeAction.PUBLISHED && action != WorkflowTemplateChangeAction.ARCHIVED) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "WORKFLOW_INSTALLATION_ACTION_OWNER_INVALID",
                    "Workflow installation action requires its authorized persisted owner");
        }
        verifyPersisted(before, template, action);
    }

    private void verifyPersisted(WorkflowTemplate before, WorkflowTemplate template, WorkflowTemplateChangeAction action) {
        WorkflowTemplate persisted = templates.findExactByVersion(template.appId(), template.tenantId(),
                template.flowCode(), template.version()).orElseThrow(WorkflowTemplateReleaseAuthority::versionConflict);
        if (!Objects.equals(template.id(), persisted.id()) || template.status() != persisted.status()
                || template.audit().versionNo() != persisted.audit().versionNo()) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        WorkflowTemplateStatus expectedStatus = switch (action) {
            case DRAFT_CREATED, DRAFT_UPDATED -> WorkflowTemplateStatus.DRAFT;
            case PUBLISHED -> WorkflowTemplateStatus.PUBLISHED;
            case ARCHIVED -> WorkflowTemplateStatus.ARCHIVED;
        };
        if (persisted.status() != expectedStatus) throw WorkflowTemplateReleaseAuthority.versionConflict();
        if (action == WorkflowTemplateChangeAction.DRAFT_CREATED) {
            if (before != null || persisted.audit().versionNo() != 0) throw WorkflowTemplateReleaseAuthority.versionConflict();
        } else {
            if (before == null || !Objects.equals(before.id(), persisted.id())
                    || !Objects.equals(before.appId(), persisted.appId()) || !Objects.equals(before.tenantId(), persisted.tenantId())
                    || !before.flowCode().equals(persisted.flowCode()) || before.version() != persisted.version()
                    || before.audit().versionNo() == Long.MAX_VALUE
                    || before.audit().versionNo() + 1 != persisted.audit().versionNo()) {
                throw WorkflowTemplateReleaseAuthority.versionConflict();
            }
            boolean validPrior = switch (action) {
                case DRAFT_CREATED -> false;
                case DRAFT_UPDATED -> before.status() == WorkflowTemplateStatus.DRAFT;
                case PUBLISHED -> before.status() == WorkflowTemplateStatus.DRAFT || before.status() == WorkflowTemplateStatus.SEALED;
                case ARCHIVED -> before.status() == WorkflowTemplateStatus.PUBLISHED;
            };
            if (!validPrior) throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
    }
}
