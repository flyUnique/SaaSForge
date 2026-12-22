package io.saasforge.sandbox.application.lifecycle;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProcessView;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationRepository;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DefaultSandboxLifecycleFacadeTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final SandboxActorRef ACTOR = SandboxActorRef.sysUser(99L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final InMemoryOperationRepository operations = new InMemoryOperationRepository();
    private final RecordingSandboxGateway gateway = new RecordingSandboxGateway(operations);
    private final SandboxLifecycleFacade facade = new DefaultSandboxLifecycleFacade(
            gateway,
            operations,
            properties(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void timeoutAfterSubmissionReportsUnknownAcceptanceWithoutInvitingReplay() {
        gateway.nextOperationStatus = SandboxOperationStatus.PENDING;
        var ticking = new Clock() {
            private long ticks;
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return NOW.plusSeconds(ticks++); }
        };
        var waiting = new DefaultSandboxLifecycleFacade(gateway, operations, properties(), ticking);
        assertThatThrownBy(() -> waiting.pauseAndWait(new PauseSandboxCommand(SCOPE, ACTOR, 101L, "timeout"),
                Duration.ofMillis(1)))
                .isInstanceOfSatisfying(SandboxException.class, exception -> {
                    assertThat(exception.error().category()).isEqualTo(SandboxErrorCategory.ACCEPTANCE_UNKNOWN);
                    assertThat(exception.error().retryableBeforeAccept()).isFalse();
                });
    }

    @Test
    void pauseAndWaitReturnsLatestInstanceAfterLifecycleOperationSucceeds() {
        SandboxInstanceView view = facade.pauseAndWait(new PauseSandboxCommand(
                SCOPE,
                ACTOR,
                101L,
                "pause-101"), Duration.ofSeconds(5));

        assertThat(view.status()).isEqualTo(SandboxInstanceStatus.PAUSED);
        assertThat(gateway.calls).containsExactly("pause", "inspect");
    }

    @Test
    void terminateAndWaitFailsWhenLifecycleOperationReachesFailureTerminalStatus() {
        gateway.nextOperationStatus = SandboxOperationStatus.FAILED;

        assertThatThrownBy(() -> facade.terminateAndWait(new RequestSandboxTerminateCommand(
                SCOPE,
                ACTOR,
                101L,
                "USER_REQUESTED",
                "terminate-101"), Duration.ofSeconds(5)))
                .isInstanceOf(SandboxException.class)
                .hasMessageContaining("provider failed");
    }

    private static SandboxRuntimeProperties properties() {
        SandboxRuntimeProperties properties = new SandboxRuntimeProperties();
        properties.getExecution().setPollInterval(Duration.ofMillis(1));
        return properties;
    }

    private static final class RecordingSandboxGateway implements SandboxGateway {

        private final InMemoryOperationRepository operations;
        private final List<String> calls = new ArrayList<>();
        private SandboxOperationStatus nextOperationStatus = SandboxOperationStatus.SUCCEEDED;
        private SandboxInstanceStatus currentStatus = SandboxInstanceStatus.RUNNING;

        private RecordingSandboxGateway(InMemoryOperationRepository operations) {
            this.operations = operations;
        }

        @Override
        public SandboxInstanceView pause(PauseSandboxCommand command) {
            calls.add("pause");
            insertLifecycleOperation(command.scope(), command.sandboxId(), SandboxOperationType.SANDBOX_PAUSE,
                    command.idempotencyKey());
            currentStatus = nextOperationStatus == SandboxOperationStatus.SUCCEEDED
                    ? SandboxInstanceStatus.PAUSED
                    : SandboxInstanceStatus.PAUSING;
            return view(command.scope(), command.sandboxId(), SandboxInstanceStatus.PAUSING);
        }

        @Override
        public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
            calls.add("terminate");
            insertLifecycleOperation(command.scope(), command.sandboxId(), SandboxOperationType.SANDBOX_KILL,
                    command.idempotencyKey());
            currentStatus = nextOperationStatus == SandboxOperationStatus.SUCCEEDED
                    ? SandboxInstanceStatus.TERMINATED
                    : SandboxInstanceStatus.TERMINATING;
            return view(command.scope(), command.sandboxId(), SandboxInstanceStatus.TERMINATING);
        }

        @Override
        public SandboxInstanceView inspect(InspectSandboxCommand command) {
            calls.add("inspect");
            return view(command.scope(), command.sandboxId(), currentStatus);
        }

        @Override
        public SandboxInstanceView create(CreateSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView renew(RenewSandboxCommand command) {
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
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }

        private void insertLifecycleOperation(
                SandboxRuntimeScope scope,
                Long sandboxId,
                SandboxOperationType operationType,
                String idempotencyKey
        ) {
            SandboxOperation operation = SandboxOperation.reconstitute(
                    201L,
                    scope,
                    sandboxId,
                    operationType,
                    DIGEST,
                    idempotencyKey,
                    nextOperationStatus,
                    nextOperationStatus == SandboxOperationStatus.FAILED
                            ? new SandboxError(
                            "SANDBOX_PROVIDER_FAILED",
                            SandboxErrorCategory.PERMANENT,
                            "provider failed",
                            false)
                            : null,
                    1L,
                    0L,
                    NOW,
                    NOW);
            operations.insert(operation, "{}");
        }

        private static SandboxInstanceView view(
                SandboxRuntimeScope scope,
                Long sandboxId,
                SandboxInstanceStatus status
        ) {
            return new SandboxInstanceView(
                    sandboxId,
                    scope,
                    status,
                    "TEST",
                    "test-1",
                    "node",
                    1,
                    "profile",
                    1,
                    "fake-sandbox",
                    "v1",
                    Optional.of("scope-tag"),
                    Optional.of(NOW.plusSeconds(3600)),
                    NOW,
                    NOW);
        }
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







        private final Map<Long, SandboxOperation> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(id)).filter(row -> row.scope().equals(scope));
        }

        @Override
        public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
            return Optional.empty();
        }

        @Override
        public List<SandboxOperation> findUnknown(int limit) {
            return List.of();
        }

        @Override
        public Optional<SandboxOperation> findByIdempotencyKey(
                SandboxRuntimeScope scope,
                Long instanceId,
                String idempotencyKey
        ) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(instanceId))
                    .filter(row -> row.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public void insert(SandboxOperation aggregate, String requestJson) {
            rows.put(aggregate.id(), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
            rows.put(next.id(), next);
            return true;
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
            SandboxOperation operation = rows.get(operationId);
            return operation != null
                    && operation.scope().equals(scope)
                    && operation.advanceProviderEffect(
                            expectedEffectVersion,
                            expectedPhase,
                            nextPhase,
                            providerReferenceDigest,
                            now
                    );
        }
    }
}
