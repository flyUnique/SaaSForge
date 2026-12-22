package io.saasforge.app.workflow.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.workflow.application.WorkflowManualStartService;
import io.saasforge.app.workflow.application.WorkflowManualStartService.WorkflowStartPreview;
import io.saasforge.app.workflow.application.WorkflowManualStartService.WorkflowStartReceipt;
import io.saasforge.app.workflow.application.WorkflowManualStartService.WorkflowStartRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workflows/runs/manual")
@RequirePrincipal(PrincipalType.SYS_USER)
public class WorkflowManualStartController {
    private final WorkflowManualStartService service;

    public WorkflowManualStartController(WorkflowManualStartService service) {
        this.service = service;
    }

    @GetMapping("/preview")
    @RequirePermission(permissionCode = "workflow:run:start", resourceCode = "workflow:run", scope = DataScopeType.ALL)
    public WebResponse<WorkflowStartPreview> preview(@RequestParam String flowCode) {
        return WebResponse.success(service.preview(SecurityContextHolder.requireContext(), flowCode));
    }

    @PostMapping
    @RequirePermission(permissionCode = "workflow:run:start", resourceCode = "workflow:run", scope = DataScopeType.ALL)
    public WebResponse<WorkflowStartReceipt> start(@RequestBody WorkflowStartRequest request) {
        return WebResponse.success(service.submit(SecurityContextHolder.requireContext(), request));
    }

    @GetMapping("/receipts/{requestId}")
    @RequirePermission(permissionCode = "workflow:run:start", resourceCode = "workflow:run", scope = DataScopeType.ALL)
    public WebResponse<WorkflowStartReceipt> receipt(@PathVariable String requestId) {
        return WebResponse.success(service.receipt(SecurityContextHolder.requireContext(), requestId));
    }
}
