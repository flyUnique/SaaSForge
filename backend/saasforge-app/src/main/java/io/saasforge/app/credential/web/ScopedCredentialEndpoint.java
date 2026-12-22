package io.saasforge.app.credential.web;

import io.saasforge.app.credential.web.CredentialController.Create;
import io.saasforge.app.credential.web.CredentialController.Rename;
import io.saasforge.app.credential.web.CredentialController.Replace;
import io.saasforge.app.credential.web.CredentialController.Version;
import io.saasforge.app.credential.web.CredentialController.View;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;

/** Shared HTTP operations. Concrete endpoints select the owner and declare their IAM actions. */
abstract class ScopedCredentialEndpoint {
    private static final Set<String> FILTERS = Set.of("pageNo", "pageSize", "kind", "status", "keyword", "cloudVendor");
    private final CredentialConsoleService console;
    private final CredentialBindingReferences bindingReferences;
    private final MetadataScope ownerScope;

    ScopedCredentialEndpoint(CredentialConsoleService console, CredentialBindingReferences bindingReferences, MetadataScope ownerScope) {
        this.console = console;
        this.bindingReferences = bindingReferences;
        this.ownerScope = ownerScope;
    }

    @ModelAttribute
    void rejectOwnerOverrides(@RequestParam Map<String, String> parameters) {
        if (!FILTERS.containsAll(parameters.keySet())) {
            throw new IllegalArgumentException("CREDENTIAL_UNKNOWN_QUERY_FIELD");
        }
    }

    protected WebResponse<PageResult<View>> page(int pageNo, int pageSize, CredentialKind kind,
            CredentialStatus status, String keyword, CredentialMaterial.CloudVendor cloudVendor) {
        var access = access("read");
        var page = console.records().page(access.context(), new CredentialQuery(access.owner(), kind, status, keyword, pageNo, pageSize, cloudVendor));
        return WebResponse.success(PageResult.of(page.items().stream().map(View::from).toList(), page.total(),
                PageRequest.of(page.pageNo(), page.pageSize())));
    }

    protected WebResponse<View> get(Long id) {
        return WebResponse.success(View.from(read(access("read"), id)));
    }

    protected WebResponse<View> create(Create input) {
        var access = access("write");
        return WebResponse.success(View.from(console.records().create(access.context(),
                new CreateCredentialCommand(access.owner(), input.code(), input.name(), sharedMaterial(input.material()), input.expiresAt()))));
    }

    protected WebResponse<View> rename(Long id, Rename input) {
        var access = access("write");
        return WebResponse.success(View.from(console.records().rename(access.context(), access.owner(), id,
                cas(input.versionNo()), input.name())));
    }

    protected WebResponse<View> rotate(Long id, Replace input) {
        var access = access("rotate");
        return WebResponse.success(View.from(console.records().rotate(access.context(),
                new RotateCredentialCommand(access.owner(), id, cas(input.versionNo()), sharedMaterial(input.material()), input.expiresAt()))));
    }

    protected WebResponse<View> change(Long id, Version input, CredentialStatus status) {
        var access = access(status == CredentialStatus.REVOKED ? "revoke" : "disable");
        return WebResponse.success(View.from(console.records().changeStatus(access.context(), access.owner(), id,
                cas(input.versionNo()), status)));
    }

    protected WebResponse<List<CredentialVersion>> versions(Long id) {
        var record = read(access("read"), id);
        return WebResponse.success(console.repository().versions(record.scope(), id));
    }

    protected WebResponse<List<CredentialAction>> actions(Long id) {
        var record = read(access("read"), id);
        return WebResponse.success(console.repository().actions(record.scope(), id));
    }

    protected WebResponse<List<BindingView>> bindings(Long id) {
        var access = access("read");
        var record = read(access, id);
        return WebResponse.success(bindingReferences.visible(access.context(), console.bindings().forCredential(record.scope(), id))
                .stream().map(binding -> BindingView.from(binding, bindingReferences.resourceReference(access.context(), binding))).toList());
    }

    private Access access(String action) {
        var request = SecurityContextHolder.requireContext();
        var owner = switch (ownerScope) {
            case APP -> CredentialScope.app(request.appId());
            case GLOBAL -> CredentialScope.global();
            case TENANT -> throw new IllegalStateException("use the tenant credential endpoint");
        };
        return new Access(console.users().requireRecord(request, owner, action), owner);
    }

    private CredentialRecord read(Access access, Long id) {
        return console.records().get(access.context(), access.owner(), id);
    }

    private static CredentialMaterial sharedMaterial(CredentialMaterialInput input) {
        if (input instanceof CredentialMaterialInput.OAuth) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_OAUTH_TENANT_ONLY");
        }
        return input.material();
    }

    private static long cas(Object value) {
        return LongValueContract.nonNegativeString(value, "versionNo");
    }

    private record Access(SecurityContext context, CredentialScope owner) {}

    @Schema(name = "ScopedCredentialBindingView")
    public record BindingView(Long id, CredentialConsumerRef consumer, String purpose, CredentialTarget.Kind targetKind,
            String targetOrigin, CredentialBinding.Status status, long versionNo, Long fixedMaterialVersion,
            CredentialBindingReferenceReader.ResourceReference resource) {
        private static BindingView from(CredentialBinding binding, CredentialBindingReferenceReader.ResourceReference resource) {
            return new BindingView(binding.id(), binding.consumer(), binding.purpose(), binding.target().kind(),
                    binding.targetOrigin(), binding.status(), binding.versionNo(), binding.fixedMaterialVersion(), resource);
        }
    }
}
