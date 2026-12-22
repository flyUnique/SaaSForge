package io.saasforge.app.contract.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractCreateResult;
import io.saasforge.contract.application.ContractInstancePage;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.command.ContractSignerInput;
import io.saasforge.contract.application.command.CreateContractCommand;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.esign.application.EsignApplicationService;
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

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/contracts/instances")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ContractInstanceController {

    private static final String RESOURCE_CODE = "contract:instance";

    private final ObjectProvider<ContractApplicationService> contractServiceProvider;
    private final ObjectProvider<ContractSigningApplicationService> signingServiceProvider;
    private final ObjectProvider<EsignApplicationService> esignServiceProvider;
    private final ContractWebMapper mapper;

    public ContractInstanceController(
            ObjectProvider<ContractApplicationService> contractServiceProvider,
            ObjectProvider<ContractSigningApplicationService> signingServiceProvider,
            ObjectProvider<EsignApplicationService> esignServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.contractServiceProvider = contractServiceProvider;
        this.signingServiceProvider = signingServiceProvider;
        this.esignServiceProvider = esignServiceProvider;
        mapper = new ContractWebMapper(objectMapper);
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "contract:instance:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<ContractInstanceResponse>> list(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String contractNo,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String bizId,
            @RequestParam(required = false) ContractInstanceStatus status
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        ContractInstancePage page = contractService().page(
                context(), contractNo, bizType, bizId, status, request.pageNo(), request.pageSize()
        );
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ContractInstanceResponse::from).toList(),
                page.total(),
                request
        ));
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "contract:instance:create",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ContractCreateResult> create(@RequestBody JsonNode requestNode) {
        CreateContractRequest request = mapper.read(requestNode, CreateContractRequest.class);
        SecurityContext context = context();
        return WebResponse.success(contractService().createAndStartSigning(new CreateContractCommand(
                context,
                request.bizType(),
                request.bizId(),
                request.contractTemplateCode(),
                request.variables() == null ? Map.of() : request.variables(),
                businessSigners(request.businessSigners()),
                ContractWebMapper.optionalId(request.signingEntityId(), "signingEntityId"),
                ContractWebMapper.optionalId(request.signingAuthorizationId(), "signingAuthorizationId"),
                ContractWebMapper.optionalId(request.sealProfileId(), "sealProfileId"),
                request.idempotencyKey()
        )));
    }

    @GetMapping("/{instanceId}")
    @RequirePermission(
            permissionCode = "contract:instance:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ContractInstanceResponse> get(@PathVariable Long instanceId) {
        SecurityContext context = context();
        return WebResponse.success(ContractInstanceResponse.from(
                contractService().get(context, instanceId),
                esignService().findLatestFlow(
                                context, ContractApplicationService.INSTANCE_BIZ_TYPE, instanceId.toString()
                        )
                        .orElse(null)
        ));
    }

    @PostMapping("/{instanceId}/start-signing")
    @RequirePermission(
            permissionCode = "contract:instance:start-signing",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ContractInstanceResponse> startSigning(
            @PathVariable Long instanceId,
            @RequestBody JsonNode requestNode
    ) {
        ContractInstanceActionRequest request = mapper.read(requestNode, ContractInstanceActionRequest.class);
        return WebResponse.success(ContractInstanceResponse.from(signingService().startSigning(
                context(), instanceId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    @PostMapping("/{instanceId}/cancel")
    @RequirePermission(
            permissionCode = "contract:instance:cancel",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ContractInstanceResponse> cancel(
            @PathVariable Long instanceId,
            @RequestBody JsonNode requestNode
    ) {
        ContractInstanceActionRequest request = mapper.read(requestNode, ContractInstanceActionRequest.class);
        return WebResponse.success(ContractInstanceResponse.from(signingService().cancel(
                context(), instanceId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    @PostMapping("/{instanceId}/retry-generation")
    @RequirePermission(
            permissionCode = "contract:instance:create",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ContractInstanceResponse> retryGeneration(
            @PathVariable Long instanceId,
            @RequestBody JsonNode requestNode
    ) {
        ContractInstanceActionRequest request = mapper.read(requestNode, ContractInstanceActionRequest.class);
        return WebResponse.success(ContractInstanceResponse.from(contractService().retryGeneration(
                context(), instanceId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    private static List<ContractSignerInput> businessSigners(
            List<CreateContractRequest.BusinessSignerRequest> requests
    ) {
        if (requests == null) {
            return List.of();
        }
        return requests.stream().map(request -> new ContractSignerInput(
                request.signerKey(), request.signerType(), request.name(), request.mobile(), request.email(),
                request.organizationName(), request.organizationRegistrationNo(), request.legalRepresentativeName(),
                request.operatorName(), request.refType(), request.refId()
        )).toList();
    }

    private ContractApplicationService contractService() {
        return FeatureAvailability.require(
                contractServiceProvider,
                "CONTRACT_FEATURE_UNAVAILABLE",
                "contract feature is not configured"
        );
    }

    private ContractSigningApplicationService signingService() {
        return FeatureAvailability.require(
                signingServiceProvider,
                "CONTRACT_SIGNING_FEATURE_UNAVAILABLE",
                "contract signing feature is not configured"
        );
    }

    private EsignApplicationService esignService() {
        return FeatureAvailability.require(
                esignServiceProvider,
                "ESIGN_FEATURE_UNAVAILABLE",
                "e-sign feature is not configured"
        );
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }
}
