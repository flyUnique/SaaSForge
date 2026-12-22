package io.saasforge.sandbox.application.reconcile;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProcessView;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxExpiryReconcilerTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void oneUnrecoverableInstanceDoesNotBlockTheRestOfTheBatch() {
        var instances = new InMemoryInstanceRepository(List.of(instance(101L), instance(102L)));
        var gateway = org.mockito.Mockito.mock(SandboxGateway.class);
        org.mockito.Mockito.when(gateway.requestTerminate(org.mockito.ArgumentMatchers.argThat(
                command -> command.sandboxId().equals(101L)))).thenThrow(new IllegalStateException("fixture"));
        var reconciler = new SandboxExpiryReconciler(instances, gateway, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(reconciler.runOnce(10)).isEqualTo(1);
        org.mockito.Mockito.verify(gateway).requestTerminate(org.mockito.ArgumentMatchers.argThat(
                command -> command.sandboxId().equals(102L)));
    }

    @Test
    void requestsTerminateForExpiredLiveSandboxesWithPersistedScope() {
        InMemoryInstanceRepository instances = new InMemoryInstanceRepository(List.of(instance(101L)));
        CapturingGateway gateway = new CapturingGateway();
        SandboxExpiryReconciler reconciler = new SandboxExpiryReconciler(
                instances,
                gateway,
                Clock.fixed(NOW, ZoneOffset.UTC));

        int terminated = reconciler.runOnce(10);

        assertThat(terminated).isEqualTo(1);
        assertThat(gateway.commands).hasSize(1);
        RequestSandboxTerminateCommand command = gateway.commands.getFirst();
        assertThat(command.scope()).isEqualTo(SCOPE);
        assertThat(command.sandboxId()).isEqualTo(101L);
        assertThat(command.reason()).isEqualTo("EXPIRED");
        assertThat(command.idempotencyKey()).isEqualTo("sandbox-expire-101-1");
        assertThat(command.actor().actorType()).isEqualTo("SYSTEM");
        assertThat(command.actor().actorId()).isNull();
        assertThat(command.actor().executionReference()).isEqualTo("sandbox-expiry-reconciler");
    }

    private static SandboxInstance instance(Long id) {
        return SandboxInstance.reconstitute(
                id,
                SCOPE,
                "ORDER",
                "order-" + id,
                "node-java",
                1,
                DIGEST,
                "default-runtime",
                1,
                DIGEST,
                "fake-sandbox",
                "v1",
                DIGEST,
                "{}",
                "application/json",
                "binding-cipher",
                DIGEST,
                NOW.minusSeconds(3600),
                "scope-tag-1",
                "provider-sandbox-" + id,
                DIGEST,
                null,
                null,
                null,
                0L,
                SandboxInstanceStatus.RUNNING,
                1L,
                1L,
                NOW.minusSeconds(1),
                NOW.minusSeconds(3600),
                NOW.minusSeconds(60));
    }

    private static final class InMemoryInstanceRepository implements SandboxInstanceRepository {
        @Override
        public io.saasforge.sandbox.port.SandboxInstanceRepository.SandboxCreationIdentity reserveCreation(io.saasforge.sandbox.port.SandboxInstanceRepository.SandboxCreationIdentity request) {
            throw new AssertionError("Unused test capability: SandboxInstanceRepository.reserveCreation");
        }
        @Override
        public java.util.Map<io.saasforge.sandbox.core.runtime.SandboxInstanceStatus, Long> countPlatformInstances(String providerCode) {
            throw new AssertionError("Unused test capability: SandboxInstanceRepository.countPlatformInstances");
        }





        private final List<SandboxInstance> instances;

        private InMemoryInstanceRepository(List<SandboxInstance> instances) {
            this.instances = instances;
        }

        @Override
        public Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id) {
            return instances.stream()
                    .filter(instance -> instance.scope().equals(scope) && instance.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxInstance> findExpiredLive(Instant now, int limit) {
            return instances.stream()
                    .filter(instance -> instance.expiresAt().isBefore(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPage(
                SandboxRuntimeScope scope,
                SandboxInstanceStatus status,
                String providerCode,
                String ownerType,
                String ownerRef,
                Instant createdBefore,
                Long idBefore,
                int limit
        ) {
            return List.of();
        }

        @Override
        public void insert(SandboxInstance aggregate) {
        }

        @Override
        public boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean updateProviderSessionIfMatches(
                SandboxInstance next,
                long expectedVersionNo,
                long expectedFencingToken,
                long expectedProviderSessionVersion,
                String expectedProviderSessionDigest
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class CapturingGateway implements SandboxGateway {

        private final List<RequestSandboxTerminateCommand> commands = new ArrayList<>();

        @Override
        public SandboxInstanceView create(CreateSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView inspect(InspectSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView renew(RenewSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView pause(PauseSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView resume(ResumeSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxProcessView startProcess(StartSandboxProcessCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationView operate(SandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
            commands.add(command);
            return null;
        }

        @Override
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }
    }
}
