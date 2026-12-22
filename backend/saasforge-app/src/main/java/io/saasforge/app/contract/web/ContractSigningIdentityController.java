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
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityCatalog;
import io.saasforge.contract.application.command.AuthorizeSignerCommand;
import io.saasforge.contract.application.command.CreateSealProfileCommand;
import io.saasforge.contract.application.command.CreateSignerProfileCommand;
import io.saasforge.contract.application.command.CreateSigningEntityCommand;
import io.saasforge.contract.application.command.UpdateSealProfileCommand;
import io.saasforge.contract.application.command.UpdateSignerProfileCommand;
import io.saasforge.contract.application.command.UpdateSigningAuthorizationCommand;
import io.saasforge.contract.application.command.UpdateSigningEntityCommand;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.function.Function;

@RestController
@RequestMapping("/api/v1/contracts/signing-identities")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ContractSigningIdentityController {

    private static final String RESOURCE_CODE = "contract:signing-identity";
    private static final String READ_PERMISSION = "contract:signing-identity:read";
    private static final String MANAGE_PERMISSION = "contract:signing-identity:manage";

    private final ObjectProvider<ContractSigningIdentityApplicationService> identityServiceProvider;
    private final ContractWebMapper mapper;

    public ContractSigningIdentityController(
            ObjectProvider<ContractSigningIdentityApplicationService> identityServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.identityServiceProvider = identityServiceProvider;
        mapper = new ContractWebMapper(objectMapper);
    }

    @GetMapping
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractSigningIdentityResponse> catalog(
            @RequestParam(defaultValue = "false") boolean includeDisabled
    ) {
        return WebResponse.success(ContractSigningIdentityResponse.from(
                identityService().listCatalog(context(), includeDisabled)
        ));
    }

    @GetMapping("/entities")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ContractSigningIdentityCatalog.SigningEntitySummary>> listEntities(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "false") boolean includeDisabled
    ) {
        return catalogPage(pageNo, pageSize, includeDisabled, ContractSigningIdentityCatalog::entities);
    }

    @GetMapping("/signers")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ContractSigningIdentityCatalog.SignerProfileSummary>> listSigners(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "false") boolean includeDisabled
    ) {
        return catalogPage(pageNo, pageSize, includeDisabled, ContractSigningIdentityCatalog::signers);
    }

    @GetMapping("/seals")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ContractSigningIdentityCatalog.SealProfileSummary>> listSeals(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "false") boolean includeDisabled
    ) {
        return catalogPage(pageNo, pageSize, includeDisabled, ContractSigningIdentityCatalog::seals);
    }

    @PostMapping("/entities")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> createEntity(@RequestBody JsonNode requestNode) {
        UpsertSigningEntityRequest request = mapper.read(requestNode, UpsertSigningEntityRequest.class);
        requireCreate(request.id(), request.versionNo());
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().createEntity(
                context(),
                new CreateSigningEntityCommand(
                        request.entityCode(), request.entityName(), request.registrationNo(),
                        request.jurisdiction(), request.registeredAddress()
                )
        )));
    }

    @PutMapping("/entities")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> updateEntity(@RequestBody JsonNode requestNode) {
        UpsertSigningEntityRequest request = mapper.read(requestNode, UpsertSigningEntityRequest.class);
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().updateEntity(
                context(),
                new UpdateSigningEntityCommand(
                        ContractWebMapper.requiredId(request.id(), "id"), request.entityCode(), request.entityName(),
                        request.registrationNo(), request.jurisdiction(), request.registeredAddress(),
                        ContractWebMapper.requiredVersion(request.versionNo())
                )
        )));
    }

    @PostMapping("/signers")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> createSigner(@RequestBody JsonNode requestNode) {
        UpsertSignerProfileRequest request = mapper.read(requestNode, UpsertSignerProfileRequest.class);
        requireCreate(request.id(), request.versionNo());
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().createSigner(
                context(),
                new CreateSignerProfileCommand(
                        request.signerCode(), request.signerName(), request.mobile(), request.email()
                )
        )));
    }

    @PutMapping("/signers")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> updateSigner(@RequestBody JsonNode requestNode) {
        UpsertSignerProfileRequest request = mapper.read(requestNode, UpsertSignerProfileRequest.class);
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().updateSigner(
                context(),
                new UpdateSignerProfileCommand(
                        ContractWebMapper.requiredId(request.id(), "id"), request.signerCode(), request.signerName(),
                        request.mobile(), request.email(), ContractWebMapper.requiredVersion(request.versionNo())
                )
        )));
    }

    @PostMapping("/authorizations")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> createAuthorization(@RequestBody JsonNode requestNode) {
        UpsertSigningAuthorizationRequest request = mapper.read(
                requestNode,
                UpsertSigningAuthorizationRequest.class
        );
        requireCreate(request.id(), request.versionNo());
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().authorize(
                context(),
                new AuthorizeSignerCommand(
                        ContractWebMapper.requiredId(request.signingEntityId(), "signingEntityId"),
                        ContractWebMapper.requiredId(request.signerProfileId(), "signerProfileId"),
                        request.capacity(), request.effectiveFrom(), request.effectiveTo()
                )
        )));
    }

    @PutMapping("/authorizations")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> updateAuthorization(@RequestBody JsonNode requestNode) {
        UpsertSigningAuthorizationRequest request = mapper.read(
                requestNode,
                UpsertSigningAuthorizationRequest.class
        );
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().updateAuthorization(
                context(),
                new UpdateSigningAuthorizationCommand(
                        ContractWebMapper.requiredId(request.id(), "id"), request.capacity(),
                        request.effectiveFrom(), request.effectiveTo(),
                        ContractWebMapper.requiredVersion(request.versionNo())
                )
        )));
    }

    @PostMapping("/seals")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> createSeal(@RequestBody JsonNode requestNode) {
        UpsertSealProfileRequest request = mapper.read(requestNode, UpsertSealProfileRequest.class);
        requireCreate(request.id(), request.versionNo());
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().createSeal(
                context(),
                new CreateSealProfileCommand(
                        ContractWebMapper.requiredId(request.signingEntityId(), "signingEntityId"),
                        request.sealCode(), request.sealName(), request.purpose()
                )
        )));
    }

    @PutMapping("/seals")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> updateSeal(@RequestBody JsonNode requestNode) {
        UpsertSealProfileRequest request = mapper.read(requestNode, UpsertSealProfileRequest.class);
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().updateSeal(
                context(),
                new UpdateSealProfileCommand(
                        ContractWebMapper.requiredId(request.id(), "id"), request.sealCode(), request.sealName(),
                        request.purpose(), ContractWebMapper.requiredVersion(request.versionNo())
                )
        )));
    }

    @PostMapping("/entities/{entityId}/disable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> disableEntity(@PathVariable Long entityId, @RequestBody JsonNode requestNode) {
        ContractSigningIdentityActionRequest request = mapper.read(
                requestNode, ContractSigningIdentityActionRequest.class
        );
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().disableEntity(
                context(), entityId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    @PostMapping("/signers/{signerProfileId}/disable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> disableSigner(@PathVariable Long signerProfileId, @RequestBody JsonNode requestNode) {
        ContractSigningIdentityActionRequest request = mapper.read(
                requestNode, ContractSigningIdentityActionRequest.class
        );
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().disableSigner(
                context(), signerProfileId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    @PostMapping("/authorizations/{authorizationId}/disable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> disableAuthorization(@PathVariable Long authorizationId, @RequestBody JsonNode requestNode) {
        ContractSigningIdentityActionRequest request = mapper.read(
                requestNode, ContractSigningIdentityActionRequest.class
        );
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().disableAuthorization(
                context(), authorizationId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    @PostMapping("/seals/{sealProfileId}/disable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<?> disableSeal(@PathVariable Long sealProfileId, @RequestBody JsonNode requestNode) {
        ContractSigningIdentityActionRequest request = mapper.read(
                requestNode, ContractSigningIdentityActionRequest.class
        );
        return WebResponse.success(ContractSigningIdentityResponse.from(identityService().disableSeal(
                context(), sealProfileId, ContractWebMapper.requiredVersion(request.versionNo())
        )));
    }

    private <T> WebResponse<PageResult<T>> catalogPage(
            Integer pageNo,
            Integer pageSize,
            boolean includeDisabled,
            Function<ContractSigningIdentityCatalog, List<T>> extractor
    ) {
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        List<T> values = extractor.apply(identityService().listCatalog(context(), includeDisabled));
        int from = Math.min(Math.toIntExact(pageRequest.offset()), values.size());
        int to = Math.min(from + pageRequest.pageSize(), values.size());
        return WebResponse.success(PageResult.of(values.subList(from, to), values.size(), pageRequest));
    }

    private ContractSigningIdentityApplicationService identityService() {
        return FeatureAvailability.require(
                identityServiceProvider,
                "CONTRACT_SIGNING_IDENTITY_FEATURE_UNAVAILABLE",
                "contract signing identity feature is not configured"
        );
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    private static void requireCreate(String id, String versionNo) {
        if (id != null || versionNo != null) {
            throw new IllegalArgumentException("id and versionNo are not allowed when creating a record");
        }
    }
}
