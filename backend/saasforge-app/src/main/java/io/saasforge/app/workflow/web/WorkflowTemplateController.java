package io.saasforge.app.workflow.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.CreateWorkflowTemplateDraftCommand;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.template.UpdateWorkflowTemplateDraftCommand;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage;
import io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/workflow/templates")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowTemplateController implements io.saasforge.app.web.support.MetadataScopeQueryContract {

    private static final String RESOURCE_CODE = "workflow:template";

    private final WorkflowTemplateManagementUseCase useCase;

    public WorkflowTemplateController(WorkflowTemplateManagementUseCase useCase) {
        this.useCase = useCase;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<WorkflowTemplateCatalogResponse>> list(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") MetadataScope scope,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) WorkflowFlowMode flowMode,
            @RequestParam(required = false) WorkflowTemplateStatus status
    ) {
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        WorkflowTemplateCatalogPage page = useCase.page(context(), new WorkflowTemplateCatalogQuery(
                scope,
                pageRequest.pageNo(),
                pageRequest.pageSize(),
                keyword,
                flowMode,
                status
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(WorkflowTemplateCatalogResponse::from).toList(),
                page.total(), pageRequest
        ));
    }

    @GetMapping("/{flowCode}/versions/{version}")
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> get(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") MetadataScope scope,
            @PathVariable String flowCode,
            @PathVariable int version
    ) {
        return success(useCase.get(context(), flowCode, version, scope));
    }

    @GetMapping("/{flowCode}/versions")
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<WorkflowTemplateVersionResponse>> listVersions(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") MetadataScope scope,
            @PathVariable String flowCode
    ) {
        return WebResponse.success(useCase.listVersions(context(), flowCode, scope).stream()
                .map(WorkflowTemplateVersionResponse::from).toList());
    }

    @PostMapping("/validate")
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateValidationResult> validateDraft(
            @RequestBody WorkflowTemplateDraftRequest request
    ) {
        SecurityContext context = context();
        return WebResponse.success(useCase.validateDraft(new CreateWorkflowTemplateDraftCommand(
                context,
                request.scope(),
                "_validation",
                request.flowName(),
                request.flowMode(),
                request.toNodeTemplates(),
                request.graphDefinition()
        )));
    }

    @PostMapping("/{flowCode}/drafts")
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> createDraft(
            @PathVariable String flowCode,
            @RequestBody WorkflowTemplateDraftRequest request
    ) {
        SecurityContext context = context();
        return success(useCase.createDraft(new CreateWorkflowTemplateDraftCommand(
                context,
                request.scope(),
                flowCode,
                request.flowName(),
                request.flowMode(),
                request.toNodeTemplates(),
                request.graphDefinition()
        )));
    }

    @PutMapping("/{flowCode}/versions/{version}")
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> updateDraft(
            @PathVariable String flowCode,
            @PathVariable int version,
            @RequestBody WorkflowTemplateDraftRequest request
    ) {
        SecurityContext context = context();
        return success(useCase.updateDraft(new UpdateWorkflowTemplateDraftCommand(
                context,
                request.scope(),
                flowCode,
                version,
                request.flowName(),
                request.toNodeTemplates(),
                request.graphDefinition(),
                request.expectedAuthoringDigest(),
                request.expectedRevisionDigest()
        )));
    }

    @PostMapping("/{flowCode}/versions/{version}/publish")
    @RequirePermission(
            permissionCode = "workflow:template:publish",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> publish(
            @PathVariable String flowCode,
            @PathVariable int version,
            @RequestBody WorkflowTemplatePublishRequest request
    ) {
        return success(useCase.publish(context(), flowCode, version, request.scope(),
                request.expectedAuthoringDigest(), request.expectedRevisionDigest()));
    }

    @PostMapping("/{flowCode}/versions/{version}/archive")
    @RequirePermission(
            permissionCode = "workflow:template:publish",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowTemplateResponse> archive(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") MetadataScope scope,
            @PathVariable String flowCode,
            @PathVariable int version
    ) {
        return success(useCase.archive(context(), flowCode, version, scope));
    }

    private SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    private WebResponse<WorkflowTemplateResponse> success(WorkflowTemplate template) {
        return WebResponse.success(WorkflowTemplateResponse.from(template));
    }
}
