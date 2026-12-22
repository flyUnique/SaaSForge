package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetadataInstallRequesterAccessResolverTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final AppContextResolver applications = mock(AppContextResolver.class);
    private final RefreshSessionService sessions = mock(RefreshSessionService.class);
    private final MetadataInstallRequesterAccessResolver resolver =
            new MetadataInstallRequesterAccessResolver(authentication, applications, sessions);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void rechecksSourcePolicyDuringInstallationRecoveryAndPreservesNative(boolean external) {
        var context = context(11L, 7L, 31L);
        var origin = external ? io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 6001L, 1L)
                : io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication();
        var session = RefreshSession.create(context, RefreshClientType.ADMIN_WEB, "web", NOW, NOW.plusSeconds(3600), NOW.plusSeconds(7200), origin).withId(901L);
        when(sessions.requireActiveSession(901L)).thenReturn(session);
        when(applications.requireAppContext(11L)).thenReturn(context.appContext());
        when(authentication.createSecurityContext(31L, 7L, context.appContext())).thenReturn(context);
        var authority = io.saasforge.app.auth.support.RemovedSsoPolicyTestAuthority.authority();
        org.mockito.Mockito.doAnswer(invocation -> { authority.requireCurrent(session.principal(), invocation.getArgument(1)); return null; })
                .when(sessions).requireCurrentAuthority(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        if (external) assertThatThrownBy(() -> resolver.resolve(job(Map.of("requesterSessionId", "901")), 500L)).isInstanceOf(RuntimeException.class);
        else assertThat(resolver.resolve(job(Map.of("requesterSessionId", "901")), 500L).appId()).isEqualTo(11L);
    }

    @Test
    void restoresOnlyTheExactActualSessionWithFreshIamAndKeepsWorkerReferenceSeparate() {
        var context = context(11L, 7L, 31L);
        when(sessions.requireActiveSession(901L)).thenReturn(session(context));
        when(applications.requireAppContext(11L)).thenReturn(context.appContext());
        when(authentication.createSecurityContext(31L, 7L, context.appContext())).thenReturn(context);
        var access = resolver.resolve(job(Map.of("requesterSessionId", "901")), 81L);
        assertThat(access.securityContext().sessionId()).isEqualTo(901L);
        assertThat(access.actor().id()).isEqualTo(31L);
        assertThat(access.actor().executionReference()).isNull();
        verify(authentication).createSecurityContext(31L, 7L, context.appContext());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "01", " 901", "9.01", "9223372036854775808", "session"})
    void rejectsInvalidSessionIdsWithoutSessionLookup(String encoded) {
        assertThatThrownBy(() -> resolver.resolve(job(Map.of("requesterSessionId", encoded)), 81L))
                .hasMessage("METADATA_RELEASE_JOB_SESSION_INVALID");
        verify(sessions, never()).requireActiveSession(901L);
    }

    @Test
    void rejectsMissingAndNumericSessionIdsRatherThanFindingAnotherSession() {
        for (var payload : List.of(Map.<String, Object>of(), Map.<String, Object>of("requesterSessionId", 901L))) {
            assertThatThrownBy(() -> resolver.resolve(job(payload), 81L))
                    .hasMessage("METADATA_RELEASE_JOB_SESSION_INVALID");
        }
    }

    @Test
    void rejectsAnotherAppTenantOrUserBeforeFreshAuthentication() {
        for (var wrong : List.of(context(12L, 7L, 31L), context(11L, 8L, 31L), context(11L, 7L, 32L))) {
            when(sessions.requireActiveSession(901L)).thenReturn(session(wrong));
            assertThatThrownBy(() -> resolver.resolve(job(Map.of("requesterSessionId", "901")), 81L))
                    .hasMessage("METADATA_RELEASE_JOB_SESSION_SCOPE_MISMATCH");
        }
        verify(authentication, never()).createSecurityContext(31L, 7L, context(11L, 7L, 31L).appContext());
    }

    @Test
    void doesNotReplaceARevokedOrExpiredSessionWithAnyActiveSession() {
        when(sessions.requireActiveSession(901L)).thenThrow(new IllegalStateException("SESSION_EXPIRED"));
        assertThatThrownBy(() -> resolver.resolve(job(Map.of("requesterSessionId", "901")), 81L))
                .hasMessage("SESSION_EXPIRED");
    }

    private static RefreshSession session(SecurityContext context) {
        return RefreshSession.create(context, RefreshClientType.ADMIN_WEB, "native-client", NOW,
                NOW.plusSeconds(3600), NOW.plusSeconds(7200), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()).withId(901L);
    }

    private static SecurityContext context(Long app, Long tenant, Long actor) {
        return new SecurityContext(new TenantContext(tenant, "operation", "INTERNAL", "Operation", 0),
                new AppContext(app, "app-a", "App A", 0), new SecurityActor(PrincipalType.SYS_USER, actor, "Operator", "INTERNAL"),
                Set.of(), Set.of("metadata-release:installation:install"), List.of(), "trace");
    }

    private static AsyncJob job(Map<String, Object> session) {
        var payload = new java.util.HashMap<>(session);
        payload.put("planRevision", "1");
        return AsyncJob.create(7L, 11L, 801L, new AsyncJobRequester(PrincipalType.SYS_USER, 31L),
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE, "81", payload,
                3, "install-81", AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), "trace", NOW);
    }
}
