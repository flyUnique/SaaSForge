package io.saasforge.verification.application;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.adapter.memory.InMemoryVerificationRepository;
import io.saasforge.verification.application.command.CreateGrantCommand;
import io.saasforge.verification.application.command.DeriveGrantCommand;
import io.saasforge.verification.application.result.DerivedGrantResult;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationGrantStatus;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GrantApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");
    private static final Set<String> SESSION_SCOPES = Set.of(
            "verification:sms:create",
            "verification:sms:verify",
            "service:reference:lookup",
            "service:request:submit"
    );

    @Test
    void createsShortLivedGrantAndStoresOnlyHash() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        GrantApplicationService service = new GrantApplicationService(
                repository,
                channelPolicyRegistry(),
                () -> 1001L,
                () -> "grant-code-1",
                value -> "hash:" + value,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        var result = service.createGrant(new CreateGrantCommand(
                adminContext(),
                SERVICE_REQUEST,
                Set.of("verification:sms:create", "verification:sms:verify", "service:request:submit"),
                Duration.ofMinutes(30)
        ));

        assertThat(result.grantId()).isEqualTo(1001L);
        assertThat(result.grantCode()).isEqualTo("grant-code-1");
        assertThat(result.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(repository.findGrantByCodeHash("hash:grant-code-1")).hasValueSatisfying(grant -> {
            assertThat(grant.scopes()).contains("verification:sms:create", "verification:sms:verify");
            assertThat(grant.issuedByType()).isEqualTo("SYS_USER");
            assertThat(grant.grantCodeHash()).isEqualTo("hash:grant-code-1");
        });
    }

    @Test
    void rejectsNonSysUserIssuer() {
        GrantApplicationService service = new GrantApplicationService(
                new InMemoryVerificationRepository(),
                channelPolicyRegistry(),
                () -> 1001L,
                () -> "grant-code-1",
                value -> "hash:" + value,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.createGrant(new CreateGrantCommand(
                grantContext(),
                SERVICE_REQUEST,
                Set.of("verification:sms:create"),
                Duration.ofMinutes(30)
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification operation is forbidden");
    }

    @Test
    void rejectsGrantCreationForUnregisteredPurposePolicy() {
        GrantApplicationService service = new GrantApplicationService(
                new InMemoryVerificationRepository(),
                channelPolicyRegistry(),
                () -> 1001L,
                () -> "grant-code-1",
                value -> "hash:" + value,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.createGrant(new CreateGrantCommand(
                adminContext(),
                VerificationPurpose.of("UNREGISTERED_PURPOSE"),
                Set.of("verification:grant:derive"),
                Duration.ofMinutes(30)
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification purpose policy is not registered");
    }

    @Test
    void revokesActiveGrant() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        AtomicLong ids = new AtomicLong(1001L);
        GrantApplicationService service = new GrantApplicationService(
                repository,
                channelPolicyRegistry(),
                ids::getAndIncrement,
                () -> "grant-code-1",
                value -> "hash:" + value,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        var created = service.createGrant(new CreateGrantCommand(
                adminContext(),
                SERVICE_REQUEST,
                Set.of("verification:sms:create"),
                Duration.ofMinutes(30)
        ));

        service.revokeGrant(adminContext(), created.grantId());

        assertThat(repository.findGrantById(1L, created.grantId())).hasValueSatisfying(grant -> {
            assertThat(grant.status()).isEqualTo(VerificationGrantStatus.REVOKED);
            assertThat(grant.revokedAt()).isEqualTo(NOW);
        });
    }

    @Test
    void derivesSessionGrantFromActiveEntryGrant() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        GrantApplicationService service = service(repository, List.of("session-code-1"));
        VerificationGrant entry = VerificationGrant.entry(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "hash:entry-code-1",
                Set.of("verification:grant:derive"),
                Instant.parse("2026-07-28T11:00:00Z"),
                "SYS_USER",
                "2001",
                Instant.parse("2026-07-28T10:00:00Z")
        );
        repository.saveGrant(entry);

        DerivedGrantResult result = service.deriveSessionGrant(new DeriveGrantCommand(
                entryContext(entry),
                SERVICE_REQUEST
        ));

        assertThat(result.grantCode()).isEqualTo("session-code-1");
        VerificationGrant saved = repository.findGrantById(1L, result.grantId()).orElseThrow();
        assertThat(saved.grantType()).isEqualTo(VerificationGrantType.SESSION);
        assertThat(saved.parentGrantId()).isEqualTo(1001L);
        assertThat(saved.scopes()).containsExactlyInAnyOrder(
                "verification:sms:create",
                "verification:sms:verify",
                "service:reference:lookup",
                "service:request:submit"
        );
    }

    @Test
    void marksCurrentActiveSessionGrantUsed() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        GrantApplicationService service = service(repository, List.of());
        VerificationGrant session = VerificationGrant.session(
                1001L,
                1L,
                1L,
                9001L,
                SERVICE_REQUEST,
                "hash:session-code-1",
                SESSION_SCOPES,
                Instant.parse("2026-07-28T11:00:00Z"),
                "GRANT",
                "9001",
                Instant.parse("2026-07-28T10:00:00Z")
        );
        repository.saveGrant(session);

        service.markCurrentGrantUsed(entryContext(session));

        assertThat(repository.findGrantById(1L, session.id())).hasValueSatisfying(grant -> {
            assertThat(grant.status()).isEqualTo(VerificationGrantStatus.USED);
            assertThat(grant.usedAt()).isEqualTo(Instant.parse("2026-07-28T10:00:00Z"));
        });
    }

    @Test
    void rejectsSessionDerivationFromDirectGrant() {
        VerificationGrant direct = VerificationGrant.direct(
                1001L,
                1L,
                1L,
                ORDER_SUBMIT,
                "hash:direct-code-1",
                Set.of("verification:sms:create"),
                Instant.parse("2026-07-28T11:00:00Z"),
                "SYS_USER",
                "2001",
                Instant.parse("2026-07-28T10:00:00Z")
        );
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveGrant(direct);
        GrantApplicationService service = service(repository, List.of("session-code-1"));

        assertThatThrownBy(() -> service.deriveSessionGrant(new DeriveGrantCommand(
                entryContext(direct),
                ORDER_SUBMIT
        ))).isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification grant is forbidden");
    }

    private static GrantApplicationService service(InMemoryVerificationRepository repository, List<String> grantCodes) {
        AtomicLong ids = new AtomicLong(2001L);
        var codeIterator = grantCodes.iterator();
        return new GrantApplicationService(
                repository,
                channelPolicyRegistry(),
                ids::getAndIncrement,
                codeIterator::next,
                value -> "hash:" + value,
                Clock.fixed(Instant.parse("2026-07-28T10:00:00Z"), ZoneOffset.UTC)
        );
    }

    private static VerificationPurposePolicyRegistry channelPolicyRegistry() {
        return new RegisteredVerificationPurposePolicyRegistry(List.of(new VerificationPurposePolicy() {
            @Override
            public Long sourceAppId() {
                return 1L;
            }

            @Override
            public VerificationPurpose purpose() {
                return SERVICE_REQUEST;
            }

            @Override
            public VerificationGrantType initialGrantType() {
                return VerificationGrantType.ENTRY;
            }

            @Override
            public Set<String> sessionGrantScopes() {
                return SESSION_SCOPES;
            }

            @Override
            public Duration sessionGrantTtl() {
                return Duration.ofMinutes(15);
            }

            @Override
            public Set<String> currentGrantUseScopes() {
                return Set.of("service:request:submit");
            }
        }));
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 2001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(new SecurityDataScope("test", io.saasforge.security.DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext grantContext() {
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1001L, "Grant", null),
                Set.of(),
                Set.of("verification:sms:create"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER
        );
    }

    private static SecurityContext entryContext(VerificationGrant grant) {
        return new SecurityContext(
                new TenantContext(grant.tenantId(), "grant", "GRANT", "Grant", 0L),
                new AppContext(grant.sourceAppId(), "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, grant.id(), "Grant", null),
                Set.of(),
                grant.scopes(),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER
        );
    }
}
