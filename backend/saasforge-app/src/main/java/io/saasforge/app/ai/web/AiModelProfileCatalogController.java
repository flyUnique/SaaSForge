package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiUseCaseManagementViews;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.support.RequestParameters;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.Set;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/ai/model-profiles")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AiModelProfileCatalogController {

    private static final String RESOURCE_CODE = "ai:use-case";

    private final ObjectProvider<AiUseCaseManagementApplicationService> serviceProvider;

    public AiModelProfileCatalogController(ObjectProvider<AiUseCaseManagementApplicationService> serviceProvider) {
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider must not be null");
    }

    @GetMapping
    @RequirePermission(permissionCode = "ai:use-case:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ModelProfileResponse>> list(@RequestParam(required=false) Integer pageNo,
            @RequestParam(required=false) Integer pageSize,HttpServletRequest request) {
        RequestParameters.requireAllowed(request,Set.of("pageNo","pageSize"));
        var page=PageRequest.of(pageNo,pageSize);
        var profiles=service().listModelProfiles(SecurityContextHolder.requireContext());
        return WebResponse.success(PageResult.of(profiles.stream().skip(page.offset()).limit(page.pageSize())
                .map(ModelProfileResponse::from).toList(),profiles.size(),page));
    }

    private AiUseCaseManagementApplicationService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AI_FEATURE_UNAVAILABLE",
                "AI feature is not configured"
        );
    }

    private record ModelProfileResponse(String code, String providerCode, String modelName,
                                        List<AiInputModality> inputModalities, int maxInputTokens, int maxOutputTokens) {

        private static ModelProfileResponse from(AiUseCaseManagementViews.ModelProfileSnapshot view) {
            return new ModelProfileResponse(view.code(), view.providerCode(), view.modelName(), view.inputModalities(),
                    view.maxInputTokens(), view.maxOutputTokens());
        }
    }
}
