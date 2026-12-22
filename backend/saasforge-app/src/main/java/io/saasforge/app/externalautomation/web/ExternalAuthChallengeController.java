package io.saasforge.app.externalautomation.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAuthChallengeView;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/external-auth-challenges")
@RequirePrincipal({PrincipalType.SYS_USER, PrincipalType.CUSTOMER})
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ExternalAuthChallengeController {

    private final ObjectProvider<ExternalAuthChallengeService> challengeServiceProvider;

    public ExternalAuthChallengeController(ObjectProvider<ExternalAuthChallengeService> challengeServiceProvider) {
        this.challengeServiceProvider = challengeServiceProvider;
    }

    @GetMapping("/{challengeId}")
    public WebResponse<ExternalAuthChallengeResponse> get(@PathVariable Long challengeId) {
        return WebResponse.success(ExternalAuthChallengeResponse.from(challengeService().get(SecurityContextHolder.requireContext(), challengeId)));
    }

    @PostMapping("/{challengeId}/response")
    public WebResponse<ExternalAuthChallengeResponse> answer(
            @PathVariable Long challengeId,
            @RequestBody SubmitExternalAuthResponseRequest request
    ) {
        return WebResponse.success(ExternalAuthChallengeResponse.from(challengeService().answer(
                SecurityContextHolder.requireContext(), challengeId, request.code(), request.confirmed()
        )));
    }

    private ExternalAuthChallengeService challengeService() {
        return FeatureAvailability.require(
                challengeServiceProvider,
                "EXTERNAL_AUTOMATION_FEATURE_UNAVAILABLE",
                "external automation feature is not configured"
        );
    }

    public record SubmitExternalAuthResponseRequest(String code, boolean confirmed) {
        public SubmitExternalAuthResponseRequest {
            if (code == null || code.isBlank()) {
                throw new IllegalArgumentException("code must not be blank");
            }
        }
    }

    public record ExternalAuthChallengeResponse(
            Long challengeId,
            Long externalSiteAccountId,
            Long jobId,
            String type,
            String status,
            Instant expiresAt,
            int attemptCount,
            Instant createdAt,
            Instant updatedAt
    ) {
        private static ExternalAuthChallengeResponse from(ExternalAuthChallengeView view) {
            return new ExternalAuthChallengeResponse(view.challengeId(), view.externalSiteAccountId(), view.jobId(), view.type().name(),
                    view.status().name(), view.expiresAt(), view.attemptCount(), view.createdAt(), view.updatedAt());
        }
    }
}
