package io.saasforge.app.credential.web;

import io.saasforge.app.credential.web.CredentialController.Create;
import io.saasforge.app.credential.web.CredentialController.Rename;
import io.saasforge.app.credential.web.CredentialController.Replace;
import io.saasforge.app.credential.web.CredentialController.Version;
import io.saasforge.app.credential.web.CredentialController.View;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.security.RequireTenantType;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/platform-credentials")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequireTenantType("ADMIN")
public class PlatformCredentialController extends ScopedCredentialEndpoint {
    private static final String RESOURCE = "credential:platform-record";

    public PlatformCredentialController(CredentialConsoleService console, CredentialBindingReferences bindingReferences) {
        super(console, bindingReferences, MetadataScope.GLOBAL);
    }

    @Override
    @GetMapping
    @RequirePermission(permissionCode = RESOURCE + ":read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<View>> page(@RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) CredentialKind kind,
            @RequestParam(required = false) CredentialStatus status, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) CredentialMaterial.CloudVendor cloudVendor) {
        return super.page(pageNo, pageSize, kind, status, keyword, cloudVendor);
    }

    @Override
    @GetMapping("/{id}")
    @RequirePermission(permissionCode = RESOURCE + ":read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> get(@PathVariable Long id) {
        return super.get(id);
    }

    @Override
    @PostMapping
    @RequirePermission(permissionCode = RESOURCE + ":write", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> create(@RequestBody Create input) {
        return super.create(input);
    }

    @Override
    @PutMapping("/{id}")
    @RequirePermission(permissionCode = RESOURCE + ":write", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> rename(@PathVariable Long id, @RequestBody Rename input) {
        return super.rename(id, input);
    }

    @Override
    @PostMapping("/{id}/versions")
    @RequirePermission(permissionCode = RESOURCE + ":rotate", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> rotate(@PathVariable Long id, @RequestBody Replace input) {
        return super.rotate(id, input);
    }

    @PostMapping("/{id}/activate")
    @RequirePermission(permissionCode = RESOURCE + ":disable", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> activate(@PathVariable Long id, @RequestBody Version input) {
        return change(id, input, CredentialStatus.ACTIVE);
    }

    @PostMapping("/{id}/disable")
    @RequirePermission(permissionCode = RESOURCE + ":disable", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> disable(@PathVariable Long id, @RequestBody Version input) {
        return change(id, input, CredentialStatus.DISABLED);
    }

    @PostMapping("/{id}/revoke")
    @RequirePermission(permissionCode = RESOURCE + ":revoke", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<View> revoke(@PathVariable Long id, @RequestBody Version input) {
        return change(id, input, CredentialStatus.REVOKED);
    }

    @Override
    @GetMapping("/{id}/versions")
    @RequirePermission(permissionCode = RESOURCE + ":read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<CredentialVersion>> versions(@PathVariable Long id) {
        return super.versions(id);
    }

    @Override
    @GetMapping("/{id}/actions")
    @RequirePermission(permissionCode = RESOURCE + ":read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<CredentialAction>> actions(@PathVariable Long id) {
        return super.actions(id);
    }

    @Override
    @GetMapping("/{id}/bindings")
    @RequirePermission(permissionCode = RESOURCE + ":read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<BindingView>> bindings(@PathVariable Long id) {
        return super.bindings(id);
    }
}
