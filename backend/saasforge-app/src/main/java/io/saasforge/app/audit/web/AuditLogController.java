package io.saasforge.app.audit.web;

import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.audit.application.AuditLogPage;
import io.saasforge.audit.application.AuditLogQuery;
import io.saasforge.audit.application.AuditLogQueryService;
import io.saasforge.audit.application.AuditLogView;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/audit/logs")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AuditLogController {

    private final ObjectProvider<AuditLogQueryService> queryServiceProvider;

    public AuditLogController(ObjectProvider<AuditLogQueryService> queryServiceProvider) {
        this.queryServiceProvider = queryServiceProvider;
    }

    @GetMapping
    @RequirePermission(permissionCode = "audit:operation-log:read", resourceCode = "audit:operation-log", scope = DataScopeType.ALL)
    public WebResponse<PageResult<AuditLogView>> list(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant occurredFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant occurredTo,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        AuditLogPage page = queryService().list(new AuditLogQuery(
                context,
                action,
                resourceType,
                resourceId,
                traceId,
                occurredFrom,
                occurredTo,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    private AuditLogQueryService queryService() {
        return FeatureAvailability.require(
                queryServiceProvider,
                "AUDIT_LOG_FEATURE_UNAVAILABLE",
                "Audit log feature is not configured"
        );
    }
}
