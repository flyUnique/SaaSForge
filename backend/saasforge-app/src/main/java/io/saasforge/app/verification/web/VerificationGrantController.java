package io.saasforge.app.verification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.verification.application.GrantApplicationService;
import io.saasforge.verification.application.command.CreateGrantCommand;
import io.saasforge.verification.application.command.DeriveGrantCommand;
import io.saasforge.verification.application.result.DerivedGrantResult;
import io.saasforge.verification.application.result.GrantCreationResult;
import io.saasforge.verification.domain.VerificationPurpose;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/verification")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class VerificationGrantController {

    private static final String RESOURCE_CODE = "verification:grant";

    private final ObjectProvider<GrantApplicationService> grantApplicationServiceProvider;

    public VerificationGrantController(ObjectProvider<GrantApplicationService> grantApplicationServiceProvider) {
        this.grantApplicationServiceProvider = grantApplicationServiceProvider;
    }

    @PostMapping("/grants")
    @RequirePermission(permissionCode = "verification:grant:create", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<GrantCreationResult> createGrant(@RequestBody CreateGrantRequest request) {
        return WebResponse.success(grantApplicationService().createGrant(new CreateGrantCommand(
                SecurityContextHolder.requireContext(),
                request.purpose(),
                request.scopes(),
                ttl(request.expiresInMinutes())
        )));
    }

    @PostMapping("/grants/derive")
    @RequirePrincipal(PrincipalType.GRANT)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    public WebResponse<DerivedGrantResult> derive(@RequestBody DeriveGrantRequest request) {
        return WebResponse.success(grantApplicationService().deriveSessionGrant(new DeriveGrantCommand(
                SecurityContextHolder.requireContext(), request.purpose()
        )));
    }

    private GrantApplicationService grantApplicationService() {
        return grantApplicationServiceProvider.getObject();
    }

    private static Duration ttl(Long expiresInMinutes) {
        return expiresInMinutes == null ? null : Duration.ofMinutes(expiresInMinutes);
    }

    public record CreateGrantRequest(
            VerificationPurpose purpose,
            Long expiresInMinutes,
            Set<String> scopes
    ) {
        public CreateGrantRequest {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        }
    }
    public record DeriveGrantRequest(io.saasforge.verification.domain.VerificationPurpose purpose) {
        public DeriveGrantRequest { java.util.Objects.requireNonNull(purpose, "purpose must not be null"); }
    }
}
