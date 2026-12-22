package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.RefreshTokenStatus;
import io.saasforge.authsession.port.InMemoryRefreshSessionRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshSessionServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-17T00:00:00Z");
    private static final String ADMIN_WEB_CLIENT_CODE = "platform-admin-web";
    private static final String MINIAPP_CLIENT_CODE = "app-a-miniapp";

    private final InMemoryRefreshSessionRepository repository = new InMemoryRefreshSessionRepository();
    private final AtomicInteger sequence = new AtomicInteger();
    private final RefreshSessionService service = new RefreshSessionService(
            repository,
            () -> "refresh-token-" + sequence.incrementAndGet(),
            token -> "hash:" + token,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new RefreshSessionTtlPolicy(Duration.ofDays(7), Duration.ofDays(30), Duration.ofDays(90)), new io.saasforge.authsession.adapter.security.NativeOnlyExternalSessionAuthority()
    );

    @Test
    void externalRotationAndRevocationPreserveNativeSessionsAndAuthorityGeneration() {
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var authority = new io.saasforge.authsession.port.ExternalSessionAuthority() {
            public void requireForCreation(RefreshSessionPrincipal principal, AppContext app) { requireCurrent(principal, app); }
            public void requireCurrent(RefreshSessionPrincipal principal, AppContext app) {
                if (principal.origin().external() && !active.get()) { throw new RefreshSessionException(RefreshSessionFailure.INVALID, "test:source-inactive"); }
            }
        };
        var externalService = new RefreshSessionService(repository, () -> "external-token-" + sequence.incrementAndGet(),
                token -> "hash:" + token, Clock.fixed(NOW, ZoneOffset.UTC),
                new RefreshSessionTtlPolicy(Duration.ofDays(7), Duration.ofDays(30), Duration.ofDays(90)), authority);
        var origin = io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 31L, 1L);
        var issued = externalService.create(new CreateRefreshSessionCommand(context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, origin));
        var nativeSession = externalService.create(new CreateRefreshSessionCommand(context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE,
                io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        assertThat(repository.session(issued.sessionId()).principal().origin()).isEqualTo(origin);
        var rotated = externalService.rotateSession(issued.sessionId(), sysUserContext(2L, context().actor().actorId()), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE);
        assertThat(repository.session(issued.sessionId()).tenantId()).isEqualTo(2L);
        assertThat(repository.session(issued.sessionId()).origin()).isEqualTo(origin);
        active.set(false);
        assertThatThrownBy(() -> externalService.refresh(new RefreshAccessTokenCommand(rotated.refreshToken(), RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE, principal -> sysUserContext(2L, principal.principalId())))).isInstanceOf(RefreshSessionException.class);
        assertThat(externalService.refresh(new RefreshAccessTokenCommand(nativeSession.refreshToken(), RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE, principal -> context())).sessionId()).isEqualTo(nativeSession.sessionId());
        assertThat(externalService.revokeExternalIdentityGlobally("employees", 31L, 2L, "event:test:source-unbound")).isEqualTo(1);
        assertThat(repository.session(issued.sessionId()).status()).isEqualTo(RefreshSessionStatus.REVOKED);
        assertThat(repository.session(nativeSession.sessionId()).status()).isEqualTo(RefreshSessionStatus.ACTIVE);
    }

    @Test
    void createsSessionWithOneActiveToken() {
        IssuedRefreshSession issued = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, "  " + ADMIN_WEB_CLIENT_CODE + "  ", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        assertThat(issued.sessionId()).isNotNull();
        assertThat(issued.refreshToken()).isEqualTo("refresh-token-1");
        assertThat(issued.refreshTokenExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
        assertThat(repository.session(issued.sessionId()).status()).isEqualTo(RefreshSessionStatus.ACTIVE);
        assertThat(repository.session(issued.sessionId()).clientCode()).isEqualTo(ADMIN_WEB_CLIENT_CODE);
        assertThat(repository.activeToken(issued.sessionId()).status()).isEqualTo(RefreshTokenStatus.ACTIVE);
    }

    @Test
    void refreshRotatesTokenAndExtendsIdleExpiry() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        IssuedRefreshSession second = service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(),
                RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE,
                ignored -> context()
        ));

        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(second.refreshToken()).isEqualTo("refresh-token-2");
        assertThat(repository.tokenByPlaintext(first.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ROTATED);
        assertThat(repository.tokenByPlaintext(second.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ACTIVE);
    }

    @Test
    void rotateSessionRotatesCurrentActiveToken() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        IssuedRefreshSession second = service.rotateSession(
                first.sessionId(), context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE
        );

        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(second.refreshToken()).isEqualTo("refresh-token-2");
        assertThat(repository.session(first.sessionId()).clientCode()).isEqualTo(ADMIN_WEB_CLIENT_CODE);
        assertThat(repository.tokenByPlaintext(first.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ROTATED);
        assertThat(repository.tokenByPlaintext(second.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ACTIVE);
    }

    @Test
    void rotateSessionRebindsSessionToTheTargetTenant() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        IssuedRefreshSession second = service.rotateSession(
                first.sessionId(),
                sysUserContext(2L, 1001L),
                RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE
        );

        assertThat(second.sessionId()).isEqualTo(first.sessionId());
        assertThat(second.context().tenantId()).isEqualTo(2L);
        assertThat(repository.session(first.sessionId()).tenantId()).isEqualTo(2L);
        assertThat(repository.session(first.sessionId()).clientCode()).isEqualTo(ADMIN_WEB_CLIENT_CODE);
        assertThat(repository.tokenByPlaintext(first.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ROTATED);
        assertThat(repository.tokenByPlaintext(second.refreshToken()).status()).isEqualTo(RefreshTokenStatus.ACTIVE);
    }

    @Test
    void refreshRejectsMismatchedClientType() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        assertThatThrownBy(() -> service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(),
                RefreshClientType.MINIAPP,
                ADMIN_WEB_CLIENT_CODE,
                ignored -> context()
        ))).isInstanceOf(RefreshSessionException.class)
                .hasMessageContaining("refresh token client type mismatch");
    }

    @Test
    void refreshRejectsMismatchedClientCode() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        assertThatThrownBy(() -> service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(),
                RefreshClientType.ADMIN_WEB,
                "platform-portal-web",
                ignored -> context()
        ))).isInstanceOf(RefreshSessionException.class)
                .hasMessageContaining("refresh token client code mismatch");
    }

    @Test
    void refreshRejectsContextFromADifferentAppThanThePersistedSession() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        SecurityContext secondaryAppContext = context(
                1L,
                new AppContext(2L, "app-b", "Secondary App", 0L),
                PrincipalType.SYS_USER,
                1001L,
                RefreshClientType.ADMIN_WEB
        );

        assertThatThrownBy(() -> service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(),
                RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE,
                ignored -> secondaryAppContext
        ))).isInstanceOf(RefreshSessionException.class)
                .hasMessageContaining("refresh token app mismatch");
    }

    @Test
    void reusedRotatedTokenRevokesSession() {
        IssuedRefreshSession first = service.create(new CreateRefreshSessionCommand(
                context(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(), RefreshClientType.ADMIN_WEB, ADMIN_WEB_CLIENT_CODE, ignored -> context()
        ));

        assertThatThrownBy(() -> service.refresh(new RefreshAccessTokenCommand(
                first.refreshToken(),
                RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE,
                ignored -> context()
        ))).isInstanceOf(RefreshSessionException.class)
                .hasMessageContaining("refresh token reused");

        assertThat(repository.session(first.sessionId()).status()).isEqualTo(RefreshSessionStatus.REVOKED);
    }

    @Test
    void revokesOnlyMatchingPrincipalClientTypeSessions() {
        IssuedRefreshSession miniapp = service.create(new CreateRefreshSessionCommand(
                customerContext(1L, 5001L),
                RefreshClientType.MINIAPP,
                MINIAPP_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        IssuedRefreshSession admin = service.create(new CreateRefreshSessionCommand(
                sysUserContext(1L, 5001L),
                RefreshClientType.ADMIN_WEB,
                ADMIN_WEB_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));
        IssuedRefreshSession otherCustomer = service.create(new CreateRefreshSessionCommand(
                customerContext(1L, 6001L),
                RefreshClientType.MINIAPP,
                MINIAPP_CLIENT_CODE, io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()
        ));

        int revoked = service.revokeByPrincipal(
                1L,
                PrincipalType.CUSTOMER,
                5001L,
                RefreshClientType.MINIAPP,
                MINIAPP_CLIENT_CODE,
                "CUSTOMER_WECHAT_LOGIN_RESET"
        );

        assertThat(revoked).isEqualTo(1);
        assertThat(repository.session(miniapp.sessionId()).status()).isEqualTo(RefreshSessionStatus.REVOKED);
        assertThat(repository.activeToken(miniapp.sessionId()).status()).isEqualTo(RefreshTokenStatus.REVOKED);
        assertThat(repository.session(admin.sessionId()).status()).isEqualTo(RefreshSessionStatus.ACTIVE);
        assertThat(repository.session(otherCustomer.sessionId()).status()).isEqualTo(RefreshSessionStatus.ACTIVE);
    }

    private static SecurityContext context() {
        return sysUserContext(1L, 1001L);
    }

    private static SecurityContext sysUserContext(Long tenantId, Long principalId) {
        return context(tenantId, PrincipalType.SYS_USER, principalId, RefreshClientType.ADMIN_WEB);
    }

    private static SecurityContext customerContext(Long tenantId, Long principalId) {
        return context(tenantId, PrincipalType.CUSTOMER, principalId, RefreshClientType.MINIAPP);
    }

    private static SecurityContext context(
            Long tenantId,
            PrincipalType principalType,
            Long principalId,
            RefreshClientType clientType
    ) {
        return context(tenantId, new AppContext(1L, "app-one", "App One", 0L), principalType, principalId, clientType);
    }

    private static SecurityContext context(
            Long tenantId,
            AppContext appContext,
            PrincipalType principalType,
            Long principalId,
            RefreshClientType clientType
    ) {
        return new SecurityContext(
                new TenantContext(tenantId, "PLATFORM", "PLATFORM", "Platform", 0L),
                appContext,
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(principalType, principalId, "Actor", principalType == io.saasforge.security.PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of("SUPER_ADMIN"),
                Set.of("iam:user:view"),
                List.of(),
                10L,
                Set.of(10L),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER
        );
    }
}
