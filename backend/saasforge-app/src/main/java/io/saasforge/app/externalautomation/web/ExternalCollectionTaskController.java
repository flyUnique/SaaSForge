package io.saasforge.app.externalautomation.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.externalautomation.application.ExternalCollectionTaskCommand;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalCollectionTaskView;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/external-collection-tasks")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ExternalCollectionTaskController {

    private final ObjectProvider<ExternalCollectionTaskService> serviceProvider;

    public ExternalCollectionTaskController(ObjectProvider<ExternalCollectionTaskService> serviceProvider) {
        this.serviceProvider = serviceProvider;
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "external-automation:collection:create",
            resourceCode = "external-automation:collection",
            scope = DataScopeType.ALL
    )
    public WebResponse<ExternalCollectionTaskResponse> submit(@RequestBody ExternalCollectionTaskRequest request) {
        ExternalCollectionTaskView view = service().submit(new ExternalCollectionTaskCommand(
                SecurityContextHolder.requireContext(),
                request.siteCode(),
                request.operationCode(),
                request.operationVersion(),
                request.externalSiteAccountId(),
                request.parameters(),
                request.executionOptions(),
                request.bizType(),
                request.bizId(),
                request.idempotencyKey()
        ));
        return WebResponse.success(new ExternalCollectionTaskResponse(view.jobId(), view.status()));
    }

    private ExternalCollectionTaskService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "EXTERNAL_AUTOMATION_FEATURE_UNAVAILABLE",
                "external automation feature is not configured"
        );
    }

    public record ExternalCollectionTaskRequest(
            String siteCode,
            String operationCode,
            String operationVersion,
            Long externalSiteAccountId,
            Map<String, Object> parameters,
            Map<String, Object> executionOptions,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        public ExternalCollectionTaskRequest {
            siteCode = requireText(siteCode, "siteCode");
            operationCode = requireText(operationCode, "operationCode");
            operationVersion = operationVersion == null || operationVersion.isBlank() ? "v1" : operationVersion;
            parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
            executionOptions = executionOptions == null ? Map.of() : Map.copyOf(executionOptions);
            bizType = requireText(bizType, "bizType");
            bizId = requireText(bizId, "bizId");
        }
    }

    public record ExternalCollectionTaskResponse(Long jobId, String status) {
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
