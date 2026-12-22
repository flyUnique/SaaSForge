package io.saasforge.app.sandbox.web;

import io.saasforge.app.sandbox.web.SandboxManagementDtos.EventResponse;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.InstanceResponse;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.OperationResponse;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.PageResponse;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.ProcessResponse;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.ReconcileRequest;
import io.saasforge.app.sandbox.web.SandboxManagementDtos.TerminateRequest;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.management.SandboxManagementQuery;
import io.saasforge.sandbox.application.management.SandboxManagementQueryService;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

@RestController
@RequestMapping("/api/v1/sandboxes")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
public class SandboxManagementController {

    private static final String INSTANCE_RESOURCE = "sandbox:instance";
    private static final String OPERATION_RESOURCE = "sandbox:operation";

    private final SandboxManagementQueryService service;

    public SandboxManagementController(SandboxManagementQueryService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "sandbox:instance:read",
            resourceCode = INSTANCE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResponse<InstanceResponse>> list(
            @RequestParam(required = false) SandboxInstanceStatus status,
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String ownerType,
            @RequestParam(required = false) String ownerRef,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        SandboxManagementQuery query = new SandboxManagementQuery(
                scope(context),
                status,
                providerCode,
                ownerType,
                ownerRef,
                null,
                null,
                limit
        ).withCursor(cursor);
        return WebResponse.success(PageResponse.instances(service.list(query)));
    }

    @GetMapping("/{sandboxId}")
    @RequirePermission(
            permissionCode = "sandbox:instance:read",
            resourceCode = INSTANCE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<InstanceResponse> get(@PathVariable Long sandboxId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> InstanceResponse.from(service.get(scope(context), sandboxId)));
    }

    @GetMapping("/{sandboxId}/processes")
    @RequirePermission(
            permissionCode = "sandbox:instance:read",
            resourceCode = INSTANCE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResponse<ProcessResponse>> processes(
            @PathVariable Long sandboxId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> PageResponse.processes(service.processes(scope(context), sandboxId, cursor, limit)));
    }

    @GetMapping("/{sandboxId}/operations")
    @RequirePermission(permissionCode = "sandbox:instance:read", resourceCode = INSTANCE_RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<PageResponse<OperationResponse>> operations(
            @PathVariable Long sandboxId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> PageResponse.operations(service.operations(scope(context), sandboxId, cursor, limit)));
    }

    @GetMapping("/{sandboxId}/events")
    @RequirePermission(
            permissionCode = "sandbox:instance:read",
            resourceCode = INSTANCE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResponse<EventResponse>> events(
            @PathVariable Long sandboxId,
            @RequestParam(required = false) Long afterSequence,
            @RequestParam(defaultValue = "20") int limit
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> PageResponse.events(service.events(scope(context), sandboxId, afterSequence, limit)));
    }

    @PostMapping("/{sandboxId}/terminate")
    @RequirePermission(
            permissionCode = "sandbox:instance:operate",
            resourceCode = INSTANCE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<InstanceResponse> terminate(
            @PathVariable Long sandboxId,
            @RequestBody TerminateRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> InstanceResponse.from(service.terminate(
                scope(context),
                actor(context),
                sandboxId,
                requireExpectedVersion(request.expectedVersionNo()),
                request.reason(),
                idempotencyKey(request.idempotencyKey(), sandboxId, request.expectedVersionNo())
        )));
    }

    @PostMapping("/{sandboxId}/operations/{operationId}/reconcile")
    @RequirePermission(
            permissionCode = "sandbox:operation:reconcile",
            resourceCode = OPERATION_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<OperationResponse> reconcile(
            @PathVariable Long sandboxId,
            @PathVariable Long operationId,
            @RequestBody ReconcileRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return sandbox(() -> {
            SandboxOperationView operation = service.reconcile(
                    scope(context),
                    actor(context),
                    sandboxId,
                    operationId,
                    requireExpectedVersion(request.expectedVersionNo())
            );
            return OperationResponse.from(operation);
        });
    }

    private static SandboxRuntimeScope scope(SecurityContext context) {
        return new SandboxRuntimeScope(context.tenantId(), context.appId());
    }

    private static SandboxActorRef actor(SecurityContext context) {
        return new SandboxActorRef(
                context.actor().actorType().name(),
                context.actor().actorId()
        );
    }

    private static Long requireExpectedVersion(Long expectedVersionNo) {
        if (expectedVersionNo == null || expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        return expectedVersionNo;
    }

    private static String idempotencyKey(String idempotencyKey, Long sandboxId, Long expectedVersionNo) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            return idempotencyKey;
        }
        return "sandbox-management-terminate-" + sandboxId + "-" + expectedVersionNo;
    }

    static <T> WebResponse<T> sandbox(SandboxCall<T> call) {
        try {
            return WebResponse.success(call.get());
        } catch (SandboxException exception) {
            throw applicationException(exception);
        }
    }

    private static ApplicationException applicationException(SandboxException exception) {
        String code = exception.error().code();
        ErrorType type;
        if (code.endsWith("NOT_FOUND")) {
            type = ErrorType.NOT_FOUND;
        } else if ("SANDBOX_VERSION_CONFLICT".equals(code)
                || exception.error().category() == SandboxErrorCategory.LEASE_LOST) {
            type = ErrorType.CONFLICT;
        } else {
            type = ErrorType.BAD_REQUEST;
        }
        return new ApplicationException(type, code, exception.error().safeMessage());
    }

    @FunctionalInterface
    interface SandboxCall<T> {
        T get();
    }
}
