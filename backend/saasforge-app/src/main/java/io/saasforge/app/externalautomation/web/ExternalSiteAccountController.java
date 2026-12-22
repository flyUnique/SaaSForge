package io.saasforge.app.externalautomation.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.externalautomation.application.CreateExternalSiteAccountCommand;
import io.saasforge.externalautomation.application.ExternalSiteAccountPage;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.application.ExternalSiteAccountView;
import io.saasforge.externalautomation.application.ReplaceExternalCredentialsCommand;
import io.saasforge.externalautomation.application.UpdateExternalSiteAccountCommand;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/external-site-accounts")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ExternalSiteAccountController {

    private final ObjectProvider<ExternalSiteAccountService> accountServiceProvider;

    public ExternalSiteAccountController(ObjectProvider<ExternalSiteAccountService> accountServiceProvider) {
        this.accountServiceProvider = accountServiceProvider;
    }

    @PostMapping
    @RequirePermission(permissionCode = "external-automation:account:create", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> create(@RequestBody CreateExternalSiteAccountRequest request) {
        ExternalSiteAccountView view = accountService().create(new CreateExternalSiteAccountCommand(
                context(), new io.saasforge.externalautomation.core.ExternalAccountOwner(request.ownerType(), request.ownerId()), request.siteCode(), request.accountAlias(), request.loginId(),
                request.authMode(), request.credentialId(), request.oauthConnectionId(), request.siteProfile()
        ));
        return WebResponse.success(ExternalSiteAccountResponse.from(view));
    }

    @GetMapping
    @RequirePermission(permissionCode = "external-automation:account:read", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<PageResult<ExternalSiteAccountResponse>> list(
            @RequestParam(required = false) String ownerType,
            @RequestParam(required = false) Long ownerId,
            @RequestParam(required = false) String siteCode,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ExternalSiteAccountPage page = accountService().list(
                context(),
                new ExternalSiteAccountFilter(ownerType == null && ownerId == null ? null : new io.saasforge.externalautomation.core.ExternalAccountOwner(ownerType, ownerId), siteCode),
                Math.toIntExact(pageRequest.offset()),
                pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(page.records().stream().map(ExternalSiteAccountResponse::from).toList(), page.total(), pageRequest));
    }

    @GetMapping("/{accountId}")
    @RequirePermission(permissionCode = "external-automation:account:read", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> get(@PathVariable Long accountId) {
        return WebResponse.success(ExternalSiteAccountResponse.from(accountService().get(context(), accountId)));
    }

    @PutMapping("/{accountId}")
    @RequirePermission(permissionCode = "external-automation:account:update", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> update(@PathVariable Long accountId, @RequestBody UpdateExternalSiteAccountRequest request) {
        return WebResponse.success(ExternalSiteAccountResponse.from(accountService().update(new UpdateExternalSiteAccountCommand(
                context(), accountId, request.accountAlias(), request.siteProfile()
        ))));
    }

    @PutMapping("/{accountId}/credentials")
    @RequirePermission(permissionCode = "external-automation:account:update-credentials", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> replaceCredentials(
            @PathVariable Long accountId,
            @RequestBody ReplaceCredentialsRequest request
    ) {
        return WebResponse.success(ExternalSiteAccountResponse.from(accountService().replaceCredentials(
                new ReplaceExternalCredentialsCommand(context(), accountId, request.versionNo(), request.credentialId(), request.oauthConnectionId())
        )));
    }

    @PostMapping("/{accountId}/verify")
    @RequirePermission(permissionCode = "external-automation:account:verify", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<VerificationJobResponse> verify(@PathVariable Long accountId) {
        AsyncJob job = accountService().verify(context(), accountId);
        return WebResponse.success(new VerificationJobResponse(job.jobId(), job.status().name()));
    }

    @PostMapping("/{accountId}/disable")
    @RequirePermission(permissionCode = "external-automation:account:disable", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> disable(@PathVariable Long accountId) {
        return WebResponse.success(ExternalSiteAccountResponse.from(accountService().disable(context(), accountId)));
    }

    @PostMapping("/{accountId}/activate")
    @RequirePermission(permissionCode = "external-automation:account:activate", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<ExternalSiteAccountResponse> activate(@PathVariable Long accountId) {
        return WebResponse.success(ExternalSiteAccountResponse.from(accountService().activate(context(), accountId)));
    }

    @DeleteMapping("/{accountId}")
    @RequirePermission(permissionCode = "external-automation:account:delete", resourceCode = "external-automation:account", scope = DataScopeType.ALL)
    public WebResponse<Void> delete(@PathVariable Long accountId) {
        accountService().delete(context(), accountId);
        return WebResponse.success(null);
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    private ExternalSiteAccountService accountService() {
        return FeatureAvailability.require(
                accountServiceProvider,
                "EXTERNAL_AUTOMATION_FEATURE_UNAVAILABLE",
                "external automation feature is not configured"
        );
    }

    public record CreateExternalSiteAccountRequest(
            String ownerType,
            Long ownerId,
            String siteCode,
            String accountAlias,
            String loginId,
            ExternalAuthMode authMode,
            Long credentialId,
            Long oauthConnectionId,
            Map<String, Object> siteProfile
    ) {
        public CreateExternalSiteAccountRequest {
            new io.saasforge.externalautomation.core.ExternalAccountOwner(ownerType, ownerId);
            siteCode = requireText(siteCode, "siteCode");
            accountAlias = requireText(accountAlias, "accountAlias");
            loginId = requireText(loginId, "loginId");
            authMode = authMode == null ? ExternalAuthMode.PASSWORD : authMode;
            if (credentialId == null || credentialId <= 0) throw new IllegalArgumentException("credentialId must be positive");
            siteProfile = copyJsonObject(siteProfile);
        }
    }

    public record UpdateExternalSiteAccountRequest(String accountAlias, Map<String, Object> siteProfile) {
        public UpdateExternalSiteAccountRequest {
            accountAlias = requireText(accountAlias, "accountAlias");
            siteProfile = copyJsonObject(siteProfile);
        }
    }

    public record ReplaceCredentialsRequest(long versionNo, Long credentialId, Long oauthConnectionId) {
        public ReplaceCredentialsRequest {
            if (credentialId == null || credentialId <= 0) throw new IllegalArgumentException("credentialId must be positive");
        }
    }

    public record ExternalSiteAccountResponse(
            Long accountId,
            String ownerType,
            Long ownerId,
            String siteCode,
            String accountAlias,
            String accountDisplayMask,
            ExternalAuthMode authMode,
            Map<String, Object> siteProfile,
            String status,
            Long credentialId,
            Long credentialBindingId,
            long accountBindingGeneration,
            io.saasforge.externalautomation.core.CredentialIdentity currentCredentialIdentity,
            io.saasforge.externalautomation.core.CredentialIdentity verifiedCredentialIdentity,
            boolean currentIdentityVerified,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
        public ExternalSiteAccountResponse {
            siteProfile = copyJsonObject(siteProfile);
        }

        private static ExternalSiteAccountResponse from(ExternalSiteAccountView view) {
            return new ExternalSiteAccountResponse(view.accountId(), view.owner().ownerType(), view.owner().ownerId(), view.siteCode(), view.accountAlias(),
                    view.accountDisplayMask(), view.authMode(), view.siteProfile(), view.status().name(), view.credentialId(), view.credentialBindingId(), view.accountBindingGeneration(),
                    view.currentCredentialIdentity(), view.verifiedCredentialIdentity(), view.currentIdentityVerified(), view.versionNo(), view.createdAt(), view.updatedAt());
        }
    }

    public record VerificationJobResponse(Long jobId, String status) {
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static Map<String, Object> copyJsonObject(Map<String, Object> value) {
        if (value == null || value.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }
}
