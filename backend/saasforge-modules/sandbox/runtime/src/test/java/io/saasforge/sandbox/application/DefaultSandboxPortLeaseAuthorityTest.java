package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository.SandboxPortLeaseRecord;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.NOW;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.gatewayFixture;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.policy;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.providerContext;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.runningInstance;
import static io.saasforge.sandbox.application.SandboxApplicationTestFixtures.target;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultSandboxPortLeaseAuthorityTest {

    @Test
    void exposeReturnsOpaqueLeaseCapsCapabilityTtlAndStoresOrdinaryTargetMetadata() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        fixture.instances.insert(instance);
        SandboxProviderRequestContext context = providerContext(instance);

        SandboxPortLeaseView lease = fixture.portLeaseAuthority().expose(context, target(), policy());

        assertThat(lease.leaseId()).startsWith("sandbox-port-");
        assertThat(lease.expiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(fixture.portLeases.leases.get(lease.leaseId()).targetPayload())
                .contains("8080");
        var stored = fixture.portLeases.leases.get(lease.leaseId());
        assertThat(stored.targetPayload()).contains(target().instance().value(), lease.leaseId());
        assertThat(fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())).port())
                .isEqualTo(target().port());
    }

    @Test
    void rejectsExposingATargetFromAnotherProviderInstance() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        fixture.instances.insert(instance);
        var wrong = new SandboxProviderPortTarget(new SandboxProviderInstanceReference("another-instance"), 8080, "http");
        assertThatThrownBy(() -> fixture.portLeaseAuthority().expose(providerContext(instance), wrong, policy()))
                .isInstanceOf(SandboxLeaseLostException.class);
        assertThat(fixture.portLeases.leases).isEmpty();
    }

    @Test
    void canonicalizesExpiryToDatabaseMicrosecondPrecisionBeforeAuthenticatingIt() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        fixture.instances.insert(instance);
        var authority = new DefaultSandboxPortLeaseAuthority(fixture.instances, fixture.portLeases, () -> 12345L,
                Duration.ofMinutes(10), Clock.fixed(NOW.plusNanos(123456789), ZoneOffset.UTC),
                io.saasforge.sandbox.adapter.crypto.TestSandboxProtectorFactory.targets());
        var lease = authority.expose(providerContext(instance), target(), policy());
        assertThat(lease.expiresAt().getNano()).isEqualTo(123456000);
        assertThat(authority.resolve(providerContext(instance), new SandboxPortLeaseReference(lease.leaseId())).port()).isEqualTo(8080);
    }

    @Test
    void rejectsTargetCiphertextReplacementAndExpiryExtension() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        fixture.instances.insert(instance);
        var context = providerContext(instance);
        var lease = fixture.portLeaseAuthority().expose(context, target(), policy());
        var row = fixture.portLeases.leases.get(lease.leaseId());
        String forged = Base64.getEncoder().encodeToString((target().instance().value() + "\n9999\nhttp\n" + lease.leaseId())
                .getBytes(StandardCharsets.UTF_8));
        fixture.portLeases.leases.put(lease.leaseId(), copy(row, forged, row.providerCode(), row.providerBindingDigest(), row.expiresAt()));
        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxLeaseLostException.class);
        fixture.portLeases.leases.put(lease.leaseId(), copy(row, row.targetPayload(), row.providerCode(), row.providerBindingDigest(), row.expiresAt().plusSeconds(1)));
        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void rejectsLeaseProviderAndBindingSubstitution() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        fixture.instances.insert(instance);
        var context = providerContext(instance);
        var lease = fixture.portLeaseAuthority().expose(context, target(), policy());
        var row = fixture.portLeases.leases.get(lease.leaseId());
        fixture.portLeases.leases.put(lease.leaseId(), copy(row, row.targetPayload(), "other-provider", row.providerBindingDigest(), row.expiresAt()));
        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxLeaseLostException.class);
        fixture.portLeases.leases.put(lease.leaseId(), copy(row, row.targetPayload(), row.providerCode(), SandboxApplicationTestFixtures.digest('b'), row.expiresAt()));
        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void synchronousRevokeCompletesWithoutAnUnobservableReceipt() {
        var fixture = gatewayFixture();
        var instance = runningInstance();
        fixture.instances.insert(instance);
        var context = providerContext(instance);
        var lease = fixture.portLeaseAuthority().expose(context, target(), policy());
        assertThat(fixture.portLeaseAuthority().revoke(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxProviderOperationResult.Completed.class);
        assertThat(fixture.portLeases.leases.get(lease.leaseId()).revokedAt()).isEqualTo(NOW);
    }

    private static SandboxPortLeaseRecord copy(SandboxPortLeaseRecord row, String ciphertext, String provider,
            String bindingDigest, Instant expiresAt) {
        return new SandboxPortLeaseRecord(row.id(), row.scope(), row.sandboxId(), row.operationId(), provider,
                bindingDigest, row.providerSessionDigest(), row.providerSessionVersion(), row.leaseId(), ciphertext,
                expiresAt, row.revokedAt(), row.createdAt(), row.updatedAt(), row.versionNo());
    }

    @Test
    void sessionRotationRevokesOldPortLeasesBeforeNewSessionCanResolve() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        fixture.instances.insert(instance);
        SandboxProviderRequestContext context = providerContext(instance);
        SandboxPortLeaseView lease = fixture.portLeaseAuthority().expose(context, target(), policy());
        long previousFence = instance.fencingToken();
        long previousSessionVersion = instance.providerSessionVersion();
        String previousSessionDigest = instance.providerSessionDigest().orElseThrow();

        instance.replaceProtectedProviderSession(
                "application/json",
                "rotated-cipher",
                SandboxApplicationTestFixtures.digest('u'),
                instance.fencingToken(),
                NOW.plusSeconds(1)
        );
        assertThat(fixture.instances.updateProviderSessionIfMatches(
                instance,
                0L,
                previousFence,
                previousSessionVersion,
                previousSessionDigest
        )).isTrue();
        fixture.portLeases.revokeActiveBySessionVersion(
                instance.scope(),
                instance.id(),
                previousSessionVersion,
                NOW.plusSeconds(1)
        );

        assertThat(fixture.portLeases.findActiveBySessionVersion(
                instance.scope(),
                instance.id(),
                previousSessionVersion
        )).isEmpty();
        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(context, new SandboxPortLeaseReference(lease.leaseId())))
                .isInstanceOf(SandboxLeaseLostException.class);
    }

    @Test
    void rotatingSandboxRejectsOldSessionLeaseEvenWithTheCurrentRotationFence() {
        SandboxApplicationTestFixtures.GatewayFixture fixture = gatewayFixture();
        SandboxInstance instance = runningInstance();
        fixture.instances.insert(instance);
        SandboxProviderRequestContext initialContext = providerContext(instance);
        SandboxPortLeaseView lease = fixture.portLeaseAuthority().expose(initialContext, target(), policy());
        instance.beginSessionRotation(NOW.plusSeconds(1), instance.fencingToken());
        assertThat(fixture.instances.updateIfVersionMatches(instance, 0L)).isTrue();
        SandboxProviderRequestContext rotatingContext = providerContext(instance);

        assertThatThrownBy(() -> fixture.portLeaseAuthority().resolve(
                rotatingContext,
                new SandboxPortLeaseReference(lease.leaseId())
        )).isInstanceOf(SandboxLeaseLostException.class)
                .hasMessageContaining("rotation");
    }
}
