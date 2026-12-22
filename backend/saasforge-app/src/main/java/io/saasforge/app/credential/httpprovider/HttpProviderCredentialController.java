package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.http.ProviderHttpCredentials.Protocol;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/credential-http-providers")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class HttpProviderCredentialController {
    private final HttpProviderManagement providers;

    HttpProviderCredentialController(HttpProviderManagement providers) { this.providers = providers; }

    @GetMapping
    @RequirePermission(permissionCode = HttpProviderCredentialAuthority.READ, resourceCode = HttpProviderCredentialAuthority.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<HttpProviderManagement.HttpProviderView>> list(@RequestParam MetadataScope ownerScope) {
        return WebResponse.success(providers.list(SecurityContextHolder.requireContext(), ownerScope));
    }

    @PostMapping
    @RequirePermission(permissionCode = HttpProviderCredentialAuthority.MANAGE, resourceCode = HttpProviderCredentialAuthority.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<HttpProviderManagement.HttpProviderView> create(@Valid @RequestBody Registration request) {
        return WebResponse.success(providers.create(SecurityContextHolder.requireContext(), request.ownerScope(),
                request.protocol(), request.providerCode(), request.endpoint(), request.scheme()));
    }

    @PutMapping
    @RequirePermission(permissionCode = HttpProviderCredentialAuthority.MANAGE, resourceCode = HttpProviderCredentialAuthority.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<HttpProviderManagement.HttpProviderView> revise(@Valid @RequestBody Revision request) {
        return WebResponse.success(providers.revise(SecurityContextHolder.requireContext(), request.ownerScope(),
                LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.positiveString(request.expectedRevision(), "expectedRevision"), request.endpoint(), request.scheme()));
    }

    @PutMapping("/binding")
    @RequirePermission(permissionCode = HttpProviderCredentialAuthority.MANAGE, resourceCode = HttpProviderCredentialAuthority.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<HttpProviderManagement.HttpProviderView> bind(@Valid @RequestBody Binding request) {
        return WebResponse.success(providers.bind(SecurityContextHolder.requireContext(), request.ownerScope(),
                LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.positiveString(request.revision(), "revision"),
                LongValueContract.positiveString(request.credentialId(), "credentialId")));
    }

    @PostMapping("/binding/unbind")
    @RequirePermission(permissionCode = HttpProviderCredentialAuthority.MANAGE, resourceCode = HttpProviderCredentialAuthority.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<Void> unbind(@Valid @RequestBody Unbinding request) {
        providers.unbind(SecurityContextHolder.requireContext(), request.ownerScope(),
                LongValueContract.positiveString(request.bindingId(), "bindingId"),
                LongValueContract.nonNegativeString(request.bindingVersion(), "bindingVersion"));
        return WebResponse.success(null);
    }

    public record Registration(@NotNull MetadataScope ownerScope, @NotNull Protocol protocol, @NotBlank String providerCode,
            @NotBlank String endpoint, @NotNull CredentialAuthenticationScheme scheme) { }
    public record Revision(@NotNull MetadataScope ownerScope, @NotBlank String providerId, @NotBlank String expectedRevision,
            @NotBlank String endpoint, @NotNull CredentialAuthenticationScheme scheme) { }
    public record Binding(@NotNull MetadataScope ownerScope, @NotBlank String providerId, @NotBlank String revision,
            @NotBlank String credentialId) { }
    public record Unbinding(@NotNull MetadataScope ownerScope, @NotBlank String bindingId, @NotBlank String bindingVersion) { }
}
