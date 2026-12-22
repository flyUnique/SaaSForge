package io.saasforge.app.verification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.ClientRequestAttributes;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.command.CreateEmailChallengeCommand;
import io.saasforge.verification.application.command.CreateSmsChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.application.result.SmsChallengeResult;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.application.result.VerifyChallengeResult;
import io.saasforge.verification.domain.VerificationPurpose;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/verifications")
@RequirePrincipal({PrincipalType.GRANT, PrincipalType.CUSTOMER, PrincipalType.SYS_USER})
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class VerificationChallengeController {

    private final ObjectProvider<VerificationApplicationService> verificationApplicationServiceProvider;

    public VerificationChallengeController(
            ObjectProvider<VerificationApplicationService> verificationApplicationServiceProvider
    ) {
        this.verificationApplicationServiceProvider = verificationApplicationServiceProvider;
    }

    @PostMapping("/sms/challenges")
    public WebResponse<SmsChallengeResult> createSmsChallenge(
            @RequestBody CreateSmsChallengeRequest request,
            HttpServletRequest servletRequest
    ) {
        return WebResponse.success(verificationApplicationService().createSmsChallenge(new CreateSmsChallengeCommand(
                SecurityContextHolder.requireContext(),
                request.purpose(),
                request.phoneNumber(),
                request.bizType(),
                request.bizId(),
                ClientRequestAttributes.sourceIp(servletRequest),
                ClientRequestAttributes.deviceId(servletRequest, request.deviceId())
        )));
    }

    @PostMapping("/email/challenges")
    public WebResponse<VerificationChallengeResult> createEmailChallenge(
            @RequestBody CreateEmailChallengeRequest request,
            HttpServletRequest servletRequest
    ) {
        return WebResponse.success(verificationApplicationService().createEmailChallenge(new CreateEmailChallengeCommand(
                SecurityContextHolder.requireContext(),
                request.purpose(),
                request.emailAddress(),
                request.bizType(),
                request.bizId(),
                ClientRequestAttributes.sourceIp(servletRequest),
                ClientRequestAttributes.deviceId(servletRequest, request.deviceId())
        )));
    }

    @PostMapping("/challenges/{challengeId}/verify")
    public WebResponse<VerifyChallengeResult> verify(
            @PathVariable Long challengeId,
            @RequestBody VerifyChallengeRequest request
    ) {
        return WebResponse.success(verificationApplicationService().verifyChallenge(new VerifyChallengeCommand(
                SecurityContextHolder.requireContext(),
                challengeId,
                request.code(),
                request.purpose(),
                request.bizType(),
                request.bizId()
        , false)));
    }

    private VerificationApplicationService verificationApplicationService() {
        return verificationApplicationServiceProvider.getObject();
    }

    public record CreateSmsChallengeRequest(
            VerificationPurpose purpose,
            String phoneNumber,
            String bizType,
            String bizId,
            String deviceId
    ) {
    }

    public record CreateEmailChallengeRequest(
            VerificationPurpose purpose,
            String emailAddress,
            String bizType,
            String bizId,
            String deviceId
    ) {
    }

    public record VerifyChallengeRequest(
            String code,
            VerificationPurpose purpose,
            String bizType,
            String bizId
    ) {
    }
}
