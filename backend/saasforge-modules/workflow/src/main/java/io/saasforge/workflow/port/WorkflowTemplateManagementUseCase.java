package io.saasforge.workflow.port;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowTemplateVersionItem;
import io.saasforge.workflow.core.template.WorkflowTemplateReleasePreparation;
import io.saasforge.metadata.MetadataScope;

import java.util.List;

public interface WorkflowTemplateManagementUseCase {

    WorkflowTemplate createDraft(CreateWorkflowTemplateDraftCommand command);

    WorkflowTemplate updateDraft(UpdateWorkflowTemplateDraftCommand command);

    WorkflowTemplate publish(SecurityContext context, String flowCode, int version,
            MetadataScope scope, String expectedAuthoringDigest, String expectedRevisionDigest);

    WorkflowTemplateReleasePreparation preparePublish(SecurityContext context, String flowCode, int version, MetadataScope scope);

    WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope);

    WorkflowTemplate get(SecurityContext context, String flowCode, int version, MetadataScope scope);

    WorkflowTemplateCatalogPage page(SecurityContext context, WorkflowTemplateCatalogQuery query);

    List<WorkflowTemplateVersionItem> listVersions(SecurityContext context, String flowCode, MetadataScope scope);

    WorkflowTemplateValidationResult validateDraft(CreateWorkflowTemplateDraftCommand command);

    WorkflowTemplateValidationResult validateDraft(SecurityContext context, WorkflowTemplate snapshot);
}
