package io.saasforge.workflow.adapter.transaction;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateChangeAction;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateManagementService;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.core.template.WorkflowTemplateReleasePreparation;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

public class SpringTransactionalWorkflowTemplateManagementUseCase
        implements WorkflowTemplateManagementUseCase {

    private final WorkflowTemplateManagementService service;
    private final WorkflowTemplateTransitionValidator changeRecorder;

    public SpringTransactionalWorkflowTemplateManagementUseCase(
            WorkflowTemplateManagementService service,
            WorkflowTemplateTransitionValidator changeRecorder
    ) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.changeRecorder = Objects.requireNonNull(changeRecorder, "changeRecorder must not be null");
    }

    @Override
    @Transactional
    public WorkflowTemplate createDraft(CreateWorkflowTemplateDraftCommand command) {
        WorkflowTemplate template = service.createDraft(command);
        changeRecorder.verify(command.context(), null, template, WorkflowTemplateChangeAction.DRAFT_CREATED);
        return template;
    }

    @Override
    @Transactional
    public WorkflowTemplate updateDraft(UpdateWorkflowTemplateDraftCommand command) {
        WorkflowTemplate before = service.get(command.context(), command.flowCode(), command.version(), command.scope());
        if (!new WorkflowTemplateContentHasher().revisionDigest(before).equals(command.expectedRevisionDigest())) {
            throw io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority.versionConflict();
        }
        WorkflowTemplate template = service.updateDraft(command);
        if (!new WorkflowTemplateContentHasher().revisionDigest(template).equals(command.expectedRevisionDigest())) {
            changeRecorder.verify(command.context(), before, template, WorkflowTemplateChangeAction.DRAFT_UPDATED);
        }
        return template;
    }



    @Override
    public WorkflowTemplate publish(SecurityContext context, String flowCode, int version,
            MetadataScope scope, String expectedAuthoringDigest, String expectedRevisionDigest) {
        return service.publish(context, flowCode, version, scope, expectedAuthoringDigest, expectedRevisionDigest);
    }


    @Override
    public WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        return service.archive(context, flowCode, version, scope);
    }

    @Override
    public WorkflowTemplateReleasePreparation preparePublish(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        return service.preparePublish(context, flowCode, version, scope);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowTemplate get(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        return service.get(context, flowCode, version, scope);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowTemplateCatalogPage page(SecurityContext context, WorkflowTemplateCatalogQuery query) {
        return service.page(context, query);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowTemplateVersionItem> listVersions(SecurityContext context, String flowCode, MetadataScope scope) {
        return service.listVersions(context, flowCode, scope);
    }

    @Override
    public WorkflowTemplateValidationResult validateDraft(CreateWorkflowTemplateDraftCommand command) {
        return service.validateDraft(command);
    }

    @Override
    public WorkflowTemplateValidationResult validateDraft(SecurityContext context, WorkflowTemplate snapshot) {
        return service.validateDraft(context, snapshot);
    }
}
