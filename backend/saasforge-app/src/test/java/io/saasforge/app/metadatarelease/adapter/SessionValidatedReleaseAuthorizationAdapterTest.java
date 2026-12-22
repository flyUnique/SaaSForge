package io.saasforge.app.metadatarelease.adapter;


import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionValidatedReleaseAuthorizationAdapterTest {
    private final IamAuthenticationService iam = mock(IamAuthenticationService.class);
    private final AppContextResolver apps = mock(AppContextResolver.class);
    private final RefreshSessionService sessions = mock(RefreshSessionService.class);
    private final IamAccessRepository permissions = mock(IamAccessRepository.class);
    private final SessionValidatedReleaseAuthorizationAdapter adapter = new SessionValidatedReleaseAuthorizationAdapter(iam, apps, sessions, permissions);
    private final SecurityContext original = context(7L, Set.of(MetadataApplicationPermissions.APPLY, "document:template:manage"));
    private final ReleaseAccess access = new ReleaseAccess(11L, "app-a", 7L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), original);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void rechecksRemovedSourcePolicyAtReleaseFenceAndPreservesNative(boolean external) {
        var now = Instant.now();
        var origin = external ? io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 6001L, 1L)
                : io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication();
        var session = RefreshSession.create(original, RefreshClientType.ADMIN_WEB, "web", now, now.plusSeconds(3600), now.plusSeconds(7200), origin).withId(901L);
        when(sessions.requireActiveSession(901L)).thenReturn(session); when(apps.requireAppContext(11L)).thenReturn(original.appContext());
        when(iam.createSecurityContext(31L, 7L, original.appContext())).thenReturn(original);
        var active = permission();
        when(permissions.findPermissionByCode(7L, 11L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.of(active));
        var authority = io.saasforge.app.auth.support.RemovedSsoPolicyTestAuthority.authority();
        org.mockito.Mockito.doAnswer(invocation -> { authority.requireCurrent(session.principal(), invocation.getArgument(1)); return null; })
                .when(sessions).requireCurrentAuthority(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        if (external) assertThatThrownBy(() -> adapter.requireCurrent(access, MetadataApplicationPermissions.APPLY)).isInstanceOf(RuntimeException.class);
        else adapter.requireCurrent(access, MetadataApplicationPermissions.APPLY);
    }

    @Test void retainsOriginalAppOperationTenantSessionAndChecksFreshControlPermissionAfterProbe() {
        when(sessions.requireActiveSession(901L)).thenReturn(session(original));
        when(apps.requireAppContext(11L)).thenReturn(original.appContext());
        when(iam.createSecurityContext(31L, 7L, original.appContext())).thenReturn(original);
        var activePermission = permission();
        when(permissions.findPermissionByCode(7L, 11L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.of(activePermission));
        var guarded = adapter.admit(access, MetadataApplicationPermissions.APPLY);
        var completed = new AtomicInteger();
        assertThatThrownBy(() -> guarded.requireExecutionFence().probe(() -> {
            completed.incrementAndGet();
            when(iam.createSecurityContext(31L, 7L, original.appContext()))
                    .thenReturn(context(7L, Set.of("document:template:manage")));
        })).hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
        assertThat(completed).hasValue(1);
        assertThat(guarded.securityContext()).isSameAs(original);
        assertThat(guarded.operationTenantId()).isEqualTo(7L);
    }
    @Test void superAdministratorCannotPublishAfterTheCurrentControlPermissionIsRemoved() {
        var administrator = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(),
                Set.of("SUPER_ADMIN"), Set.of("*"), List.of(), "administrator-fence").withSessionId(901L);
        var administratorAccess = new ReleaseAccess(11L, "app-a", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), administrator);
        when(sessions.requireActiveSession(901L)).thenReturn(session(administrator));
        when(apps.requireAppContext(11L)).thenReturn(administrator.appContext());
        when(iam.createSecurityContext(31L, 7L, administrator.appContext())).thenReturn(administrator);
        assertThatThrownBy(() -> adapter.requireCurrent(administratorAccess, MetadataApplicationPermissions.APPLY))
                .hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
    }
    @Test void superAdministratorWithAnActiveDefinitionIsFencedWhenThatDefinitionIsRemovedDuringProbe() {
        var administrator = new SecurityContext(original.tenantContext(), original.appContext(), original.actor(),
                Set.of("SUPER_ADMIN"), Set.of("*"), List.of(), "administrator-fence").withSessionId(901L);
        var administratorAccess = new ReleaseAccess(11L, "app-a", 7L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null), administrator);
        when(sessions.requireActiveSession(901L)).thenReturn(session(administrator));
        when(apps.requireAppContext(11L)).thenReturn(administrator.appContext());
        when(iam.createSecurityContext(31L, 7L, administrator.appContext())).thenReturn(administrator);
        var activePermission = permission();
        when(permissions.findPermissionByCode(7L, 11L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.of(activePermission));
        var guarded = adapter.admit(administratorAccess, MetadataApplicationPermissions.APPLY);
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> guarded.requireExecutionFence().probe(() -> {
            calls.incrementAndGet();
            when(permissions.findPermissionByCode(7L, 11L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.empty());
        })).hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
        assertThat(calls).hasValue(1);
    }
    @Test void activePermissionFromAnotherAppCannotAuthorizeTheOriginalControlContext() {
        when(sessions.requireActiveSession(901L)).thenReturn(session(original));
        when(apps.requireAppContext(11L)).thenReturn(original.appContext());
        when(iam.createSecurityContext(31L, 7L, original.appContext())).thenReturn(original);
        var other = permission();
        when(other.metadataScope()).thenReturn(MetadataScope.APP);
        when(other.appId()).thenReturn(12L);
        when(permissions.findPermissionByCode(7L, 11L, MetadataApplicationPermissions.APPLY)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> adapter.requireCurrent(access, MetadataApplicationPermissions.APPLY))
                .hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
    }
    @Test void sessionTenantSwitchCannotBeReplacedByFreshAuthenticationInAnotherOwnerTenant() {
        when(sessions.requireActiveSession(901L)).thenReturn(session(context(8L, original.permissionCodes())));
        assertThatThrownBy(() -> adapter.requireCurrent(access, MetadataApplicationPermissions.APPLY))
                .hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
        verify(sessions).requireActiveSession(901L);
        org.mockito.Mockito.verifyNoInteractions(iam, apps);
    }
    @Test void revokedActualSessionFailsBeforeAnyFreshAuthentication() {
        when(sessions.requireActiveSession(901L)).thenThrow(new IllegalStateException("ACTUAL_SESSION_REVOKED"));
        assertThatThrownBy(() -> adapter.requireCurrent(access, MetadataApplicationPermissions.APPLY)).hasMessage("ACTUAL_SESSION_REVOKED");
        org.mockito.Mockito.verifyNoInteractions(iam, apps);
    }
    private static IamPermission permission() {
        var permission = mock(IamPermission.class);
        when(permission.permissionCode()).thenReturn(MetadataApplicationPermissions.APPLY);
        when(permission.status()).thenReturn(IamPermissionStatus.ACTIVE);
        when(permission.metadataScope()).thenReturn(MetadataScope.GLOBAL);
        when(permission.appId()).thenReturn(null);
        when(permission.tenantId()).thenReturn(null);
        return permission;
    }
    private static RefreshSession session(SecurityContext value) {
        var now = Instant.parse("2026-10-08T00:00:00Z");
        return RefreshSession.create(value, RefreshClientType.ADMIN_WEB, "native-fence-client", now, now.plusSeconds(3600), now.plusSeconds(7200), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()).withId(901L);
    }
    private static SecurityContext context(Long tenant, Set<String> permissions) {
        return new SecurityContext(new TenantContext(tenant, "operation", "INTERNAL", "Operation", 0), new AppContext(11L, "app-a", "App A", 0),
                new SecurityActor(PrincipalType.SYS_USER, 31L, "Operator", "INTERNAL"), Set.of(), permissions, List.of(), "trace").withSessionId(901L);
    }
}
