package io.saasforge.app.verification.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.application.GrantApplicationService;
import io.saasforge.verification.application.GrantAuthenticationService;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.command.CreateEmailChallengeCommand;
import io.saasforge.verification.application.command.CreateSmsChallengeCommand;
import io.saasforge.verification.application.command.DeriveGrantCommand;
import io.saasforge.verification.application.result.DerivedGrantResult;
import io.saasforge.verification.application.result.GrantCreationResult;
import io.saasforge.verification.application.result.SmsChallengeResult;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.application.result.VerifyChallengeResult;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                VerificationGrantController.class,
                VerificationChallengeController.class
        },
        properties = {
                "saasforge.auth.token-secret=verification-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class VerificationWebMvcTest extends AbstractWebMvcSliceTest {

    private static final VerificationPurpose SERVICE_REQUEST = VerificationPurpose.of("SERVICE_REQUEST");

    @MockitoBean
    private GrantApplicationService grantApplicationService;

    @MockitoBean
    private GrantAuthenticationService grantAuthenticationService;

    @MockitoBean
    private VerificationApplicationService verificationApplicationService;

    @Test
    void grantCreationUsesGenericVerificationPermission() throws Exception {
        useActualPermissionCodes();
        SecurityContext base = adminContext();
        SecurityContext operator = new SecurityContext(base.tenantContext(), base.appContext(), base.actor(),
                Set.of(), Set.of("verification:grant:create"),
                List.of(new SecurityDataScope("verification:grant", DataScopeType.ALL, null)), "grant-test");

        mockMvc.perform(post("/api/v1/verification/grants")
                        .header("Authorization", bearer(operator))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"CONTACT_VERIFY\",\"scopes\":[]}"))
                .andExpect(status().isOk());
        verify(grantApplicationService).createGrant(any());
    }

    @Test
    void legacyBusinessPermissionDoesNotAuthorizeGenericGrantCreation() throws Exception {
        useActualPermissionCodes();
        SecurityContext base = adminContext();
        SecurityContext operator = new SecurityContext(base.tenantContext(), base.appContext(), base.actor(),
                Set.of(), Set.of("partner:channel:write"),
                List.of(new SecurityDataScope("partner:channel", DataScopeType.ALL, null)), "legacy-grant-test");

        mockMvc.perform(post("/api/v1/verification/grants")
                        .header("Authorization", bearer(operator))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"CONTACT_VERIFY\",\"scopes\":[]}"))
                .andExpect(status().isForbidden());
    }

    private void useActualPermissionCodes() {
        when(authorizationPort.authorize(any(), any())).thenAnswer(invocation -> {
            SecurityContext context = invocation.getArgument(0);
            AuthorizationRequest request = invocation.getArgument(1);
            return context.permissionCodes().contains(request.permissionCode())
                    ? PermissionDecision.allowed()
                    : PermissionDecision.denied("AUTH_FORBIDDEN", "permission is required");
        });
    }

    @Test
    void grantEndpointRequiresSysUser() throws Exception {
        mockMvc.perform(post("/api/v1/verification/grants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "SERVICE_REQUEST",
                                  "expiresInMinutes": 1440,
                                  "scopes": ["verification:sms:create", "verification:sms:verify"]
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createsGrantUsingCurrentSysUserContext() throws Exception {
        when(grantApplicationService.createGrant(any()))
                .thenReturn(new GrantCreationResult(
                        1001L,
                        "grant-code-1",
                        Instant.parse("2026-07-28T10:00:00Z"),
                        SERVICE_REQUEST,
                        Set.of("verification:sms:create", "verification:sms:verify")
                ));

        mockMvc.perform(post("/api/v1/verification/grants")
                        .header("Authorization", bearer(adminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "SERVICE_REQUEST",
                                  "expiresInMinutes": 1440,
                                  "scopes": ["verification:sms:create", "verification:sms:verify"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantId").value("1001"))
                .andExpect(jsonPath("$.data.grantCode").value("grant-code-1"));

        ArgumentCaptor<io.saasforge.verification.application.command.CreateGrantCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.verification.application.command.CreateGrantCommand.class);
        verify(grantApplicationService).createGrant(captor.capture());
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(captor.getValue().ttl()).isEqualTo(java.time.Duration.ofMinutes(1440));
    }

    @Test
    void derivesSessionGrantWithGrantBearer() throws Exception {
        stubGrantBearer("entry-grant-1", grantContext(Set.of("service:request:submit")));
        when(grantApplicationService.deriveSessionGrant(any()))
                .thenReturn(new DerivedGrantResult(
                        3002L,
                        "session-grant-1",
                        Instant.parse("2026-07-28T10:15:00Z"),
                        SERVICE_REQUEST,
                        Set.of(
                                "verification:sms:create",
                                "verification:sms:verify",
                                "service:reference:lookup",
                                "service:request:submit"
                        )
                ));

        mockMvc.perform(post("/api/v1/verification/grants/derive")
                        .header("Authorization", "Bearer entry-grant-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"SERVICE_REQUEST\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantId").value("3002"))
                .andExpect(jsonPath("$.data.grantCode").value("session-grant-1"));

        ArgumentCaptor<DeriveGrantCommand> captor = ArgumentCaptor.forClass(DeriveGrantCommand.class);
        verify(grantApplicationService).deriveSessionGrant(captor.capture());
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.GRANT);
    }

    @Test
    void smsChallengeEndpointPassesGrantContextAndRequestDimensionsToApplicationService() throws Exception {
        stubGrantBearer("grant-token", grantContext(Set.of("verification:sms:create")));
        when(verificationApplicationService.createSmsChallenge(any()))
                .thenReturn(new SmsChallengeResult(3001L, "157****2637", Instant.parse("2026-07-27T10:05:00Z")));

        mockMvc.perform(post("/api/v1/verifications/sms/challenges")
                        .header("Authorization", "Bearer grant-token")
                        .header("X-Forwarded-For", "203.0.113.8, 10.0.0.12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "SERVICE_REQUEST",
                                  "phoneNumber": "15755362637",
                                  "bizType": "channel_onboarding_application",
                                  "bizId": null,
                                  "deviceId": "h5-device-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.challengeId").value("3001"))
                .andExpect(jsonPath("$.data.recipientMask").value("157****2637"));

        ArgumentCaptor<CreateSmsChallengeCommand> captor = ArgumentCaptor.forClass(CreateSmsChallengeCommand.class);
        verify(verificationApplicationService).createSmsChallenge(captor.capture());
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.GRANT);
        assertThat(captor.getValue().clientIp()).isEqualTo("203.0.113.8");
        assertThat(captor.getValue().deviceId()).isEqualTo("h5-device-1");
    }

    @Test
    void scaffoldRejectsCustomerBearerWithoutBusinessAuthenticationAdapter() throws Exception {
        when(verificationApplicationService.createEmailChallenge(any()))
                .thenReturn(new VerificationChallengeResult(
                        4001L, VerificationChannel.EMAIL, "c***@example.com", Instant.parse("2026-07-30T10:05:00Z")
                ));

        mockMvc.perform(post("/api/v1/verifications/email/challenges")
                        .header("Authorization", "Bearer " + tokenWithoutContextResolver(customerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "CONTACT_VERIFY",
                                  "emailAddress": "customer@example.com",
                                  "bizType": "CUSTOMER_DOCUMENT",
                                  "bizId": "1001",
                                  "deviceId": "device-1"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));
    }

    @Test
    void grantCreatesEmailChallenge() throws Exception {
        stubGrantBearer("grant-email-token", grantContext(Set.of("verification:email:create")));
        when(verificationApplicationService.createEmailChallenge(any()))
                .thenReturn(new VerificationChallengeResult(
                        4003L, VerificationChannel.EMAIL, "g***@example.com", Instant.parse("2026-07-30T10:05:00Z")
                ));

        mockMvc.perform(post("/api/v1/verifications/email/challenges")
                        .header("Authorization", "Bearer grant-email-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "SERVICE_REQUEST",
                                  "emailAddress": "grant@example.com",
                                  "bizType": "SERVICE_REQUEST",
                                  "bizId": "1003",
                                  "deviceId": "grant-device-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.challengeId").value("4003"))
                .andExpect(jsonPath("$.data.channel").value("EMAIL"));

        ArgumentCaptor<CreateEmailChallengeCommand> captor = ArgumentCaptor.forClass(CreateEmailChallengeCommand.class);
        verify(verificationApplicationService).createEmailChallenge(captor.capture());
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.GRANT);
    }

    @Test
    void sysUserCreatesEmailChallenge() throws Exception {
        when(verificationApplicationService.createEmailChallenge(any()))
                .thenReturn(new VerificationChallengeResult(
                        4002L, VerificationChannel.EMAIL, "a***@example.com", Instant.parse("2026-07-30T10:05:00Z")
                ));

        mockMvc.perform(post("/api/v1/verifications/email/challenges")
                        .header("Authorization", bearer(adminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "ACTION_CONFIRM",
                                  "emailAddress": "admin@example.com",
                                  "bizType": "ADMIN_STEP_UP",
                                  "bizId": "change-password",
                                  "deviceId": "browser-1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.challengeId").value("4002"))
                .andExpect(jsonPath("$.data.channel").value("EMAIL"));
    }

    @Test
    void anonymousCannotCreateEmailChallenge() throws Exception {
        mockMvc.perform(post("/api/v1/verifications/email/challenges")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "purpose": "CONTACT_VERIFY",
                                  "emailAddress": "customer@example.com"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyEndpointReturnsVerifiedResult() throws Exception {
        stubGrantBearer("grant-token", grantContext(Set.of("verification:sms:verify")));
        when(verificationApplicationService.verifyChallenge(any()))
                .thenReturn(new VerifyChallengeResult(3001L, true, "157****2637"));

        mockMvc.perform(post("/api/v1/verifications/challenges/3001/verify")
                        .header("Authorization", "Bearer grant-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"123456\",\"purpose\":\"CONTACT_VERIFY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.challengeId").value("3001"))
                .andExpect(jsonPath("$.data.verified").value(true));
    }

    private void stubGrantBearer(String token, SecurityContext context) {
        when(grantAuthenticationService.supports(token)).thenReturn(true);
        when(grantAuthenticationService.tryAuthenticate(token)).thenReturn(java.util.Optional.of(context));
    }

    private static SecurityContext grantContext(Set<String> scopes) {
        Set<String> permissions = new LinkedHashSet<>(scopes);
        permissions.add(GrantAuthenticationService.purposeScope(SERVICE_REQUEST));
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1001L, "Grant", null),
                Set.of(),
                Set.copyOf(permissions),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-grant",
                AuthenticationMethod.BEARER
        );
    }
}
