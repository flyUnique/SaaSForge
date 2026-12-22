package io.saasforge.app.auth.application;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
class SysUserLoginIssuanceServiceTest {
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final AuthTokenService tokens = mock(AuthTokenService.class);
    private final TenantSelectionTokenService selections = mock(TenantSelectionTokenService.class);
    private final RefreshSessionService sessions = mock(RefreshSessionService.class);
    private final AppClientContext client = new AppClientContext(new AppContext(1L, "platform", "Platform", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);
    private final SessionAuthenticationOrigin origin = SessionAuthenticationOrigin.externalIdentity("employees", 31L, 1L);
    @Test void doesNotCreateSessionWhenCredentialExpiresWhileAuthorityIsChecked() {
        var clock = new MutableClock();
        when(authentication.availableTenants(21L, 1L)).thenReturn(List.of(new TenantContext(1L, "admin", "ADMIN", "Admin", 0L)));
        doAnswer(call -> { clock.now.set(clock.instant().plusSeconds(2)); return null; }).when(sessions).requireAuthorityForCreation(any(), any());
        var issuer = new SysUserLoginIssuanceService(authentication, tokens, selections, sessions, clock);
        var expiry = clock.instant().plusSeconds(1);
        assertThatThrownBy(() -> issuer.complete(21L, client, origin, expiry)).isInstanceOf(AuthTokenException.class);
        verify(sessions, never()).create(any());
    }
    @Test void doesNotCreateSessionWithoutManualTenantGrant() {
        when(authentication.availableTenants(21L, 1L)).thenReturn(List.of());
        var clock = new MutableClock(); var issuer = new SysUserLoginIssuanceService(authentication, tokens, selections, sessions, clock);
        assertThatThrownBy(() -> issuer.complete(21L, client, origin, clock.instant().plusSeconds(60)))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        verify(sessions, never()).create(any());
    }
    @Test void rechecksMembershipAfterSelectionTokenWasIssued() {
        var clock = new MutableClock(); var issuer = new SysUserLoginIssuanceService(authentication, tokens, selections, sessions, clock);
        when(authentication.createSecurityContext(21L, 1L, client.appContext())).thenThrow(new io.saasforge.iam.application.IamTenantAccessDeniedException());
        var claims = new TenantSelectionClaims(21L, 1L, "platform", "platform-admin-web", Set.of(1L, 2L), origin, clock.instant().plusSeconds(60));
        assertThatThrownBy(() -> issuer.select(claims, client, 1L)).isInstanceOf(RuntimeException.class);
        verify(sessions, never()).create(any());
        verify(sessions).requireAuthorityForCreation(any(), any());
    }
    private static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-14T00:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now.get(); }
    }
}
