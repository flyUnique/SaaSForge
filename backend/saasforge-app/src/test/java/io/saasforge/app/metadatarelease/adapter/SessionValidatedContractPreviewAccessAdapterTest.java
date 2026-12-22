package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionValidatedContractPreviewAccessAdapterTest {
    private final IamAuthenticationService iam=mock(IamAuthenticationService.class);
    private final AppContextResolver apps=mock(AppContextResolver.class);
    private final RefreshSessionService sessions=mock(RefreshSessionService.class);
    private final LiveReleaseAuthorizationPort authorization=mock(LiveReleaseAuthorizationPort.class);
    private final SessionValidatedContractPreviewAccessAdapter adapter=new SessionValidatedContractPreviewAccessAdapter(iam,apps,sessions,authorization);
    private final SecurityContext current=new SecurityContext(new TenantContext(7L,"operation","INTERNAL","Operation",0),new AppContext(11L,"app-a","App A",0),
            new SecurityActor(PrincipalType.SYS_USER,32L,"Current requester","INTERNAL"),Set.of(),Set.of("contract:template:manage",MetadataApplicationPermissions.REVERT),List.of(),"trace").withSessionId(902L);
    private final Instant now=Instant.parse("2026-10-08T00:00:00Z");
    private final ContractInstallationPreviewRepository.Request request=new ContractInstallationPreviewRepository.Request(901L,11L,801L,7L,32L,902L,
            ContractInstallationPreviewRepository.Purpose.RESTORE_PUBLISHED,701L,601L,"a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),now,now.plusSeconds(600),501L);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void rechecksSourcePolicyDuringPreviewRecoveryAndPreservesNative(boolean external) {
        var origin = external ? io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 6001L, 1L)
                : io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication();
        var session = RefreshSession.create(current, RefreshClientType.ADMIN_WEB, "web", now, now.plusSeconds(3600), now.plusSeconds(7200), origin).withId(902L);
        when(sessions.requireActiveSession(902L)).thenReturn(session); when(apps.requireAppContext(11L)).thenReturn(current.appContext());
        when(iam.createSecurityContext(32L, 7L, current.appContext())).thenReturn(current);
        var authority = io.saasforge.app.auth.support.RemovedSsoPolicyTestAuthority.authority();
        org.mockito.Mockito.doAnswer(invocation -> { authority.requireCurrent(session.principal(), invocation.getArgument(1)); return null; })
                .when(sessions).requireCurrentAuthority(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        if (external) assertThatThrownBy(() -> adapter.resolve(request)).isInstanceOf(RuntimeException.class);
        else assertThat(adapter.resolve(request)).isEqualTo(current);
    }

    @Test void restoresTheCurrentPersistedRequestAndChecksItsRevertIntent() {
        var session=RefreshSession.create(current,RefreshClientType.ADMIN_WEB,"native",now,now.plusSeconds(3600),now.plusSeconds(7200), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()).withId(902L);
        when(sessions.requireActiveSession(902L)).thenReturn(session);when(apps.requireAppContext(11L)).thenReturn(current.appContext());
        when(iam.createSecurityContext(32L,7L,current.appContext())).thenReturn(current);
        var resolved=adapter.resolve(request);assertThat(resolved).isEqualTo(current);adapter.requireCurrent(resolved,request.purpose());
        verify(authorization).requireAllCurrent(argThat(access -> access.securityContext()==resolved && access.operationTenantId().equals(7L)
                && access.actor().id().equals(32L) && access.securityContext().sessionId().equals(902L)),eq(Set.of("contract:template:manage",MetadataApplicationPermissions.REVERT)));
    }
    @Test void aRealSessionForAnotherOperationTenantCannotAuthorizeThisRequest() {
        var wrong=new SecurityContext(new TenantContext(8L,"other","INTERNAL","Other",0),current.appContext(),current.actor(),Set.of(),current.permissionCodes(),List.of(),"trace").withSessionId(902L);
        when(sessions.requireActiveSession(902L)).thenReturn(RefreshSession.create(wrong,RefreshClientType.ADMIN_WEB,"native",now,now.plusSeconds(3600),now.plusSeconds(7200), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()).withId(902L));
        assertThatThrownBy(()->adapter.resolve(request)).hasMessage("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
        org.mockito.Mockito.verifyNoInteractions(iam,apps,authorization);
    }
}
