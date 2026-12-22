package io.saasforge.app.agent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

class SysUserBearerAgentCurrentSecurityContextResolverTest {

    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 10L;
    private static final Long USER_ID = 7L;
    private static final Long SESSION_ID = 9_001L;
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");

    private final org.mybatis.spring.SqlSessionTemplate sqlSessions =
            mock(org.mybatis.spring.SqlSessionTemplate.class);
    private final RefreshSessionService refreshSessionService = mock(RefreshSessionService.class);
    private final IamAppRepository appRepository = mock(IamAppRepository.class);
    private final IamAuthenticationService iamAuthenticationService =
            mock(IamAuthenticationService.class);
    private final SysUserBearerAgentCurrentSecurityContextResolver resolver =
            new SysUserBearerAgentCurrentSecurityContextResolver(
                    refreshSessionService, appRepository, iamAuthenticationService, sqlSessions);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void rechecksRemovedSourcePolicyDuringAgentRecoveryAndPreservesNative(boolean external) {
        var app = new AppContext(APP_ID, "app-b", "Secondary App", 0L);
        var context = currentContext(app);
        var origin = external ? io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 6001L, 1L)
                : io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication();
        var session = RefreshSession.create(context, RefreshClientType.ADMIN_WEB, "web", NOW, NOW.plusSeconds(3600), NOW.plusSeconds(7200), origin).withId(SESSION_ID);
        when(refreshSessionService.requireActiveSession(SESSION_ID)).thenReturn(session);
        when(appRepository.findByIds(List.of(APP_ID))).thenReturn(List.of(new IamApp(APP_ID, "app-b", "Secondary App", "ACTIVE")));
        when(iamAuthenticationService.createSecurityContext(USER_ID, TENANT_ID, app)).thenReturn(context);
        var authority = io.saasforge.app.auth.support.RemovedSsoPolicyTestAuthority.authority();
        org.mockito.Mockito.doAnswer(invocation -> { authority.requireCurrent(session.principal(), invocation.getArgument(1)); return null; })
                .when(refreshSessionService).requireCurrentAuthority(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        if (external) assertThatThrownBy(() -> resolver.resolve(snapshot())).isInstanceOf(AgentIdentityUnavailableException.class);
        else assertThat(resolver.resolve(snapshot()).sessionId()).isEqualTo(SESSION_ID);
    }

    @Test
    void resolverReloadsCurrentPermissionsAndCurrentAppMetadataWithoutRestoringOldDigest() {
        when(refreshSessionService.requireActiveSession(SESSION_ID))
                .thenReturn(activeSession(APP_ID, TENANT_ID, USER_ID));
        when(appRepository.findByIds(List.of(APP_ID)))
                .thenReturn(
                        List.of(
                                new IamApp(
                                        APP_ID,
                                        "app-b-renamed",
                                        "Secondary App Renamed",
                                        "ACTIVE")));
        AppContext currentApp =
                new AppContext(APP_ID, "app-b-renamed", "Secondary App Renamed", 0L);
        when(iamAuthenticationService.createSecurityContext(USER_ID, TENANT_ID, currentApp))
                .thenReturn(currentContext(currentApp));

        SecurityContext resolved = resolver.resolve(snapshot());

        assertThat(resolved.appCode()).isEqualTo("app-b-renamed");
        assertThat(resolved.appContext().appName()).isEqualTo("Secondary App Renamed");
        assertThat(resolved.appContext().appVersion()).isZero();
        assertThat(resolved.permissionCodes()).containsExactly("agent:run:execute");
        assertThat(resolved.permissionCodes()).doesNotContain("agent:capability:todo:create-own");
        assertThat(resolved.sessionId()).isEqualTo(SESSION_ID);
        assertThat(resolved.traceId()).isEqualTo("agent-run-trace");
        assertThat(resolved.authMethod()).isEqualTo(AuthenticationMethod.BEARER);
        var identityReads = org.mockito.Mockito.inOrder(sqlSessions, refreshSessionService);
        identityReads.verify(sqlSessions).clearCache();
        identityReads.verify(refreshSessionService).requireActiveSession(SESSION_ID);
    }

    @Test
    void
            identityCacheFailurePreservesInfrastructureCauseInsteadOfReportingAuthoritativeRevocation() {
        var unavailable =
                new org.springframework.dao.DataAccessResourceFailureException(
                        "identity store unavailable");
        org.mockito.Mockito.doThrow(unavailable).when(sqlSessions).clearCache();
        assertThatThrownBy(() -> resolver.resolve(snapshot()))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasCause(unavailable);
        verifyNoInteractions(refreshSessionService, appRepository, iamAuthenticationService);
    }

    @Test
    void rejectsApiKeySnapshotBeforeCallingAuthoritativeStores() {
        AgentRunIdentitySnapshot snapshot =
                new AgentRunIdentitySnapshot(
                        APP_ID,
                        "app-b",
                        "Secondary App",
                        4L,
                        TENANT_ID,
                        PrincipalType.SYS_USER,
                        USER_ID,
                        AuthenticationMethod.API_KEY,
                        SESSION_ID,
                        "agent-run-trace",
                        HASH,
                        HASH,
                        HASH,
                        HASH);

        assertThatThrownBy(() -> resolver.resolve(snapshot))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable");
        verifyNoInteractions(refreshSessionService, appRepository, iamAuthenticationService);
    }

    @Test
    void rejectsCustomerSnapshotBeforeCallingAuthoritativeStores() {
        AgentRunIdentitySnapshot snapshot =
                new AgentRunIdentitySnapshot(
                        APP_ID,
                        "app-b",
                        "Secondary App",
                        4L,
                        TENANT_ID,
                        PrincipalType.CUSTOMER,
                        USER_ID,
                        AuthenticationMethod.BEARER,
                        SESSION_ID,
                        "agent-run-trace",
                        HASH,
                        HASH,
                        HASH,
                        HASH);

        assertThatThrownBy(() -> resolver.resolve(snapshot))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable");
        verifyNoInteractions(refreshSessionService, appRepository, iamAuthenticationService);
    }

    @Test
    void rejectsSessionScopeMismatchBeforeReloadingIamContext() {
        when(refreshSessionService.requireActiveSession(SESSION_ID))
                .thenReturn(activeSession(APP_ID + 1, TENANT_ID, USER_ID));

        assertThatThrownBy(() -> resolver.resolve(snapshot()))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable");
        verifyNoInteractions(appRepository, iamAuthenticationService);
    }

    @Test
    void rejectsMissingOrDisabledAppBeforeReloadingIamContext() {
        when(refreshSessionService.requireActiveSession(SESSION_ID))
                .thenReturn(activeSession(APP_ID, TENANT_ID, USER_ID));
        when(appRepository.findByIds(List.of(APP_ID)))
                .thenReturn(List.of(new IamApp(APP_ID, "app-b", "Secondary App", "DISABLED")));

        assertThatThrownBy(() -> resolver.resolve(snapshot()))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable");
        verifyNoInteractions(iamAuthenticationService);
    }

    @Test
    void mapsRevokedSessionToStableIdentityUnavailable() {
        when(refreshSessionService.requireActiveSession(SESSION_ID))
                .thenThrow(
                        new io.saasforge.authsession.application.RefreshSessionException(
                                RefreshSessionFailure.REVOKED, "refresh session revoked"));

        assertThatThrownBy(() -> resolver.resolve(snapshot()))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable")
                .hasMessageNotContaining("revoked")
                .hasMessageNotContaining(USER_ID.toString());
    }

    @Test
    void mapsRemovedMembershipToStableIdentityUnavailable() {
        when(refreshSessionService.requireActiveSession(SESSION_ID))
                .thenReturn(activeSession(APP_ID, TENANT_ID, USER_ID));
        when(appRepository.findByIds(List.of(APP_ID)))
                .thenReturn(List.of(new IamApp(APP_ID, "app-b", "Secondary App", "ACTIVE")));
        when(iamAuthenticationService.createSecurityContext(
                        USER_ID, TENANT_ID, new AppContext(APP_ID, "app-b", "Secondary App", 0L)))
                .thenThrow(new IamTenantAccessDeniedException());

        assertThatThrownBy(() -> resolver.resolve(snapshot()))
                .isInstanceOf(AgentIdentityUnavailableException.class)
                .hasMessage("agent identity is unavailable")
                .hasMessageNotContaining("tenant");
    }

    private static AgentRunIdentitySnapshot snapshot() {
        return new AgentRunIdentitySnapshot(
                APP_ID,
                "app-b",
                "Secondary App",
                4L,
                TENANT_ID,
                PrincipalType.SYS_USER,
                USER_ID,
                AuthenticationMethod.BEARER,
                SESSION_ID,
                "agent-run-trace",
                HASH,
                HASH,
                HASH,
                HASH);
    }

    private static RefreshSession activeSession(Long appId, Long tenantId, Long principalId) {
        return new RefreshSession(
                SESSION_ID,
                tenantId,
                appId,
                PrincipalType.SYS_USER,
                principalId,
                RefreshClientType.ADMIN_WEB,
                "admin-web",
                RefreshSessionStatus.ACTIVE,
                NOW.plusSeconds(3_600),
                NOW.plusSeconds(600),
                NOW,
                NOW,
                null,
                null,
                NOW,
                NOW,
                1L, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication());
    }

    private static SecurityContext currentContext(AppContext appContext) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-10", "INTERNAL", "Tenant 10", 1L),
                appContext,
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, USER_ID, "Admin 7", "INTERNAL"),
                Set.of("agent_runner"),
                Set.of("agent:run:execute"),
                List.of(new SecurityDataScope("agent_run", DataScopeType.SELF, USER_ID.toString())),
                101L,
                Set.of(101L),
                Set.of(201L),
                "iam-current-trace",
                AuthenticationMethod.BEARER);
    }
}
