package io.saasforge.app.auth.otp;

import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.IssuedTenantSelectionToken;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.error.ApplicationException;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamOtpLoginCandidate;
import io.saasforge.iam.application.IamOtpLoginChannel;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.TenantIds;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationException;
import io.saasforge.verification.application.command.ConsumeVerifiedChallengeCommand;
import io.saasforge.verification.application.command.CreateVerificationChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class OtpLoginApplicationService {

    private static final Logger log = LoggerFactory.getLogger(OtpLoginApplicationService.class);
    private static final String ADMIN_BIZ_TYPE = "SYS_USER_LOGIN";
    private static final VerificationPurpose LOGIN_PURPOSE = VerificationPurpose.of("LOGIN");
    private static final Duration MISSING_CANDIDATE_TTL = Duration.ofMinutes(5);

    private final VerificationApplicationService verificationApplicationService;
    private final IamAuthenticationService iamAuthenticationService;
    private final LoginAttemptTokenService loginAttemptTokenService;
    private final AuthTokenService authTokenService;
    private final TenantSelectionTokenService tenantSelectionTokenService;
    private final RefreshSessionService refreshSessionService;
    private final Clock clock;
    private final io.saasforge.app.auth.application.SysUserLoginIssuanceService loginIssuance;

    public OtpLoginApplicationService(
            VerificationApplicationService verificationApplicationService,
            IamAuthenticationService iamAuthenticationService,
            LoginAttemptTokenService loginAttemptTokenService,
            AuthTokenService authTokenService,
            TenantSelectionTokenService tenantSelectionTokenService,
            RefreshSessionService refreshSessionService,
            Clock clock
    ) {
        this.verificationApplicationService = Objects.requireNonNull(
                verificationApplicationService,
                "verificationApplicationService must not be null"
        );
        this.iamAuthenticationService = Objects.requireNonNull(
                iamAuthenticationService,
                "iamAuthenticationService must not be null"
        );
        this.loginAttemptTokenService = Objects.requireNonNull(
                loginAttemptTokenService,
                "loginAttemptTokenService must not be null"
        );
        this.authTokenService = Objects.requireNonNull(authTokenService, "authTokenService must not be null");
        this.tenantSelectionTokenService = Objects.requireNonNull(
                tenantSelectionTokenService,
                "tenantSelectionTokenService must not be null"
        );
        this.refreshSessionService = Objects.requireNonNull(
                refreshSessionService,
                "refreshSessionService must not be null"
        );
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.loginIssuance = new io.saasforge.app.auth.application.SysUserLoginIssuanceService(iamAuthenticationService,
                authTokenService, tenantSelectionTokenService, refreshSessionService, clock);
    }

    public OtpLoginVerificationResult startAdminLoginVerification(OtpLoginVerificationCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Optional<IamOtpLoginCandidate> candidate = iamAuthenticationService.findOtpLoginCandidate(
                toIamChannel(command.channel()), command.account()
        );
        OtpLoginVerificationResult result = candidate.map(value -> startVerificationOrUnavailable(
                        command,
                        new OtpLoginCandidate(
                                PrincipalType.SYS_USER,
                                value.userId(),
                                adminTenant(command.entranceContext()),
                                command.channel(),
                                value.recipientAddress()
                        ),
                        ADMIN_BIZ_TYPE,
                        adminBizId(value.userId())
                ))
                .orElseGet(() -> unavailableAttempt(command, ADMIN_BIZ_TYPE));
        log.info(
                "otpLoginVerificationStarted principalType={} channel={} bizType={} loginAllowed={} traceId={}",
                PrincipalType.SYS_USER,
                command.channel(),
                ADMIN_BIZ_TYPE,
                result.loginAllowed(),
                traceId(command.entranceContext())
        );
        return result;
    }

    @Transactional
    public AdminOtpLoginResult completeAdminOtpLogin(OtpLoginCodeCommand command) {
        try {
            AdminOtpLoginResult result = completeAdminOtpLoginInternal(command);
            log.info(
                    "otpLoginCompleted principalType={} status={} tenantCount={} traceId={}",
                    PrincipalType.SYS_USER,
                    result.status(),
                    result.tenants().size(),
                    traceId(command.entranceContext())
            );
            return result;
        } catch (ApplicationException exception) {
            log.warn(
                    "otpLoginFailed principalType={} bizType={} errorCode={} traceId={}",
                    PrincipalType.SYS_USER,
                    ADMIN_BIZ_TYPE,
                    exception.errorCode(),
                    command == null ? null : traceId(command.entranceContext())
            );
            throw OtpLoginException.invalid();
        }
    }

    private AdminOtpLoginResult completeAdminOtpLoginInternal(OtpLoginCodeCommand command) {
        LoginAttemptToken token = permittedToken(command, ADMIN_BIZ_TYPE);
        Long userId = parseAdminUserId(token.bizId());
        IamOtpLoginCandidate candidate = iamAuthenticationService.findOtpLoginCandidateById(
                        userId,
                        toIamChannel(token.channel())
                )
                .orElseThrow(OtpLoginApplicationService::invalidAttempt);
        SecurityContext context = preAuthContext(
                adminTenant(command.entranceContext()), command.appContext(), command.entranceContext(), token.channel()
        );
        verifyAndConsume(context, token, command.code(), candidate.recipientAddress());
        return AdminOtpLoginResult.from(loginIssuance.complete(userId,
                new io.saasforge.app.auth.client.AppClientContext(command.appContext(), command.clientCode(), command.refreshClientType()),
                io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null));
    }

    @Transactional
    private OtpLoginVerificationResult startVerification(
            OtpLoginVerificationCommand command,
            OtpLoginCandidate candidate,
            String bizType,
            String bizId
    ) {
        SecurityContext context = preAuthContext(
                candidate.tenantContext(), command.appContext(), command.entranceContext(), candidate.channel()
        );
        VerificationChallengeResult challenge = verificationApplicationService.createChallenge(
                new CreateVerificationChallengeCommand(
                        context,
                        candidate.channel(),
                        LOGIN_PURPOSE,
                        candidate.recipientAddress(),
                        bizType,
                        bizId,
                        command.clientIp(),
                        command.deviceId(),
                        true
                )
        );
        LoginAttemptClientBinding clientBinding = clientBinding(command, bizType);
        LoginAttemptToken token = loginAttemptTokenService.issue(new LoginAttemptToken(
                null,
                challenge.challengeId(),
                candidate.channel(),
                recipientHash(candidate.recipientAddress()),
                bizType,
                bizId,
                challenge.expiresAt(),
                true,
                clientBinding.appId(),
                clientBinding.appCode(),
                clientBinding.clientCode(),
                clientBinding.refreshClientType()
        ));
        return new OtpLoginVerificationResult(token.token(), "***", challenge.expiresAt(), true);
    }

    private OtpLoginVerificationResult startVerificationOrUnavailable(
            OtpLoginVerificationCommand command,
            OtpLoginCandidate candidate,
            String bizType,
            String bizId
    ) {
        try {
            return startVerification(command, candidate, bizType, bizId);
        } catch (VerificationException exception) {
            return unavailableAttempt(command, bizType);
        }
    }

    private OtpLoginVerificationResult unavailableAttempt(OtpLoginVerificationCommand command, String bizType) {
        Instant expiresAt = clock.instant().plus(MISSING_CANDIDATE_TTL);
        LoginAttemptClientBinding clientBinding = clientBinding(command, bizType);
        LoginAttemptToken token = loginAttemptTokenService.issue(new LoginAttemptToken(
                null,
                null,
                command.channel(),
                "unavailable",
                bizType,
                "unavailable",
                expiresAt,
                false,
                clientBinding.appId(),
                clientBinding.appCode(),
                clientBinding.clientCode(),
                clientBinding.refreshClientType()
        ));
        return new OtpLoginVerificationResult(token.token(), "***", expiresAt, false);
    }

    private LoginAttemptToken permittedToken(OtpLoginCodeCommand command, String expectedBizType) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.code() == null || command.code().isBlank()) {
            throw invalidAttempt();
        }
        LoginAttemptToken token = loginAttemptTokenService.parse(command.loginAttemptToken());
        if (!token.loginAllowed() || token.challengeId() == null || !expectedBizType.equals(token.bizType())) {
            throw invalidAttempt();
        }
        if (!matchesClientBinding(token, clientBinding(command, expectedBizType))) {
            throw invalidAttempt();
        }
        return token;
    }

    private void verifyAndConsume(
            SecurityContext context,
            LoginAttemptToken token,
            String code,
            String expectedRecipientAddress
    ) {
        verificationApplicationService.verifyChallenge(new VerifyChallengeCommand(
                context,
                token.challengeId(),
                code,
                LOGIN_PURPOSE,
                token.bizType(),
                token.bizId(),
                true
        ));
        verificationApplicationService.consumeVerifiedChallenge(new ConsumeVerifiedChallengeCommand(
                context,
                LOGIN_PURPOSE,
                token.bizType(),
                token.bizId(),
                token.challengeId(),
                token.channel(),
                expectedRecipientAddress,
                true
        ));
    }

    private IssuedLoginSession issueLoginSession(
            SecurityContext context,
            RefreshClientType clientType,
            String clientCode
    ) {
        IssuedRefreshSession refreshSession = refreshSessionService.create(new CreateRefreshSessionCommand(
                context, clientType, clientCode, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        IssuedAuthToken authToken = authTokenService.issueToken(
                refreshSession.context().withSessionId(refreshSession.sessionId())
        );
        return new IssuedLoginSession(authToken, refreshSession);
    }

    private static LoginAttemptClientBinding clientBinding(OtpLoginVerificationCommand command, String bizType) {
        return clientBinding(command.appContext(), command.clientCode(), command.refreshClientType(), bizType);
    }

    private static LoginAttemptClientBinding clientBinding(OtpLoginCodeCommand command, String bizType) {
        return clientBinding(command.appContext(), command.clientCode(), command.refreshClientType(), bizType);
    }

    private static LoginAttemptClientBinding clientBinding(
            AppContext appContext,
            String clientCode,
            RefreshClientType refreshClientType,
            String bizType
    ) {
        Objects.requireNonNull(appContext, "appContext must not be null");
        if (clientCode == null || clientCode.isBlank() || refreshClientType == null) {
            throw invalidAttempt();
        }
        boolean adminLogin = ADMIN_BIZ_TYPE.equals(bizType);
        if (adminLogin && refreshClientType != RefreshClientType.ADMIN_WEB
                && refreshClientType != RefreshClientType.BUSINESS_WEB) {
            throw invalidAttempt();
        }
        if (!adminLogin && refreshClientType != RefreshClientType.MINIAPP
                && refreshClientType != RefreshClientType.BUSINESS_WEB
                && refreshClientType != RefreshClientType.PORTAL_WEB) {
            throw invalidAttempt();
        }
        return new LoginAttemptClientBinding(
                appContext.appId(), appContext.appCode(), clientCode, refreshClientType
        );
    }

    private static boolean matchesClientBinding(
            LoginAttemptToken token,
            LoginAttemptClientBinding expected
    ) {
        return token.appId() != null
                && token.appId().equals(expected.appId())
                && token.appCode() != null
                && token.appCode().equals(expected.appCode())
                && token.clientCode() != null
                && token.clientCode().equals(expected.clientCode())
                && token.refreshClientType() == expected.refreshClientType();
    }

    private static SecurityContext preAuthContext(
            TenantContext tenantContext,
            AppContext appContext,
            SecurityContext entranceContext,
            VerificationChannel channel
    ) {
        Objects.requireNonNull(entranceContext, "entranceContext must not be null");
        String permissionPrefix = "verification:" + channel.name().toLowerCase(java.util.Locale.ROOT) + ":";
        String requestSource = entranceContext.executionReference();
        if (requestSource == null || requestSource.isBlank()) {
            requestSource = entranceContext.traceId();
        }
        return SecurityContext.anonymousRequest(
                tenantContext,
                appContext,
                entranceContext.traceId(),
                requestSource,
                Set.of(
                        permissionPrefix + "create",
                        permissionPrefix + "verify",
                        permissionPrefix + "consume"
                )
        );
    }

    private static TenantContext adminTenant(SecurityContext entranceContext) {
        Objects.requireNonNull(entranceContext, "entranceContext must not be null");
        if (TenantIds.DEFAULT_ADMIN_TENANT_ID.equals(entranceContext.tenantId())) {
            return entranceContext.tenantContext();
        }
        return new TenantContext(TenantIds.DEFAULT_ADMIN_TENANT_ID, "admin", "ADMIN", "Admin", 0L);
    }

    private static IamOtpLoginChannel toIamChannel(VerificationChannel channel) {
        return switch (Objects.requireNonNull(channel, "channel must not be null")) {
            case SMS -> IamOtpLoginChannel.SMS;
            case EMAIL -> IamOtpLoginChannel.EMAIL;
        };
    }

    private static String adminBizId(Long userId) {
        return "SYS_USER:" + userId;
    }

    private static Long parseAdminUserId(String value) {
        String[] parts = value == null ? new String[0] : value.split(":", -1);
        if (parts.length != 2 || !"SYS_USER".equals(parts[0])) {
            throw invalidAttempt();
        }
        try {
            return Long.parseLong(parts[1]);
        } catch (NumberFormatException exception) {
            throw invalidAttempt();
        }
    }

    private static String recipientHash(String recipient) {
        return Sha256Digests.bytes(recipient.trim().getBytes(StandardCharsets.UTF_8));
    }

    private static AuthTokenException invalidAttempt() {
        return new AuthTokenException("invalid login attempt");
    }

    private static String traceId(SecurityContext context) {
        return context == null ? null : context.traceId();
    }

    private record LoginAttemptClientBinding(
            Long appId,
            String appCode,
            String clientCode,
            RefreshClientType refreshClientType
    ) {
    }

    private record IssuedLoginSession(IssuedAuthToken authToken, IssuedRefreshSession refreshSession) {
    }
}
