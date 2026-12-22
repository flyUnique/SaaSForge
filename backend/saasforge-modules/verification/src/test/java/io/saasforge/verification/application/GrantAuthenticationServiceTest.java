package io.saasforge.verification.application;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.verification.adapter.memory.InMemoryVerificationRepository;
import io.saasforge.verification.domain.VerificationGrant;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GrantAuthenticationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");

    @Test
    void authenticatesActiveGrantIntoSecurityContext() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(VerificationGrant.active(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "hash:grant-code-1",
                Set.of("verification:sms:create"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        ));
        DefaultGrantAuthenticationService service = service(repository);

        SecurityContext context = service.tryAuthenticate("grant-code-1").orElseThrow();

        assertThat(context.actor().actorType()).isEqualTo(PrincipalType.GRANT);
        assertThat(context.actor().actorId()).isEqualTo(1001L);
        assertThat(context.tenantId()).isEqualTo(1L);
        assertThat(context.appId()).isEqualTo(1L);
        assertThat(context.appCode()).isEqualTo("app-1");
        assertThat(context.permissionCodes()).contains("verification:sms:create");
        assertThat(context.permissionCodes())
                .contains(GrantAuthenticationService.purposeScope(SERVICE_REQUEST));
    }

    @Test
    void rejectsExpiredGrant() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(VerificationGrant.active(
                1002L,
                1L,
                1L,
                SERVICE_REQUEST,
                "hash:expired",
                Set.of("verification:sms:create"),
                NOW.minusSeconds(1),
                "SYS_USER",
                "2001",
                NOW.minusSeconds(600)
        ));
        DefaultGrantAuthenticationService service = service(repository);

        assertThat(service.tryAuthenticate("expired")).isEmpty();
        assertThat(service.tryAuthenticate("unknown")).isEmpty();
        assertThat(service.tryAuthenticate(null)).isEmpty();
        assertThatThrownBy(() -> service.authenticate("expired"))
                .isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification grant is invalid");
    }

    @Test
    void authenticatesEachActiveGrantTypeWithOnlyGrantAndPurposeScopes() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(VerificationGrant.entry(
                1001L, 1L, 1L, SERVICE_REQUEST, "hash:entry",
                Set.of("verification:grant:derive"), NOW.plusSeconds(600), "SYS_USER", "2001", NOW
        ));
        repository.saveGrant(VerificationGrant.session(
                1002L, 1L, 1L, 1001L, SERVICE_REQUEST, "hash:session",
                Set.of("verification:sms:create"), NOW.plusSeconds(600), "GRANT", "1001", NOW
        ));
        repository.saveGrant(VerificationGrant.direct(
                1003L, 1L, 1L, ORDER_SUBMIT, "hash:direct",
                Set.of("verification:sms:verify"), NOW.plusSeconds(600), "SYS_USER", "2001", NOW
        ));
        DefaultGrantAuthenticationService service = service(repository);

        assertAuthenticatedGrant(service, "entry",
                Set.of("verification:grant:derive", GrantAuthenticationService.purposeScope(SERVICE_REQUEST)));
        assertAuthenticatedGrant(service, "session",
                Set.of("verification:sms:create", GrantAuthenticationService.purposeScope(SERVICE_REQUEST)));
        assertAuthenticatedGrant(service, "direct",
                Set.of("verification:sms:verify", GrantAuthenticationService.purposeScope(ORDER_SUBMIT)));
    }

    @Test
    void authenticatesGrantWithResolvedSourceAppContext() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(VerificationGrant.active(
                1001L,
                1L,
                42L,
                SERVICE_REQUEST,
                "hash:grant-code-1",
                Set.of("verification:sms:create"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        ));
        DefaultGrantAuthenticationService service = new DefaultGrantAuthenticationService(
                repository,
                value -> "hash:" + value,
                appId -> new AppContext(appId, "app-b", "Secondary App", 7L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        SecurityContext context = service.tryAuthenticate("grant-code-1").orElseThrow();

        assertThat(context.appId()).isEqualTo(42L);
        assertThat(context.appCode()).isEqualTo("app-b");
        assertThat(context.appContext().appName()).isEqualTo("Secondary App");
        assertThat(context.appContext().appVersion()).isEqualTo(7L);
    }

    @Test
    void doesNotSupportGrantWhenSourceAppCannotBeResolved() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(VerificationGrant.active(
                1001L,
                1L,
                42L,
                SERVICE_REQUEST,
                "hash:grant-code-1",
                Set.of("verification:sms:create"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        ));
        DefaultGrantAuthenticationService service = new DefaultGrantAuthenticationService(
                repository,
                value -> "hash:" + value,
                appId -> {
                    throw new IllegalArgumentException("App is unavailable: " + appId);
                },
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThat(service.supports("grant-code-1")).isFalse();
        assertThat(service.tryAuthenticate("grant-code-1")).isEmpty();
        assertThatThrownBy(() -> service.authenticate("grant-code-1"))
                .isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification grant is invalid");
    }

    private static void assertAuthenticatedGrant(
            DefaultGrantAuthenticationService service,
            String token,
            Set<String> expectedPermissions
    ) {
        SecurityContext context = service.authenticate(token);

        assertThat(context.actor().actorType()).isEqualTo(PrincipalType.GRANT);
        assertThat(context.permissionCodes()).containsExactlyInAnyOrderElementsOf(expectedPermissions);
    }

    private static DefaultGrantAuthenticationService service(InMemoryVerificationRepository repository) {
        return new DefaultGrantAuthenticationService(
                repository,
                value -> "hash:" + value,
                appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }
}
