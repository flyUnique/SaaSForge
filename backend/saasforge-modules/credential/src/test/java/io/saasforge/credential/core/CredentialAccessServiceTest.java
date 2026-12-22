package io.saasforge.credential.core;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.credential.testsupport.MemoryCredentialBindingRepository;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialAccessServiceTest {
    private final CredentialScope scope = new CredentialScope(10L, 20L);
    private final URI target = URI.create("https://partner.example/api");
    private final CredentialConsumerRef consumer = new CredentialConsumerRef("TEST_RESOURCE", 42L);
    private final MutableClock clock = new MutableClock();
    private final AtomicLong ids = new AtomicLong(1000);
    private final MemoryCredentialRepository records = new MemoryCredentialRepository();
    private final MemoryCredentialBindingRepository bindings = new MemoryCredentialBindingRepository();
    private final KeyringCredentialCipher cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
    private final CredentialMaterialCodec codec = new CredentialMaterialCodec(new JsonMapper());
    private final CredentialManagementService management = new CredentialManagementService(records, cipher, codec,
            MemoryCredentialRepository.directTransactions(), ids::incrementAndGet, clock, new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clock)));
    // Simulates the owning service's current resource, rather than approving caller-supplied metadata.
    private boolean resourceEnabled = true;
    private URI resourceTarget = target;
    private long resourceVersion;
    private final CredentialConsumerAuthorizationPort provider = new CredentialConsumerAuthorizationPort() {
        @Override public String consumerType() { return "TEST_RESOURCE"; }
        @Override public void authorizeBinding(SecurityContext context, BindCredentialCommand command) {
            check(command.consumer(), command.target());
        }
        @Override public void authorizeUnbinding(SecurityContext context, CredentialBinding binding) {
            check(binding.consumer(), URI.create(binding.targetOrigin()));
        }
        @Override public void authorizeUse(CredentialUseContext context, CredentialBinding binding) {
            check(binding.consumer(), context.target());
            if (context.consumerVersion() != resourceVersion) throw new IllegalStateException("RESOURCE_POLICY_CHANGED");
        }
        private void check(CredentialConsumerRef ref, URI uri) {
            if (!resourceEnabled || !consumer.equals(ref)
                    || !io.saasforge.common.http.HttpsOrigins.canonical(resourceTarget)
                        .equals(io.saasforge.common.http.HttpsOrigins.canonical(uri))) {
                throw new IllegalStateException("RESOURCE_DENIED");
            }
        }
    };
    private final RegisteredCredentialConsumers consumers = new RegisteredCredentialConsumers(List.of(provider));
    private final CredentialBindingService bindingService = new CredentialBindingService(records, bindings, consumers,
            MemoryCredentialRepository.directTransactions(), ids::incrementAndGet, clock);
    private final CredentialAccessService access = new CredentialAccessService(records, bindings, consumers, cipher, codec,
            MemoryCredentialRepository.directTransactions(), ids::incrementAndGet, clock);

    @Test
    void admitsOnlyAnAuthorizedConsumerAndRecordsActualSystemExecutionWithoutAUserId() {
        var binding = createBinding();
        var user = CredentialTestContexts.user(scope);
        var system = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "trace", "job:715");
        String result = access.withMaterial(use(system, target, 90), binding.id(), (material, permit) -> {
            assertThat(permit.expiresAt()).isEqualTo(clock.instant().plusSeconds(60));
            permit.consume();
            return ((CredentialMaterial.ApiKey) material).key();
        });
        assertThat(result).isEqualTo("sentinel-secret");
        assertThat(bindings.logs()).hasSize(2).allSatisfy(log -> {
            assertThat(log.actor().id()).isNull();
            assertThat(log.executionReference()).isEqualTo("job:715");
            assertThat(log.toString()).doesNotContain("sentinel-secret");
        });
    }

    @Test
    void readPermissionDoesNotAuthorizeBindingOrMaterialUse() {
        var binding = createBinding();
        assertThatThrownBy(() -> bindingService.bind(CredentialTestContexts.readOnly(scope), command(binding.credentialId(), consumer, target)))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.readOnly(scope), target, 30), binding.id(),
                (material, permit) -> "unexpected")).hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThat(bindings.logs()).isEmpty();
    }

    @Test
    void refusesInventedConsumersUnregisteredProvidersAndDuplicateProviderTypes() {
        var binding = createBinding();
        assertThatThrownBy(() -> bindingService.bind(CredentialTestContexts.user(scope), command(binding.credentialId(),
                new CredentialConsumerRef("TEST_RESOURCE", 43L), target))).hasMessageContaining("RESOURCE_DENIED");
        assertThatThrownBy(() -> bindingService.bind(CredentialTestContexts.user(scope), command(binding.credentialId(),
                new CredentialConsumerRef("UNKNOWN", 42L), target))).hasMessageContaining("CREDENTIAL_CONSUMER_UNREGISTERED");
        assertThatThrownBy(() -> new RegisteredCredentialConsumers(List.of(provider, provider)))
                .hasMessageContaining("CREDENTIAL_CONSUMER_DUPLICATE");
    }

    @Test
    void refusesCrossScopeWrongTargetAndChangedResourceBeforeReturningMaterial() {
        var binding = createBinding();
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.user(new CredentialScope(11L, 20L)), target, 30),
                binding.id(), (m, p) -> "unexpected")).hasMessageContaining("CREDENTIAL_BINDING_NOT_FOUND");
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.user(scope), URI.create("https://evil.example"), 30),
                binding.id(), (m, p) -> "unexpected")).hasMessageContaining("CREDENTIAL_BINDING_MISMATCH");
        resourceTarget = URI.create("https://changed.example");
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(),
                (m, p) -> "unexpected")).hasMessageContaining("RESOURCE_DENIED");
    }

    @Test
    void permitCannotBeReusedOrExtendedPastOriginalDeadline() {
        var binding = createBinding();
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 10), binding.id(), (material, permit) -> {
            assertThat(permit.expiresAt()).isEqualTo(clock.instant().plusSeconds(10));
            permit.consume();
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_CONSUMED");
            return null;
        });
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 5), binding.id(), (material, permit) -> {
            clock.advance(5);
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
            return null;
        });
        assertThat(bindings.logs().stream().filter(l -> l.phase().equals("DISPATCH_ADMITTED"))).hasSize(1);
    }

    @Test
    void rotationAfterPreparationInvalidatesTheOldMaterialAtDispatch() {
        var binding = createBinding();
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            management.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(scope, binding.credentialId(), 0,
                    new CredentialMaterial.ApiKey("new-secret"), null));
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_STALE");
            return null;
        });
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            assertThat(((CredentialMaterial.ApiKey) material).key()).isEqualTo("new-secret");
            permit.consume();
            return null;
        });
    }

    @Test
    void revocationUnbindingAndResourceDisableAreRecheckedImmediatelyBeforeDispatch() {
        var binding = createBinding();
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            resourceEnabled = false;
            assertThatThrownBy(permit::consume).hasMessageContaining("RESOURCE_DENIED");
            return null;
        });
        resourceEnabled = true;
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            bindingService.unbind(CredentialTestContexts.user(scope), scope, binding.id(), 0);
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_BINDING_INACTIVE");
            return null;
        });
        var rebound = bindingService.bind(CredentialTestContexts.user(scope), command(binding.credentialId(), consumer, target));
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), rebound.id(), (material, permit) -> {
            management.changeStatus(CredentialTestContexts.user(scope), scope, binding.credentialId(), 0, CredentialStatus.REVOKED);
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_INACTIVE");
            return null;
        });
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), rebound.id(),
                (m, p) -> null)).hasMessageContaining("CREDENTIAL_INACTIVE");
        assertThat(bindings.logs().getLast().phase()).isEqualTo("DENIED");
    }

    @Test
    void disablingAndReactivatingDoesNotReviveAnAlreadyPreparedPermit() {
        var binding = createBinding();
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            management.changeStatus(CredentialTestContexts.user(scope), scope, binding.credentialId(), 0, CredentialStatus.DISABLED);
            management.changeStatus(CredentialTestContexts.user(scope), scope, binding.credentialId(), 1, CredentialStatus.ACTIVE);
            assertThatThrownBy(permit::consume).hasMessageContaining("CREDENTIAL_PERMIT_STALE");
            return null;
        });
    }

    @Test
    void aSameOriginConsumerPolicyChangeInvalidatesThePreparedPermit() {
        var binding = createBinding();
        access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (material, permit) -> {
            resourceVersion++;
            assertThatThrownBy(permit::consume).hasMessageContaining("RESOURCE_POLICY_CHANGED");
            return null;
        });
    }

    @Test
    void preparationCanOwnAnExplicitLeaseUntilTheHttpDispatchBoundary() {
        var binding = createBinding();
        var lease = access.openMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id());
        assertThat(lease.material()).isEqualTo(new CredentialMaterial.ApiKey("sentinel-secret"));
        assertThat(lease.binding().id()).isEqualTo(binding.id());
        assertThat(lease.toString()).doesNotContain("sentinel-secret");
        management.changeStatus(CredentialTestContexts.user(scope), scope, binding.credentialId(), 0, CredentialStatus.REVOKED);
        assertThatThrownBy(() -> lease.permit().consume()).hasMessageContaining("CREDENTIAL_INACTIVE");
        lease.close();
        assertThatThrownBy(lease::material).hasMessageContaining("CREDENTIAL_LEASE_CLOSED");
        assertThatThrownBy(() -> lease.permit().consume()).hasMessageContaining("CREDENTIAL_PERMIT_CLOSED");
    }

    @Test
    void permitIsClosedEvenWhenConsumerThrows() {
        var binding = createBinding();
        var captured = new java.util.concurrent.atomic.AtomicReference<io.saasforge.credential.core.service.CredentialUsePermit>();
        assertThatThrownBy(() -> access.withMaterial(use(CredentialTestContexts.user(scope), target, 30), binding.id(), (m, p) -> {
            captured.set(p);
            throw new IllegalStateException("consumer failure");
        })).hasMessage("consumer failure");
        assertThatThrownBy(() -> captured.get().consume()).hasMessageContaining("CREDENTIAL_PERMIT_CLOSED");
    }


    @Test
    void capabilitySpecificLockWaitCannotBypassTheOriginalDispatchDeadline() {
        var binding=createBinding();
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        try(var lease=access.openMaterial(use(CredentialTestContexts.user(scope),target,30),binding.id(),(root,current)-> {
            if(calls.incrementAndGet()==2) clock.advance(31);
        })) {
            assertThatThrownBy(()->lease.permit().consume()).hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
        }
        assertThat(bindings.logs().getLast().phase()).isEqualTo("DENIED");
    }

    private CredentialBinding createBinding() {
        var record = management.create(CredentialTestContexts.user(scope), new CreateCredentialCommand(scope, "partner", "Partner",
                new CredentialMaterial.ApiKey("sentinel-secret"), null));
        return bindingService.bind(CredentialTestContexts.user(scope), command(record.id(), consumer, target));
    }

    private BindCredentialCommand command(Long credentialId, CredentialConsumerRef ref, URI uri) {
        return new BindCredentialCommand(scope, credentialId, ref, "AUTHENTICATION", uri,
                CredentialAuthenticationScheme.API_KEY, null, Set.of(), null);
    }

    private CredentialUseContext use(SecurityContext context, URI uri, int seconds) {
        return new CredentialUseContext(context, consumer, "AUTHENTICATION", uri, clock.instant().plusSeconds(seconds),
                context.executionReference() == null ? "request:17" : context.executionReference(), 0L);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-11-06T00:00:00Z");
        void advance(long seconds) { now = now.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
