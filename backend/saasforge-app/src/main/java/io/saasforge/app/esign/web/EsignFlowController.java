package io.saasforge.app.esign.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignCreateFlowResult;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/esign/flows")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class EsignFlowController {

    private static final String RESOURCE_CODE = "esign:flow";
    private static final Set<String> FORBIDDEN_CONTEXT_FIELDS = Set.of(
            "tenantId",
            "appId",
            "sourceAppId",
            "signer",
            "providerAccountId",
            "providerOrganizationId",
            "providerSealId"
    );

    private final ObjectProvider<EsignApplicationService> esignServiceProvider;
    private final EsignWebMapper mapper;

    public EsignFlowController(
            ObjectProvider<EsignApplicationService> esignServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.esignServiceProvider = Objects.requireNonNull(esignServiceProvider,
                "esignServiceProvider must not be null");
        mapper = new EsignWebMapper(objectMapper);
    }

    @PostMapping
    @RequirePermission(permissionCode = "esign:flow:create", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignFlowResponse> create(@RequestBody JsonNode requestNode) {
        rejectContextOverrides(requestNode);
        SecurityContext context = SecurityContextHolder.requireContext();
        EsignCreateFlowResult result = esignService().createFlow(mapper.toCommand(
                context,
                mapper.toCreateRequest(requestNode)
        ));
        return WebResponse.success(EsignFlowResponse.from(result));
    }

    @GetMapping("/{flowId}")
    @RequirePermission(permissionCode = "esign:flow:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignFlowResponse> get(@PathVariable Long flowId) {
        return WebResponse.success(EsignFlowResponse.from(esignService().getFlow(
                SecurityContextHolder.requireContext(),
                flowId
        )));
    }

    @GetMapping("/latest")
    @RequirePermission(permissionCode = "esign:flow:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EsignFlowResponse> latest(
            @RequestParam String bizType,
            @RequestParam String bizId
    ) {
        return WebResponse.success(EsignFlowResponse.from(esignService().findLatestFlow(
                SecurityContextHolder.requireContext(),
                bizType,
                bizId
        ).orElseThrow(io.saasforge.esign.application.EsignException::flowNotFound)));
    }

    private EsignApplicationService esignService() {
        return FeatureAvailability.require(
                esignServiceProvider,
                "ESIGN_FEATURE_UNAVAILABLE",
                "e-sign feature is not configured"
        );
    }

    private static void rejectContextOverrides(JsonNode requestNode) {
        if (requestNode == null || !requestNode.isObject()) {
            throw new IllegalArgumentException("esign flow request must be a JSON object");
        }
        rejectForbiddenFields(requestNode);
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node.isObject()) {
            node.properties().iterator().forEachRemaining(entry -> {
                if (FORBIDDEN_CONTEXT_FIELDS.contains(entry.getKey())) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " is not allowed");
                }
                rejectForbiddenFields(entry.getValue());
            });
            return;
        }
        if (node.isArray()) {
            node.iterator().forEachRemaining(EsignFlowController::rejectForbiddenFields);
        }
    }
}
