package io.saasforge.app.credential.storage;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.security.RequireTenantType;
import io.saasforge.app.web.support.StrictRequestBodyContract;
import io.saasforge.common.json.LongValueContract;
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

import static io.saasforge.app.credential.storage.PlatformStorageTargetManagement.BINDING;
import static io.saasforge.app.credential.storage.PlatformStorageTargetManagement.RECORD;

@RestController
@RequestMapping("/api/v1/platform-storage-targets")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequireTenantType("ADMIN")
public class PlatformStorageTargetController {
    private final PlatformStorageTargetManagement storage;

    PlatformStorageTargetController(PlatformStorageTargetManagement storage) {
        this.storage = storage;
    }

    @GetMapping
    @RequirePermission(permissionCode = RECORD + ":read", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<PlatformStorageTargetManagement.StorageTargetListView> list() {
        return WebResponse.success(storage.list(SecurityContextHolder.requireContext()));
    }

    @PostMapping
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<PlatformStorageTargetManagement.StorageTargetRevisionView> register(@RequestBody StorageTargetRegistrationRequest input) {
        return WebResponse.success(storage.register(SecurityContextHolder.requireContext(), input.provider(), input.bucket(),
                input.endpoint(), input.region(), input.boundedReadRegion()));
    }

    @PutMapping("/current")
    @RequirePermission(permissionCode = RECORD + ":write", resourceCode = RECORD, scope = DataScopeType.ALL)
    public WebResponse<PlatformStorageTargetManagement.StorageTargetSelectionView> select(@RequestBody StorageTargetSelectionRequest input) {
        return WebResponse.success(storage.select(SecurityContextHolder.requireContext(), id(input.revisionId(), "revisionId"),
                id(input.bindingId(), "bindingId"),
                input.expectedCurrentRevisionId() == null ? null : id(input.expectedCurrentRevisionId(), "expectedCurrentRevisionId"),
                LongValueContract.nonNegativeString(input.expectedSelectionVersion(), "expectedSelectionVersion")));
    }

    @PutMapping("/{revisionId}/binding")
    @RequirePermission(permissionCode = BINDING + ":write", resourceCode = BINDING, scope = DataScopeType.ALL)
    public WebResponse<PlatformStorageTargetManagement.StorageTargetBindingView> bind(@PathVariable String revisionId, @RequestBody StorageTargetBindingRequest input) {
        return WebResponse.success(storage.bind(SecurityContextHolder.requireContext(), id(revisionId, "revisionId"),
                id(input.credentialId(), "credentialId")));
    }

    @PostMapping("/{revisionId}/binding/unbind")
    @RequirePermission(permissionCode = BINDING + ":write", resourceCode = BINDING, scope = DataScopeType.ALL)
    public WebResponse<Void> unbind(@PathVariable String revisionId, @RequestBody StorageTargetUnbindingRequest input) {
        storage.unbind(SecurityContextHolder.requireContext(), id(revisionId, "revisionId"), id(input.bindingId(), "bindingId"),
                LongValueContract.nonNegativeString(input.bindingVersion(), "bindingVersion"));
        return WebResponse.success(null);
    }

    private static Long id(Object value, String field) {
        return LongValueContract.positiveString(value, field);
    }

    public record StorageTargetRegistrationRequest(PlatformStorageTargetManagement.Provider provider, String bucket,
            String endpoint, String region, String boundedReadRegion) implements StrictRequestBodyContract {
        public StorageTargetRegistrationRequest {
            if (provider == null || invalid(bucket, 255) || invalid(endpoint, 2000) || invalid(region, 64)
                    || boundedReadRegion != null && invalid(boundedReadRegion, 64))
                throw new IllegalArgumentException("FILE_STORAGE_TARGET_COORDINATES_INVALID");
        }

        private static boolean invalid(String value, int maximum) {
            return value == null || value.isBlank() || value.length() > maximum;
        }
    }

    public record StorageTargetSelectionRequest(@Schema(type = "string") Object revisionId, @Schema(type = "string") Object bindingId,
            @Schema(type = "string", nullable = true) @JsonProperty(required = true) Object expectedCurrentRevisionId,
            @Schema(type = "string") Object expectedSelectionVersion) implements StrictRequestBodyContract { }

    public record StorageTargetBindingRequest(@Schema(type = "string") Object credentialId) implements StrictRequestBodyContract { }

    public record StorageTargetUnbindingRequest(@Schema(type = "string") Object bindingId, @Schema(type = "string") Object bindingVersion)
            implements StrictRequestBodyContract { }
}
