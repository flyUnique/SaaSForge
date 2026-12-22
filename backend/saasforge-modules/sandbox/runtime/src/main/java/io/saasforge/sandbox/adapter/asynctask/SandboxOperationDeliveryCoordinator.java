package io.saasforge.sandbox.adapter.asynctask;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;

public class SandboxOperationDeliveryCoordinator {

    private final SandboxOperationRepository operations;
    private final SandboxInstanceRepository instances;
    private final Clock clock;

    public SandboxOperationDeliveryCoordinator(
            SandboxOperationRepository operations,
            SandboxInstanceRepository instances,
            Clock clock
    ) {
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public SandboxOperationDeliveryStart begin(SandboxRuntimeScope scope, Long operationId) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        SandboxOperation operation = operations.findByIdForUpdate(requiredScope, operationId)
                .orElseThrow(() -> new SandboxOperationNotFoundException(operationId));
        if (operation.status() == SandboxOperationStatus.PENDING) {
            markOperationInFlight(operation);
        } else if (operation.status() == SandboxOperationStatus.ACCEPTED
                || operation.status() == SandboxOperationStatus.UNKNOWN || isTerminalExceptUnknown(operation.status())) {
            return new SandboxOperationDeliveryStart.AlreadyResolved(operation);
        }

        SandboxInstance instance = instances.findById(requiredScope, operation.sandboxId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(operation.sandboxId()));
        if (operation.operationType() == SandboxOperationType.SANDBOX_CREATE && !instance.hasProtectedProviderBinding()) {
            return new SandboxOperationDeliveryStart.BindingRequired(
                    requiredScope,
                    instance.id(),
                    operation.id(),
                    instance.versionNo(),
                    DeliveryEvidence.of(instance, operation)
            );
        }
        requirePreparedProviderBinding(instance);
        return new SandboxOperationDeliveryStart.Dispatch(instance, operation);
    }

    @Transactional
    public void markDeliveryUnknown(SandboxRuntimeScope scope, Long operationId, DeliveryEvidence evidence) {
        // Match acceptance's lock order. An old worker must not overwrite a new instance or delivery generation.
        SandboxInstance instance = instances.findByIdForUpdate(scope, evidence.sandboxId()).orElse(null);
        if (instance == null || instance.fencingToken() != evidence.instanceFence()) {
            return;
        }
        SandboxOperation operation = operations.findByIdForUpdate(scope, operationId).orElse(null);
        if (operation == null || !operation.sandboxId().equals(evidence.sandboxId())
                || operation.status() != SandboxOperationStatus.IN_FLIGHT
                || operation.versionNo() != evidence.operationVersion()
                || operation.fencingToken() != evidence.operationFence()) {
            return;
        }
        long expectedVersion = operation.versionNo();
        operation.markUnknown(clock.instant(), operation.fencingToken(), new SandboxError(
                "SANDBOX_OPERATION_DELIVERY_UNKNOWN", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "provider delivery or local acceptance did not complete; reconciliation is required", false));
        if (!operations.updateIfVersionMatches(operation, expectedVersion)) {
            throw new SandboxLeaseLostException("sandbox delivery failure lost the persistence race");
        }
    }

    public record DeliveryEvidence(Long sandboxId, long operationVersion, long operationFence, long instanceFence) {
        static DeliveryEvidence of(SandboxInstance instance, SandboxOperation operation) {
            return new DeliveryEvidence(instance.id(), operation.versionNo(), operation.fencingToken(), instance.fencingToken());
        }
    }

    private void markOperationInFlight(SandboxOperation operation) {
        long expectedVersionNo = operation.versionNo();
        operation.markInFlight(clock.instant(), operation.fencingToken());
        if (!operations.updateIfVersionMatches(operation, expectedVersionNo)) {
            throw new SandboxLeaseLostException("sandbox operation delivery lost the persistence race");
        }
    }

    private static void requirePreparedProviderBinding(SandboxInstance instance) {
        if (!instance.hasProtectedProviderBinding()) {
            throw new SandboxProtocolException("sandbox provider binding is not prepared");
        }
    }

    private static boolean isTerminalExceptUnknown(SandboxOperationStatus status) {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED;
    }

    public sealed interface SandboxOperationDeliveryStart {

        record Dispatch(
                SandboxInstance instance,
                SandboxOperation operation
        ) implements SandboxOperationDeliveryStart {
        }

        record BindingRequired(
                SandboxRuntimeScope scope,
                Long sandboxId,
                Long operationId,
                long expectedVersionNo,
                DeliveryEvidence evidence
        ) implements SandboxOperationDeliveryStart {
        }

        record AlreadyResolved(SandboxOperation operation) implements SandboxOperationDeliveryStart {
        }
    }
}
