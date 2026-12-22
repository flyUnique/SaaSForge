package io.saasforge.app.auth.otp;

import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.IssuedAuthToken;
import io.saasforge.app.auth.token.IssuedTenantSelectionToken;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.IssuedRefreshSession;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.iam.application.IamOtpLoginCandidate;
import io.saasforge.iam.application.IamOtpLoginChannel;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationException;
import io.saasforge.verification.application.command.CreateVerificationChallengeCommand;
import io.saasforge.verification.application.command.ConsumeVerifiedChallengeCommand;
import io.saasforge.verification.application.command.VerifyChallengeCommand;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OtpLoginApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-30T00:00:00Z");
    private static final VerificationPurpose LOGIN = VerificationPurpose.of("LOGIN");

    @Test
    void tokenUsesOpaqueFixedLengthCiphertextAndSurvivesAServiceRestart() {
        String secret = "otp-login-secret-with-at-least-32-bytes";
        LoginAttemptTokenService service = new LoginAttemptTokenService(
                secret,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        LoginAttemptToken issued = service.issue(adminToken(
                7001L, "recipient-hash", "candidate-hash", true, new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web"
        ));
        LoginAttemptToken unavailable = service.issue(adminToken(
                null, "unavailable", "unavailable", false, new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web"
        ));

        LoginAttemptToken parsed = new LoginAttemptTokenService(secret, Clock.fixed(NOW, ZoneOffset.UTC))
                .parse(issued.token());

        assertThat(parsed.challengeId()).isEqualTo(7001L);
        assertThat(parsed.channel()).isEqualTo(VerificationChannel.EMAIL);
        assertThat(parsed.loginAllowed()).isTrue();
        assertThat(issued.token()).hasSize(unavailable.token().length());
        byte[] decodedCiphertext = Base64.getUrlDecoder().decode(issued.token());
        assertThat(decodedCiphertext).hasSize(412);
        String decodedText = new String(decodedCiphertext, StandardCharsets.ISO_8859_1);
        assertThat(decodedText)
                .doesNotContain("7001")
                .doesNotContain("candidate-hash")
                .doesNotContain("loginAllowed");
    }

    @Test
    void missingAdminCandidateReturnsNonLoginAttemptWithoutSendingChallenge() {
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        when(iam.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "missing"))
                .thenReturn(Optional.empty());
        LoginAttemptTokenService attempts = attempts();
        OtpLoginApplicationService service = service(verification, iam, attempts);

        OtpLoginVerificationResult result = service.startAdminLoginVerification(new OtpLoginVerificationCommand(
                entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                "missing", VerificationChannel.EMAIL, "127.0.0.1", "browser-1"
        ));

        assertThat(result.loginAllowed()).isFalse();
        assertThat(result.loginAttemptToken()).isNotBlank();
        assertThat(result.recipientMask()).isEqualTo("***");
        assertThat(attempts.parse(result.loginAttemptToken()).expiresAt()).isEqualTo(result.expiresAt());
        verifyNoInteractions(verification);
    }

    @Test
    void repeatedAdminCandidateStartIsNormalizedToUnavailableAttempt() {
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        when(iam.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "finance"))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(
                        1001L,
                        IamOtpLoginChannel.EMAIL,
                        "finance@example.com"
                )));
        when(verification.createChallenge(any())).thenThrow(new VerificationException(
                ErrorType.BUSINESS,
                "VERIFICATION_EMAIL_SEND_LIMIT_EXCEEDED",
                "email send limit exceeded"
        ));
        LoginAttemptTokenService attempts = attempts();
        OtpLoginApplicationService service = service(verification, iam, attempts);

        OtpLoginVerificationResult result = service.startAdminLoginVerification(new OtpLoginVerificationCommand(
                entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                "finance", VerificationChannel.EMAIL, "127.0.0.1", "browser-1"
        ));

        assertThat(result.loginAllowed()).isFalse();
        assertThat(result.recipientMask()).isEqualTo("***");
        assertThat(attempts.parse(result.loginAttemptToken()).loginAllowed()).isFalse();
    }

    @Test
    void adminVerificationCreatesPreAuthLoginChallengeWithOnlyVerificationScopes() {
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        when(iam.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "finance"))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(1001L, IamOtpLoginChannel.EMAIL, "finance@example.com")));
        when(verification.createChallenge(any())).thenReturn(new VerificationChallengeResult(
                7001L, VerificationChannel.EMAIL, "f***@example.com", NOW.plusSeconds(600)
        ));
        LoginAttemptTokenService attempts = attempts();
        OtpLoginApplicationService service = service(verification, iam, attempts);

        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        OtpLoginVerificationResult result = service.startAdminLoginVerification(new OtpLoginVerificationCommand(
                entranceContext(), secondaryApp, "app-b-admin-web", RefreshClientType.ADMIN_WEB,
                "finance", VerificationChannel.EMAIL, "127.0.0.1", "browser-1"
        ));

        ArgumentCaptor<CreateVerificationChallengeCommand> command = ArgumentCaptor.forClass(
                CreateVerificationChallengeCommand.class
        );
        verify(verification).createChallenge(command.capture());
        assertThat(command.getValue().purpose()).isEqualTo(LOGIN);
        assertThat(command.getValue().preAuth()).isTrue();
        assertThat(command.getValue().context().actor().actorType()).isEqualTo(PrincipalType.ANONYMOUS);
        assertThat(command.getValue().context().actor().actorId()).isNull();
        assertThat(command.getValue().context().authMethod()).isEqualTo(io.saasforge.security.AuthenticationMethod.ANONYMOUS);
        assertThat(command.getValue().context().executionReference()).isEqualTo("test-request:OtpLoginApplicationServiceTest");
        assertThat(command.getValue().context().appContext()).isEqualTo(secondaryApp);
        assertThat(command.getValue().context().permissionCodes())
                .containsExactlyInAnyOrder(
                        "verification:email:create",
                        "verification:email:verify",
                        "verification:email:consume"
                );
        assertThat(result.loginAttemptToken()).doesNotContain("7001");
        assertThat(result.recipientMask()).isEqualTo("***");
        assertThat(result.expiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(attempts.parse(result.loginAttemptToken()).expiresAt()).isEqualTo(result.expiresAt());
    }

    @Test
    void adminCompletionRejectsWhenNoActiveTenantRemains() {
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        when(iam.findOtpLoginCandidateById(1001L, IamOtpLoginChannel.EMAIL))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(1001L, IamOtpLoginChannel.EMAIL, "finance@example.com")));
        when(iam.availableTenants(1001L, new AppContext(1L, "app-one", "App One", 0L).appId())).thenReturn(List.of());
        LoginAttemptTokenService attempts = new LoginAttemptTokenService(
                "otp-login-secret-with-at-least-32-bytes", Clock.fixed(NOW, ZoneOffset.UTC)
        );
        LoginAttemptToken storedAttempt = adminAttempt(attempts);
        OtpLoginApplicationService service = service(verification, iam, attempts);

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> service.completeAdminOtpLogin(
                new OtpLoginCodeCommand(
                        entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                        storedAttempt.token(), "123456"
                )
        ))).isInstanceOf(OtpLoginException.class);
    }

    @Test
    void adminCompletionVerifiesAndConsumesBoundChallengeThenIssuesSessionForOneTenant() {
        LoginAttemptTokenService attempts = attempts();
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        AuthTokenService authTokens = mock(AuthTokenService.class);
        RefreshSessionService refreshSessions = mock(RefreshSessionService.class);
        TenantContext tenant = new TenantContext(8L, "tenant-8", "PLATFORM", "Tenant 8", 0L);
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        SecurityContext authenticatedContext = adminContext(tenant, secondaryApp);
        when(iam.findOtpLoginCandidateById(1001L, IamOtpLoginChannel.EMAIL))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(1001L, IamOtpLoginChannel.EMAIL, "finance@example.com")));
        when(iam.availableTenants(1001L, secondaryApp.appId())).thenReturn(List.of(tenant));
        when(iam.createSecurityContext(1001L, 8L, secondaryApp)).thenReturn(authenticatedContext);
        IssuedRefreshSession refresh = new IssuedRefreshSession(9001L, "refresh-1", NOW.plusSeconds(3600), authenticatedContext);
        when(refreshSessions.create(any(CreateRefreshSessionCommand.class))).thenReturn(refresh);
        when(authTokens.issueToken(any())).thenReturn(new IssuedAuthToken("Bearer", "access-1", NOW.plusSeconds(300)));
        OtpLoginApplicationService service = service(
                verification, iam, attempts, authTokens, mock(TenantSelectionTokenService.class), refreshSessions
        );

        AdminOtpLoginResult result = service.completeAdminOtpLogin(new OtpLoginCodeCommand(
                entranceContext(), secondaryApp, "app-b-admin-web", RefreshClientType.ADMIN_WEB,
                adminAttempt(attempts, secondaryApp, "app-b-admin-web").token(), "123456"
        ));

        assertThat(result.status()).isEqualTo(OtpAdminLoginStatus.AUTHENTICATED);
        assertThat(result.authToken().accessToken()).isEqualTo("access-1");
        ArgumentCaptor<VerifyChallengeCommand> verifyCommand = ArgumentCaptor.forClass(VerifyChallengeCommand.class);
        ArgumentCaptor<ConsumeVerifiedChallengeCommand> consumeCommand = ArgumentCaptor.forClass(
                ConsumeVerifiedChallengeCommand.class
        );
        verify(verification).verifyChallenge(verifyCommand.capture());
        verify(verification).consumeVerifiedChallenge(consumeCommand.capture());
        assertThat(verifyCommand.getValue().challengeId()).isEqualTo(7001L);
        assertThat(verifyCommand.getValue().purpose()).isEqualTo(LOGIN);
        assertThat(verifyCommand.getValue().bizType()).isEqualTo("SYS_USER_LOGIN");
        assertThat(verifyCommand.getValue().bizId()).isEqualTo("SYS_USER:1001");
        assertThat(consumeCommand.getValue().expectedRecipientAddress()).isEqualTo("finance@example.com");
        ArgumentCaptor<CreateRefreshSessionCommand> refreshCommand = ArgumentCaptor.forClass(CreateRefreshSessionCommand.class);
        verify(refreshSessions).create(refreshCommand.capture());
        assertThat(refreshCommand.getValue().clientType()).isEqualTo(RefreshClientType.ADMIN_WEB);
        assertThat(refreshCommand.getValue().clientCode()).isEqualTo("app-b-admin-web");
        assertThat(refreshCommand.getValue().context().appContext()).isEqualTo(secondaryApp);
    }

    @Test
    void adminCompletionUsesResolvedAppTenantsForTenantSelectionClaims() {
        LoginAttemptTokenService attempts = attempts();
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        TenantSelectionTokenService selections = mock(TenantSelectionTokenService.class);
        List<TenantContext> tenants = List.of(
                new TenantContext(8L, "tenant-8", "PLATFORM", "Tenant 8", 0L),
                new TenantContext(9L, "tenant-9", "PLATFORM", "Tenant 9", 0L)
        );
        when(iam.findOtpLoginCandidateById(1001L, IamOtpLoginChannel.EMAIL))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(1001L, IamOtpLoginChannel.EMAIL, "finance@example.com")));
        AppContext secondaryApp = new AppContext(2L, "app-b", "Secondary App", 0L);
        when(iam.availableTenants(1001L, secondaryApp.appId())).thenReturn(tenants);
        when(selections.issue(new TenantSelectionClaims(
                1001L, 2L, "app-b", "app-b-admin-web", Set.of(8L, 9L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        ))).thenReturn(new IssuedTenantSelectionToken("TENANT_SELECTION", "selection-1", NOW.plusSeconds(300)));
        OtpLoginApplicationService service = service(
                verification, iam, attempts, mock(AuthTokenService.class), selections,
                mock(RefreshSessionService.class)
        );

        AdminOtpLoginResult result = service.completeAdminOtpLogin(new OtpLoginCodeCommand(
                entranceContext(), secondaryApp, "app-b-admin-web", RefreshClientType.ADMIN_WEB,
                adminAttempt(attempts, secondaryApp, "app-b-admin-web").token(), "123456"
        ));

        assertThat(result.status()).isEqualTo(OtpAdminLoginStatus.TENANT_SELECTION_REQUIRED);
        assertThat(result.selectionToken().selectionToken()).isEqualTo("selection-1");
        assertThat(result.tenants()).containsExactlyElementsOf(tenants);
        verify(iam, org.mockito.Mockito.never()).createSecurityContext(any(), any(), any());
    }

    @Test
    void missingCandidateAttemptIsRejectedWithoutVerificationOrSessionIssuance() {
        LoginAttemptTokenService attempts = attempts();
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        AuthTokenService authTokens = mock(AuthTokenService.class);
        RefreshSessionService refreshSessions = mock(RefreshSessionService.class);
        OtpLoginApplicationService service = service(
                verification,
                mock(IamAuthenticationService.class),
                attempts,
                authTokens,
                mock(TenantSelectionTokenService.class),
                refreshSessions
        );
        LoginAttemptToken missingCandidateAttempt = attempts.issue(adminToken(
                null, "unavailable", "unavailable", false, new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web"
        ));

        assertThatThrownBy(() -> service.completeAdminOtpLogin(new OtpLoginCodeCommand(
                entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                missingCandidateAttempt.token(), "123456"
        ))).isInstanceOf(OtpLoginException.class);

        verifyNoInteractions(verification, authTokens, refreshSessions);
    }

    @Test
    void missingCandidateAndRealWrongCodeUseTheSamePublicFailureContract() {
        LoginAttemptTokenService attempts = attempts();
        VerificationApplicationService verification = mock(VerificationApplicationService.class);
        IamAuthenticationService iam = mock(IamAuthenticationService.class);
        when(iam.findOtpLoginCandidateById(1001L, IamOtpLoginChannel.EMAIL))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(
                        1001L,
                        IamOtpLoginChannel.EMAIL,
                        "finance@example.com"
                )));
        when(verification.verifyChallenge(any())).thenThrow(VerificationException.codeInvalid());
        OtpLoginApplicationService service = service(verification, iam, attempts);
        LoginAttemptToken unavailable = attempts.issue(adminToken(
                null, "unavailable", "unavailable", false, new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web"
        ));

        ApplicationException missingFailure = (ApplicationException) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.completeAdminOtpLogin(new OtpLoginCodeCommand(
                        entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                        unavailable.token(), "000000"
                ))
        );
        ApplicationException candidateFailure = (ApplicationException) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.completeAdminOtpLogin(new OtpLoginCodeCommand(
                        entranceContext(), new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB,
                        adminAttempt(attempts).token(), "000000"
                ))
        );

        assertThat(missingFailure.errorType()).isEqualTo(candidateFailure.errorType());
        assertThat(missingFailure.errorCode()).isEqualTo(candidateFailure.errorCode()).isEqualTo("OTP_LOGIN_INVALID");
        assertThat(missingFailure.getMessage()).isEqualTo(candidateFailure.getMessage());
    }

    @Test
    void encryptedAttemptsRejectMalformedTamperedAndExpiredTokens() {
        LoginAttemptTokenService attempts = attempts();
        String token = adminAttempt(attempts).token();

        assertThatThrownBy(() -> attempts.parse("not-an-attempt"))
                .isInstanceOf(io.saasforge.app.auth.token.AuthTokenException.class);
        byte[] decodedToken = Base64.getUrlDecoder().decode(token);
        decodedToken[decodedToken.length / 2] ^= 1;
        String tampered = Base64.getUrlEncoder().withoutPadding().encodeToString(decodedToken);
        assertThatThrownBy(() -> attempts.parse(tampered))
                .isInstanceOf(io.saasforge.app.auth.token.AuthTokenException.class);

        MutableClock clock = new MutableClock(NOW);
        LoginAttemptTokenService expiringAttempts = new LoginAttemptTokenService(
                "otp-login-secret-with-at-least-32-bytes", clock
        );
        LoginAttemptToken expiredAttempt = expiringAttempts.issue(new LoginAttemptToken(
                null, null, VerificationChannel.EMAIL, "unavailable", "SYS_USER_LOGIN", "unavailable",
                NOW.plusSeconds(1), false,
                new AppContext(1L, "app-one", "App One", 0L).appId(), new AppContext(1L, "app-one", "App One", 0L).appCode(),
                "platform-admin-web", RefreshClientType.ADMIN_WEB
        ));
        assertThat(expiringAttempts.parse(expiredAttempt.token()).expiresAt()).isEqualTo(NOW.plusSeconds(1));
        clock.set(NOW.plusSeconds(2));

        assertThatThrownBy(() -> expiringAttempts.parse(expiredAttempt.token()))
                .isInstanceOf(io.saasforge.app.auth.token.AuthTokenException.class)
                .hasMessage("login attempt token expired");
    }

    @SuppressWarnings("unchecked")
    private static OtpLoginApplicationService service(
            VerificationApplicationService verification,
            IamAuthenticationService iam
    ) {
        return service(
                verification,
                iam,
                new LoginAttemptTokenService("otp-login-secret-with-at-least-32-bytes", Clock.fixed(NOW, ZoneOffset.UTC))
        );
    }

    @SuppressWarnings("unchecked")
    private static OtpLoginApplicationService service(
            VerificationApplicationService verification,
            IamAuthenticationService iam,
            LoginAttemptTokenService attempts
    ) {
        return service(
                verification,
                iam,
                attempts,
                mock(AuthTokenService.class),
                mock(TenantSelectionTokenService.class),
                mock(RefreshSessionService.class)
        );
    }

    private static OtpLoginApplicationService service(
            VerificationApplicationService verification,
            IamAuthenticationService iam,
            LoginAttemptTokenService attempts,
            AuthTokenService authTokens,
            TenantSelectionTokenService selections,
            RefreshSessionService refreshSessions
    ) {
        return new OtpLoginApplicationService(
                verification,
                iam,
                attempts,
                authTokens,
                selections,
                refreshSessions,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private static LoginAttemptTokenService attempts() {
        return new LoginAttemptTokenService("otp-login-secret-with-at-least-32-bytes", Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static LoginAttemptToken adminToken(
            Long challengeId,
            String recipientHash,
            String bizId,
            boolean loginAllowed,
            AppContext appContext,
            String clientCode
    ) {
        return new LoginAttemptToken(
                null,
                challengeId,
                VerificationChannel.EMAIL,
                recipientHash,
                "SYS_USER_LOGIN",
                bizId,
                NOW.plusSeconds(300),
                loginAllowed,
                appContext.appId(),
                appContext.appCode(),
                clientCode,
                RefreshClientType.ADMIN_WEB
        );
    }

    private static LoginAttemptToken adminAttempt(LoginAttemptTokenService attempts) {
        return attempts.issue(adminToken(
                7001L, "recipient-hash", "SYS_USER:1001", true, new AppContext(1L, "app-one", "App One", 0L), "platform-admin-web"
        ));
    }

    private static LoginAttemptToken adminAttempt(
            LoginAttemptTokenService attempts,
            AppContext appContext,
            String clientCode
    ) {
        return attempts.issue(new LoginAttemptToken(
                null, 7001L, VerificationChannel.EMAIL, "recipient-hash", "SYS_USER_LOGIN", "SYS_USER:1001",
                NOW.plusSeconds(300), true, appContext.appId(), appContext.appCode(), clientCode, RefreshClientType.ADMIN_WEB
        ));
    }

    private static SecurityContext entranceContext() {
        return SecurityContext.anonymousRequest(
                new TenantContext(1L, "admin", "ADMIN", "Admin", 0L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                "trace-1",
                "test-request:OtpLoginApplicationServiceTest",
                Set.of()
        );
    }

    private static SecurityContext adminContext(TenantContext tenant) {
        return adminContext(tenant, new AppContext(1L, "app-one", "App One", 0L));
    }

    private static SecurityContext adminContext(TenantContext tenant, AppContext appContext) {
        return new SecurityContext(
                tenant,
                appContext,
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-1"
        );
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
