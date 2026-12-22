package io.saasforge.sandbox.application;

import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

public final class SandboxProviderBindingPreparationService {

    private final SandboxInstanceRepository instances;
    private final SandboxOperationRepository operations;
    private final SandboxProviderRegistry providerRegistry;
    private final SandboxProviderBindingProtector bindingProtector;
    private final Clock clock;

    public SandboxProviderBindingPreparationService(
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingProtector bindingProtector,
            Clock clock
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.providerRegistry = Objects.requireNonNull(providerRegistry, "providerRegistry must not be null");
        this.bindingProtector = Objects.requireNonNull(bindingProtector, "bindingProtector must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public SandboxProtectedProviderBinding prepareOnce(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            long expectedVersionNo
    ) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        SandboxInstance existing = instances.findById(requiredScope, sandboxId)
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
        SandboxOperation operation = operations.findById(requiredScope, operationId)
                .orElseThrow(() -> new SandboxOperationNotFoundException(operationId));
        if (!operation.sandboxId().equals(existing.id()) || operation.operationType() != SandboxOperationType.SANDBOX_CREATE) {
            throw new SandboxProtocolException("binding preparation requires a matching create operation");
        }
        if (existing.hasProtectedProviderBinding()) {
            return protectedBinding(existing);
        }
        SandboxProviderBinding provider = providerRegistry.require(existing.providerCode(), existing.protocolVersion());
        Instant issuedAt = clock.instant();
        SandboxPreparedProviderBinding prepared = provider.provider().prepareCreateBinding(
                new SandboxProviderPreparationContext(
                        requiredScope,
                        existing.id(),
                        operation.id(),
                        existing.providerRouteDigest(),
                        operation.idempotencyKey(),
                        issuedAt,
                        issuedAt.plusSeconds(30),
                        existing.providerRouteSnapshot()
                ),
                new SandboxCreateProviderRequest(
                        existing.id(),
                        existing.templateDigest(),
                        existing.profileDigest(),
                        Duration.between(existing.createdAt(), existing.expiresAt()),
                        SandboxExecutionPolicy.fromSnapshot(existing.providerRouteSnapshot())
                )
        );
        validatePreparedBinding(existing, prepared);
        SandboxProtectedProviderBinding protectedBinding = bindingProtector.protect(
                requiredScope,
                existing.id(),
                existing.providerRouteDigest(),
                prepared
        );
        return persistPreparedBinding(requiredScope, existing.id(), expectedVersionNo, prepared, protectedBinding);
    }

    private SandboxProtectedProviderBinding persistPreparedBinding(
            SandboxRuntimeScope scope,
            Long sandboxId,
            long expectedVersionNo,
            SandboxPreparedProviderBinding prepared,
            SandboxProtectedProviderBinding protectedBinding
    ) {
        SandboxInstance locked = instances.findByIdForUpdate(scope, sandboxId)
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
        if (locked.hasProtectedProviderBinding()) {
            if (!Objects.equals(locked.providerBindingDigest(), protectedBinding.digest())) {
                throw new SandboxLeaseLostException("sandbox provider binding has already been prepared differently");
            }
            return protectedBinding(locked);
        }
        locked.protectProviderBinding(
                prepared.format(),
                protectedBinding.payload(),
                protectedBinding.digest(),
                clock.instant(),
                prepared.providerScopeTag(),
                locked.fencingToken()
        );
        if (locked.status() == SandboxInstanceStatus.REQUESTED) {
            locked.transitionTo(SandboxInstanceStatus.PROVISIONING, clock.instant(), locked.fencingToken());
        }
        if (instances.updateIfVersionMatches(locked, expectedVersionNo)) {
            return protectedBinding;
        }
        SandboxInstance winner = instances.findById(scope, sandboxId)
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
        if (winner.hasProtectedProviderBinding()
                && Objects.equals(winner.providerBindingDigest(), protectedBinding.digest())) {
            return protectedBinding(winner);
        }
        throw new SandboxLeaseLostException("sandbox provider binding preparation lost the persistence race");
    }

    private static void validatePreparedBinding(SandboxInstance instance, SandboxPreparedProviderBinding prepared) {
        if (!instance.providerCode().equals(prepared.providerCode())) {
            throw new SandboxProtocolException("prepared provider binding uses a different provider");
        }
        if (!instance.protocolVersion().equals(prepared.protocolVersion())) {
            throw new SandboxProtocolException("prepared provider binding uses a different protocol");
        }
    }

    private static SandboxProtectedProviderBinding protectedBinding(SandboxInstance instance) {
        return new SandboxProtectedProviderBinding(
                instance.providerBindingPayload().orElseThrow(),
                instance.providerRouteDigest(),
                instance.providerBindingDigest()
        );
    }
}
