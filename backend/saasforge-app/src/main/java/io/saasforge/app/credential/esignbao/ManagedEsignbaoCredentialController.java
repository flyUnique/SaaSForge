package io.saasforge.app.credential.esignbao;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.security.RequireTenantType;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/credential-esignbao-providers")
@ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
@ConditionalOnProperty(prefix = "saasforge.esign.esignbao", name = "credential-mode", havingValue = "managed")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequireTenantType("ADMIN")
public final class ManagedEsignbaoCredentialController {
    private final ManagedEsignbaoManagement management;

    ManagedEsignbaoCredentialController(ManagedEsignbaoManagement management) {
        this.management = management;
    }

    @GetMapping
    @RequirePermission(permissionCode = ManagedEsignbaoManagement.READ, resourceCode = ManagedEsignbaoManagement.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<ManagedEsignbaoManagement.View>> list() {
        return WebResponse.success(management.list(SecurityContextHolder.requireContext()));
    }

    @PostMapping
    @RequirePermission(permissionCode = ManagedEsignbaoManagement.WRITE, resourceCode = ManagedEsignbaoManagement.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedEsignbaoManagement.View> register(@Valid @RequestBody Registration request) {
        var current = SecurityContextHolder.requireContext();
        var target = management.register(current, request.providerAppId(), request.apiOrigin(), request.callbackUrl(),
                request.configuration(), request.authorizedApps().stream()
                        .map(app -> LongValueContract.positiveString(app, "authorizedApps"))
                        .collect(Collectors.toUnmodifiableSet()));
        return WebResponse.success(management.read(current, target.id()));
    }

    @PutMapping("/binding")
    @RequirePermission(permissionCode = ManagedEsignbaoManagement.WRITE, resourceCode = ManagedEsignbaoManagement.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedEsignbaoManagement.View> bind(@Valid @RequestBody Binding request) {
        return WebResponse.success(management.bind(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(request.providerId(), "providerId"), request.purpose() == Purpose.CALLBACK,
                LongValueContract.positiveString(request.credentialId(), "credentialId"),
                LongValueContract.positiveString(request.materialVersion(), "materialVersion")));
    }

    @PutMapping("/selection")
    @RequirePermission(permissionCode = ManagedEsignbaoManagement.WRITE, resourceCode = ManagedEsignbaoManagement.RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedEsignbaoManagement.View> select(@Valid @RequestBody Selection request) {
        return WebResponse.success(management.select(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.nonNegativeString(request.selectionVersion(), "selectionVersion"), request.callbackOverlap()));
    }

    public enum Purpose { OUTBOUND, CALLBACK }
    @Schema(name = "EsignbaoProviderRegistration")
    public record Registration(@NotBlank String providerAppId, @NotNull URI apiOrigin, @NotNull URI callbackUrl,
            @NotNull EsignbaoCredentialTarget.Configuration configuration, @NotEmpty Set<String> authorizedApps) { }
    @Schema(name = "EsignbaoProviderBinding")
    public record Binding(@NotBlank String providerId, @NotNull Purpose purpose, @NotBlank String credentialId,
            @NotBlank String materialVersion) { }
    @Schema(name = "EsignbaoProviderSelection")
    public record Selection(@NotBlank String providerId, @NotBlank String selectionVersion, boolean callbackOverlap) { }
}
