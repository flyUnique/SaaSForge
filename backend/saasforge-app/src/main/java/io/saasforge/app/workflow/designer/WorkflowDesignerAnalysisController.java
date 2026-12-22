package io.saasforge.app.workflow.designer;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workflows/designer")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowDesignerAnalysisController {
    private final WorkflowDesignerAnalysisService analysis;
    private final WorkflowDesignerNodeTestService samples;

    public WorkflowDesignerAnalysisController(WorkflowDesignerAnalysisService analysis, WorkflowDesignerNodeTestService samples) {
        this.analysis = analysis;
        this.samples = samples;
    }

    @PostMapping("/analysis")
    @RequirePermission(permissionCode = "workflow:template:edit", resourceCode = "workflow:template", scope = DataScopeType.ALL)
    public WebResponse<WorkflowDesignerAnalysisResponse> analyze(@RequestBody WorkflowDesignerAnalysisRequest request) {
        return WebResponse.success(analysis.analyze(SecurityContextHolder.requireContext(), request));
    }

    @PostMapping("/node-tests")
    @RequirePermission(permissionCode = "workflow:template:edit", resourceCode = "workflow:template", scope = DataScopeType.ALL)
    public WebResponse<WorkflowDesignerNodeTestResponse> test(@RequestBody WorkflowDesignerNodeTestRequest request) {
        return WebResponse.success(samples.test(SecurityContextHolder.requireContext(), request));
    }

    @GetMapping("/node-tests/{jobId}")
    @RequirePermission(permissionCode = "workflow:template:edit", resourceCode = "workflow:template", scope = DataScopeType.ALL)
    public WebResponse<WorkflowDesignerNodeTestResponse> get(@PathVariable Long jobId) {
        return WebResponse.success(samples.get(SecurityContextHolder.requireContext(), jobId));
    }
}
