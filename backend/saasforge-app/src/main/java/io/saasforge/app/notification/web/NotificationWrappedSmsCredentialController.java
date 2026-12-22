package io.saasforge.app.notification.web;

import io.saasforge.app.credential.wrappedsms.ManagedWrappedSmsCredentials;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications/sms-providers/aliyun-wrapper-credentials")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationWrappedSmsCredentialController {
    private static final String RESOURCE = "notification:message";
    private final ManagedWrappedSmsCredentials credentials;

    public NotificationWrappedSmsCredentialController(ManagedWrappedSmsCredentials credentials) {
        this.credentials = credentials;
    }

    @GetMapping
    @RequirePermission(permissionCode = "notification:message:read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<List<ManagedWrappedSmsCredentials.Selection>> selections() {
        return WebResponse.success(credentials.selections(SecurityContextHolder.requireContext()));
    }

    @PutMapping
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedWrappedSmsCredentials.Selection> bind(@Valid @RequestBody BindingRequest request) {
        return WebResponse.success(credentials.select(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(request.providerId(), "providerId"),
                LongValueContract.positiveString(request.policyRevision(), "policyRevision"),
                LongValueContract.positiveString(request.credentialId(), "credentialId")));
    }

    @PostMapping("/unbind")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<Void> unbind(@Valid @RequestBody UnbindingRequest request) {
        credentials.unbind(SecurityContextHolder.requireContext(), request.ownerScope(),
                LongValueContract.positiveString(request.bindingId(), "bindingId"),
                LongValueContract.nonNegativeString(request.bindingVersion(), "bindingVersion"));
        return WebResponse.success(null);
    }

    public record BindingRequest(@NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object providerId,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object policyRevision,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object credentialId) { }

    public record UnbindingRequest(@NotNull MetadataScope ownerScope,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object bindingId,
            @NotNull @Schema(type = "string", pattern = "0|[1-9][0-9]*") Object bindingVersion) { }
}
