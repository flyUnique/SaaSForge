package io.saasforge.app.metadatarelease.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

@RestController
@RequestMapping("/api/v1/metadata-releases/installations/{installationId}/exchange-candidates")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ExchangeInstallationReviewController {
    private final ObjectProvider<ExchangeInstallationReviewAdapter> reviews;
    public ExchangeInstallationReviewController(ObjectProvider<ExchangeInstallationReviewAdapter> reviews) { this.reviews = reviews; }

    @GetMapping
    @RequirePermission(permissionCode = ReleasePreflightService.READ_PERMISSION, resourceCode = "metadata-release:installation", scope = DataScopeType.ALL)
    public WebResponse<ExchangeInstallationReviewAdapter.Page> list(@PathVariable Long installationId,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "10") int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw invalid();
        return WebResponse.success(service().list(access(), installationId, pageNo, pageSize));
    }

    @PostMapping("/{versionId}/submissions")
    @RequirePermission(permissionCode = ReleasePreflightService.READ_PERMISSION, resourceCode = "metadata-release:installation", scope = DataScopeType.ALL)
    public WebResponse<ExchangeInstallationReviewAdapter.CandidateView> submit(@PathVariable Long installationId, @PathVariable Long versionId,
            @RequestBody JsonNode body) {
        MetadataReleaseJsonInput.object(body, Set.of("subjectDigest"));
        var digest = digest(body);
        return WebResponse.success(service().submit(access(), installationId, versionId, digest));
    }

    @PostMapping("/{versionId}/decisions")
    @RequirePermission(permissionCode = ReleasePreflightService.READ_PERMISSION, resourceCode = "metadata-release:installation", scope = DataScopeType.ALL)
    public WebResponse<ExchangeInstallationReviewAdapter.CandidateView> decide(@PathVariable Long installationId, @PathVariable Long versionId,
            @RequestBody JsonNode body) {
        MetadataReleaseJsonInput.object(body, Set.of("subjectDigest", "outcome", "superAdministratorOverride", "reason"));
        var digest = digest(body);
        var outcome = ExchangeCandidateReview.Outcome.valueOf(MetadataReleaseJsonInput.text(body, "outcome"));
        var override = body.get("superAdministratorOverride");
        if (override == null || !override.isBoolean()) throw invalid();
        String reason = body.hasNonNull("reason") ? MetadataReleaseJsonInput.text(body, "reason") : null;
        if (reason != null && reason.length() > 2000 || override.booleanValue() && reason == null) throw invalid();
        return WebResponse.success(service().decide(access(), installationId, versionId, digest,
                new ExchangeInstallationApprovalService.DecisionRequest(outcome, override.booleanValue(), reason)));
    }

    private static String digest(JsonNode body) {
        var digest = MetadataReleaseJsonInput.text(body, "subjectDigest");
        ExchangeContentDigest.requireLowercaseSha256(digest, "subjectDigest");
        return digest;
    }
    private ExchangeInstallationReviewAdapter service() {
        var service = reviews.getIfAvailable();
        if (service == null) throw new ApplicationException(ErrorType.CONFLICT, "EXCHANGE_INSTALLATION_REVIEW_UNAVAILABLE", "数据交换安装审核暂不可用");
        return service;
    }
    private static ReleaseAccess access() {
        var context = SecurityContextHolder.requireContext();
        return new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(context.actor().actorType(), context.actor().actorId(), null), context);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_REVIEW_REQUEST_INVALID"); }
}
