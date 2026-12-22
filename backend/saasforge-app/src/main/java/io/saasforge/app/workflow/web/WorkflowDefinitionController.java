package io.saasforge.app.workflow.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/workflows/definitions")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowDefinitionController {

    private final WorkflowTemplateManagementUseCase useCase;

    public WorkflowDefinitionController(WorkflowTemplateManagementUseCase useCase) {
        this.useCase = Objects.requireNonNull(useCase, "useCase must not be null");
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = "workflow:template",
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> createDefinition(
            @RequestBody CreateWorkflowDefinitionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(WorkflowTemplateResponse.from(useCase.createDraft(new CreateWorkflowTemplateDraftCommand(
                context,
                request.scope(),
                request.flowCode(),
                request.flowName(),
                request.flowMode(),
                request.toNodeTemplates(),
                request.graphDefinition()
        ))));
    }

    public record CreateWorkflowDefinitionRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope,
            String flowCode,
            String flowName,
            WorkflowFlowMode flowMode,
            List<WorkflowTemplateDraftRequest.WorkflowTemplateNodeRequest> nodes,
            WorkflowGraphDefinition graphDefinition
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {

        public CreateWorkflowDefinitionRequest {
            Objects.requireNonNull(scope, "scope must not be null");
        }

        private List<WorkflowNodeTemplate> toNodeTemplates() {
            return new WorkflowTemplateDraftRequest(scope, flowName, flowMode, nodes, graphDefinition, null, null).toNodeTemplates();
        }


        }
}
