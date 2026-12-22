package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.security.RequireTenantType;
import io.saasforge.app.web.support.StrictRequestBodyContract;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider.TextOperation;
import io.saasforge.ocr.port.OcrNativeCredentials.Selection;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static io.saasforge.app.credential.httpprovider.NativeOcrManagement.BINDING;
import static io.saasforge.app.credential.httpprovider.NativeOcrManagement.RECORD;

@RestController
@RequestMapping("/api/v1/platform-ocr-native-providers")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequireTenantType("ADMIN")
public class NativeOcrManagementController {
    private final NativeOcrManagement management;

    NativeOcrManagementController(NativeOcrManagement management) {
        this.management = management;
    }

    @GetMapping
    @RequirePermission(permissionCode = RECORD + ":read", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.Catalog> list() {
        return WebResponse.success(management.list(SecurityContextHolder.requireContext()));
    }

    @PostMapping
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.ProviderView> register(@RequestBody Registration request) {
        return WebResponse.success(management.register(SecurityContextHolder.requireContext(), request));
    }

    @PutMapping("/{providerId}/{revision}/binding")
    @RequirePermission(permissionCode = BINDING + ":write", resourceCode = BINDING, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.ProviderView> bind(@PathVariable String providerId, @PathVariable String revision,
            @RequestBody Bind request) {
        return WebResponse.success(management.bind(SecurityContextHolder.requireContext(), selection(providerId, revision),
                id(request.credentialId(), "credentialId"), id(request.materialVersion(), "materialVersion"),
                version(request.expectedVersion())));
    }

    @PostMapping("/{providerId}/{revision}/app-grants")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.ProviderView> grant(@PathVariable String providerId, @PathVariable String revision,
            @RequestBody Grant request) {
        return WebResponse.success(management.authorize(SecurityContextHolder.requireContext(), selection(providerId, revision),
                id(request.appId(), "appId"), version(request.expectedVersion()), true));
    }

    @PostMapping("/{providerId}/{revision}/app-grants/{appId}/revoke")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.ProviderView> revoke(@PathVariable String providerId, @PathVariable String revision,
            @PathVariable String appId, @RequestBody Change request) {
        return WebResponse.success(management.authorize(SecurityContextHolder.requireContext(), selection(providerId, revision),
                id(appId, "appId"), version(request.expectedVersion()), false));
    }

    @PostMapping("/{providerId}/{revision}/activate")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<NativeOcrManagement.ProviderView> activate(@PathVariable String providerId, @PathVariable String revision,
            @RequestBody Change request) {
        return WebResponse.success(management.activate(SecurityContextHolder.requireContext(), selection(providerId, revision),
                version(request.expectedVersion())));
    }

    private static Selection selection(String providerId, String revision) {
        return new Selection(id(providerId, "providerId"), id(revision, "revision"));
    }

    private static Long id(Object value, String field) { return LongValueContract.positiveString(value, field); }
    private static long version(Object value) { return LongValueContract.nonNegativeString(value, "expectedVersion"); }

    @Schema(name = "NativeOcrRegistration")
    public record Registration(CloudVendor vendor, String origin, String region, String projectId, TextOperation textOperation,
            Boolean singleOrientationMode, Boolean eraseSeal) implements StrictRequestBodyContract { }
    @Schema(name = "NativeOcrBind")
    public record Bind(@Schema(type = "string") Object credentialId, @Schema(type = "string") Object materialVersion,
            @Schema(type = "string") Object expectedVersion) implements StrictRequestBodyContract { }
    @Schema(name = "NativeOcrGrant")
    public record Grant(@Schema(type = "string") Object appId, @Schema(type = "string") Object expectedVersion)
            implements StrictRequestBodyContract { }
    @Schema(name = "NativeOcrChange")
    public record Change(@Schema(type = "string") Object expectedVersion) implements StrictRequestBodyContract { }
}
