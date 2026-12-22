package io.saasforge.app.credential.tencentsms;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

@RestController
@RequestMapping("/api/v1/notifications/sms-providers/tencent-cloud-credentials")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class TencentSmsCredentialController {
    private final TencentSmsManagement management;

    public TencentSmsCredentialController(TencentSmsManagement management) { this.management = management; }

    @GetMapping
    @RequirePermission(permissionCode = "notification:message:read", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.Workspace> read() {
        return WebResponse.success(management.read(SecurityContextHolder.requireContext()));
    }

    @PostMapping
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.ProviderView> create(@Valid @RequestBody Registration request) {
        return WebResponse.success(management.create(SecurityContextHolder.requireContext(), request.configuration()));
    }

    @PutMapping("/{providerId}/revisions")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.ProviderView> revise(@PathVariable String providerId, @Valid @RequestBody Revision request) {
        return WebResponse.success(management.revise(SecurityContextHolder.requireContext(), id(providerId),
                LongValueContract.positiveString(request.expectedVersion(), "expectedVersion"), request.configuration()));
    }

    @PutMapping("/{providerId}/revisions/{revision}/binding")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.ProviderView> bind(@PathVariable String providerId, @PathVariable String revision,
            @Valid @RequestBody Binding request) {
        return WebResponse.success(management.bind(SecurityContextHolder.requireContext(), id(providerId),
                LongValueContract.positiveString(revision, "revision"), LongValueContract.positiveString(request.credentialId(), "credentialId"),
                request.expectedBindingId() == null ? null : LongValueContract.positiveString(request.expectedBindingId(), "expectedBindingId"),
                request.expectedBindingVersion() == null ? null
                        : LongValueContract.nonNegativeString(request.expectedBindingVersion(), "expectedBindingVersion")));
    }

    @PostMapping("/{providerId}/revisions/{revision}/binding/unbind")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.ProviderView> unbind(@PathVariable String providerId, @PathVariable String revision,
            @Valid @RequestBody Unbinding request) {
        return WebResponse.success(management.unbind(SecurityContextHolder.requireContext(), id(providerId),
                LongValueContract.positiveString(revision, "revision"), LongValueContract.positiveString(request.expectedBindingId(), "expectedBindingId"),
                LongValueContract.nonNegativeString(request.expectedBindingVersion(), "expectedBindingVersion")));
    }

    @PutMapping("/app-grants/{appId}")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.AppGrant> grant(@PathVariable String appId, @Valid @RequestBody Grant request) {
        return WebResponse.success(management.grant(SecurityContextHolder.requireContext(), id(appId), LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.nonNegativeString(request.expectedVersion(), "expectedVersion"), request.authorized()));
    }

    @PutMapping("/app-selections/{appId}")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = "notification:message", scope = DataScopeType.ALL)
    public WebResponse<TencentSmsManagement.AppSelection> select(@PathVariable String appId, @Valid @RequestBody Selection request) {
        return WebResponse.success(management.select(SecurityContextHolder.requireContext(), id(appId), LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.positiveString(request.revision(), "revision"),
                LongValueContract.nonNegativeString(request.expectedVersion(), "expectedVersion")));
    }

    private static Long id(String value) { return LongValueContract.positiveString(value, "id"); }

    @Schema(name = "TencentSmsRegistration")
    public record Registration(@NotBlank String providerCode, String origin, @NotBlank String region, @NotBlank String sdkAppId,
            String sign, String senderId, @NotEmpty Set<@NotBlank String> templateIds) {
        TencentSmsManagement.Configuration configuration() {
            return new TencentSmsManagement.Configuration(providerCode, origin, region, sdkAppId, sign, senderId, templateIds);
        }
    }

    @Schema(name = "TencentSmsRevision")
    public record Revision(@NotNull @Schema(type = "string") Object expectedVersion, @NotBlank String providerCode, String origin,
            @NotBlank String region, @NotBlank String sdkAppId, String sign, String senderId,
            @NotEmpty Set<@NotBlank String> templateIds) {
        TencentSmsManagement.Configuration configuration() {
            return new TencentSmsManagement.Configuration(providerCode, origin, region, sdkAppId, sign, senderId, templateIds);
        }
    }

    @Schema(name = "TencentSmsBinding")
    public record Binding(@NotNull @Schema(type = "string") Object credentialId, @Schema(type = "string") Object expectedBindingId, @Schema(type = "string") Object expectedBindingVersion) { }
    @Schema(name = "TencentSmsUnbinding")
    public record Unbinding(@NotNull @Schema(type = "string") Object expectedBindingId, @NotNull @Schema(type = "string") Object expectedBindingVersion) { }
    @Schema(name = "TencentSmsGrant")
    public record Grant(@NotNull @Schema(type = "string") Object providerId, @NotNull @Schema(type = "string") Object expectedVersion, @NotNull Boolean authorized) { }
    @Schema(name = "TencentSmsSelection")
    public record Selection(@NotNull @Schema(type = "string") Object providerId, @NotNull @Schema(type = "string") Object revision, @NotNull @Schema(type = "string") Object expectedVersion) { }
}
