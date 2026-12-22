package io.saasforge.app.workflow.designer;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;
import io.saasforge.metadata.MetadataScope;

@RestController
@RequestMapping("/api/v1/workflows/designer/catalog")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowDesignerCatalogController implements io.saasforge.app.web.support.MetadataScopeQueryContract {

    private static final String RESOURCE_CODE = "workflow:template";

    private final WorkflowDesignerCatalogService service;

    public WorkflowDesignerCatalogController(WorkflowDesignerCatalogService service) {
        this.service = service;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "workflow:template:edit",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<WorkflowDesignerCatalogService.WorkflowDesignerCatalog> catalog(@io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") MetadataScope scope) {
        return WebResponse.success(service.catalog(SecurityContextHolder.requireContext(), scope));
    }
}
