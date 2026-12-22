package io.saasforge.app.notification.web;

import io.saasforge.app.credential.smtp.ManagedSmtpCredentials;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.DataScopeType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications/email-settings/smtp-credential")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationSmtpCredentialController {
    private static final String RESOURCE = "notification:message";
    private final ManagedSmtpCredentials credentials;

    public NotificationSmtpCredentialController(ManagedSmtpCredentials credentials) {
        this.credentials = credentials;
    }

    @GetMapping
    @RequirePermission(permissionCode = "notification:message:read", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedSmtpCredentials.Selection> selection() {
        return WebResponse.success(credentials.selection(SecurityContextHolder.requireContext()));
    }

    @PutMapping
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ManagedSmtpCredentials.Selection> bind(@Valid @RequestBody BindingRequest request) {
        return WebResponse.success(credentials.select(SecurityContextHolder.requireContext(),
                LongValueContract.positiveString(request.connectionId(), "connectionId"),
                LongValueContract.positiveString(request.connectionRevision(), "connectionRevision"),
                LongValueContract.positiveString(request.credentialId(), "credentialId")));
    }

    @PostMapping("/retire")
    @RequirePermission(permissionCode = "notification:message:manage", resourceCode = RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<Void> retire(@Valid @RequestBody RetirementRequest request) {
        credentials.retire(SecurityContextHolder.requireContext(), request.ownerScope(),
                LongValueContract.positiveString(request.bindingId(), "bindingId"),
                LongValueContract.nonNegativeString(request.versionNo(), "versionNo"));
        return WebResponse.success(null);
    }

    public record RetirementRequest(@NotNull MetadataScope ownerScope,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object bindingId,
            @NotNull @Schema(type = "string", pattern = "0|[1-9][0-9]*") Object versionNo) { }

    public record BindingRequest(@NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object connectionId,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object connectionRevision,
            @NotNull @Schema(type = "string", pattern = "[1-9][0-9]*") Object credentialId) { }
}
