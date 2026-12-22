package io.saasforge.app.sandbox.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.sandbox.application.management.SandboxInteractionRequests;
import io.saasforge.sandbox.application.management.SandboxInteractionService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Objects;

import static io.saasforge.app.sandbox.web.SandboxManagementController.sandbox;

@RestController
@RequestMapping("/api/v1/sandboxes")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
public class SandboxInteractionController {
    private final SandboxInteractionService service;

    public SandboxInteractionController(SandboxInteractionService service) {
        this.service = Objects.requireNonNull(service);
    }

    @PostMapping
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.InstanceResponse> create(@RequestBody SandboxInteractionRequests.Create request) {
        return sandbox(() -> SandboxManagementDtos.InstanceResponse.from(service.create(SecurityContextHolder.requireContext(), request)));
    }

    @PostMapping("/{sandboxId}/lifecycle")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.InstanceResponse> lifecycle(@PathVariable Long sandboxId,
            @RequestBody SandboxInteractionRequests.Lifecycle request) {
        return sandbox(() -> SandboxManagementDtos.InstanceResponse.from(service.lifecycle(SecurityContextHolder.requireContext(), sandboxId, request)));
    }

    @PostMapping("/{sandboxId}/processes")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.ProcessResponse> start(@PathVariable Long sandboxId,
            @RequestBody SandboxInteractionRequests.StartProcess request) {
        return sandbox(() -> SandboxManagementDtos.ProcessResponse.from(service.startProcess(SecurityContextHolder.requireContext(), sandboxId, request)));
    }

    @PostMapping("/{sandboxId}/processes/{processId}/actions")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.OperationResponse> process(@PathVariable Long sandboxId, @PathVariable Long processId,
            @RequestBody SandboxInteractionRequests.Process request) {
        return sandbox(() -> SandboxManagementDtos.OperationResponse.from(service.process(SecurityContextHolder.requireContext(), sandboxId, processId, request)));
    }

    @PostMapping("/{sandboxId}/files/actions")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.OperationResponse> file(@PathVariable Long sandboxId,
            @RequestBody SandboxInteractionRequests.File request) {
        return sandbox(() -> SandboxManagementDtos.OperationResponse.from(service.file(SecurityContextHolder.requireContext(), sandboxId, request)));
    }

    @PostMapping("/{sandboxId}/ports/actions")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.OperationResponse> port(@PathVariable Long sandboxId,
            @RequestBody SandboxInteractionRequests.Port request) {
        return sandbox(() -> SandboxManagementDtos.OperationResponse.from(service.port(SecurityContextHolder.requireContext(), sandboxId, request)));
    }

    @GetMapping("/{sandboxId}/operations/{operationId}")
    @RequirePermission(permissionCode = "sandbox:instance:read", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public WebResponse<SandboxManagementDtos.OperationResponse> operation(@PathVariable Long sandboxId, @PathVariable Long operationId) {
        return sandbox(() -> SandboxManagementDtos.OperationResponse.from(service.operation(SecurityContextHolder.requireContext(), sandboxId, operationId)));
    }

    @GetMapping("/{sandboxId}/operations/{operationId}/result")
    @RequirePermission(permissionCode = "sandbox:instance:operate", resourceCode = "sandbox:instance", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<ResultResponse>> result(@PathVariable Long sandboxId, @PathVariable Long operationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sandbox(() -> {
            var result = service.result(SecurityContextHolder.requireContext(), sandboxId, operationId);
            return new ResultResponse(SandboxManagementDtos.OperationResponse.from(result.operation()),
                    result.result() == null ? null : new PayloadResponse(result.result().payloadKind(), result.result().payload()));
        }));
    }

    record ResultResponse(SandboxManagementDtos.OperationResponse operation, PayloadResponse result) { }
    record PayloadResponse(String payloadKind, Map<String, Object> payload) { }
}
