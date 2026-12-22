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
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxOperationReconcilerTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void concurrentResolutionOfOneOperationDoesNotBlockOtherOperations() {
        var operations = new InMemoryOperationRepository(List.of(unknownOperation(301L), unknownOperation(302L)));
        var gateway = org.mockito.Mockito.mock(SandboxGateway.class);
        org.mockito.Mockito.when(gateway.reconcile(org.mockito.ArgumentMatchers.argThat(
                command -> command.operationId().equals(301L)))).thenThrow(new IllegalStateException("fixture"));
        assertThat(new SandboxOperationReconciler(operations, gateway).runOnce(10)).isEqualTo(1);
        org.mockito.Mockito.verify(gateway).reconcile(org.mockito.ArgumentMatchers.argThat(
                command -> command.operationId().equals(302L)));
    }

    @Test
    void reloadsUnknownOperationsAndSubmitsBoundedReconcile() {
        InMemoryOperationRepository operations = new InMemoryOperationRepository(List.of(unknownOperation(301L)));
        CapturingGateway gateway = new CapturingGateway();
        SandboxOperationReconciler reconciler = new SandboxOperationReconciler(operations, gateway);

        int reconciled = reconciler.runOnce(10);

        assertThat(reconciled).isEqualTo(1);
        assertThat(gateway.commands).hasSize(1);
        ReconcileSandboxOperationCommand command = gateway.commands.getFirst();
        assertThat(command.scope()).isEqualTo(SCOPE);
        assertThat(command.operationId()).isEqualTo(301L);
        assertThat(command.actor().actorType()).isEqualTo("SYSTEM");
        assertThat(command.actor().actorId()).isNull();
        assertThat(command.actor().executionReference()).isEqualTo("sandbox-operation-reconciler");
    }

    private static SandboxOperation unknownOperation(Long id) {
        return SandboxOperation.reconstitute(
                id,
                SCOPE,
                101L,
                SandboxOperationType.PROCESS_WAIT,
                DIGEST,
                "idem-" + id,
                SandboxOperationStatus.UNKNOWN,
                new SandboxError(
                        "SANDBOX_ACCEPTANCE_UNKNOWN",
                        SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "acceptance unknown",
                        false),
                7L,
                3L,
                NOW,
                NOW
        );
    }

    private static final class InMemoryOperationRepository implements SandboxOperationRepository {
        @Override
        public java.util.Optional<io.saasforge.sandbox.core.runtime.SandboxOperation> findLatestByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findLatestByType");
        }
        @Override
        public boolean existsUnresolvedByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsUnresolvedByType");
        }
        @Override
        public boolean existsDefinitiveFailureByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsDefinitiveFailureByType");
        }
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxOperation> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findPageBySandboxId");
        }







        private final List<SandboxOperation> operations;

        private InMemoryOperationRepository(List<SandboxOperation> operations) {
            this.operations = operations;
        }

        @Override
        public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
            return operations.stream()
                    .filter(operation -> operation.scope().equals(scope) && operation.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String key) {
            return Optional.empty();
        }

        @Override
        public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
            return Optional.empty();
        }

        @Override
        public List<SandboxOperation> findUnknown(int limit) {
            return operations.stream().limit(limit).toList();
        }

        @Override
        public void insert(SandboxOperation aggregate, String requestJson) {
        }

        @Override
        public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean advanceProviderEffect(
                SandboxRuntimeScope scope,
                Long operationId,
                long expectedEffectVersion,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase expectedPhase,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest,
                Instant now
        ) {
            return false;
        }
    }

    private static final class CapturingGateway implements SandboxGateway {

        private final List<ReconcileSandboxOperationCommand> commands = new ArrayList<>();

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
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            commands.add(command);
            return null;
        }
    }
}
