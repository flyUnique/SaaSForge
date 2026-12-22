package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiInvocationPage;
import io.saasforge.ai.application.AiInvocationQuery;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.AiInvocationView;
import io.saasforge.ai.application.AiInvocationDebugView;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.port.AiInvocationSearchCriteria;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/ai/invocations")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AiInvocationController {

    private static final String SENSITIVE_READ_PERMISSION = "ai:invocation:read-sensitive";

    private final ObjectProvider<AiInvocationQueryService> queryServiceProvider;

    public AiInvocationController(ObjectProvider<AiInvocationQueryService> queryServiceProvider) {
        this.queryServiceProvider = queryServiceProvider;
    }

    @GetMapping
    @RequirePermission(permissionCode = "ai:invocation:read", resourceCode = "ai:invocation", scope = DataScopeType.ALL)
    public WebResponse<PageResult<AiInvocationView>> list(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) AiInvocationType invocationType,
            @RequestParam(required = false) AiInvocationStatus status,
            @RequestParam(required = false) String providerCode,
            @RequestParam(required = false) String modelName,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String bizId,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        AiInvocationPage page = queryService().list(new AiInvocationQuery(
                context,
                pageRequest.pageNo(),
                pageRequest.pageSize(),
                new AiInvocationSearchCriteria(invocationType, status, providerCode, modelName, bizType, bizId,
                        createdFrom, createdTo)
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/{invocationId}/debug")
    @RequirePermission(permissionCode = "ai:invocation:read", resourceCode = "ai:invocation", scope = DataScopeType.ALL)
    public WebResponse<AiInvocationDebugView> debug(@PathVariable Long invocationId) {
        return WebResponse.success(queryService().getDebug(SecurityContextHolder.requireContext(), invocationId));
    }

    @GetMapping("/{invocationId}")
    @RequirePermission(permissionCode = "ai:invocation:read", resourceCode = "ai:invocation", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AiInvocationView>> get(@PathVariable Long invocationId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        boolean includeSensitiveResult = context.hasPermission(SENSITIVE_READ_PERMISSION);
        WebResponse<AiInvocationView> response = WebResponse.success(
                queryService().get(context, invocationId, includeSensitiveResult)
        );
        if (includeSensitiveResult) {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(response);
        }
        return ResponseEntity.ok(response);
    }

    private AiInvocationQueryService queryService() {
        return FeatureAvailability.require(queryServiceProvider, "AI_FEATURE_UNAVAILABLE", "AI feature is not configured");
    }

}
