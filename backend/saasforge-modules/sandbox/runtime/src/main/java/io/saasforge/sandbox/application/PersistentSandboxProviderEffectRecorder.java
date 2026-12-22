package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;

import java.time.Clock;
import java.util.Objects;

public final class PersistentSandboxProviderEffectRecorder implements SandboxProviderEffectRecorder {

    private final SandboxOperationRepository operations;
    private final SandboxRuntimeScope scope;
    private final Long operationId;
    private final Clock clock;
    private final SandboxNativeDispatchGuard nativeDispatchGuard;
    private final SandboxInlineInputAdmission inlineInputs;

    public PersistentSandboxProviderEffectRecorder(
            SandboxOperationRepository operations,
            SandboxRuntimeScope scope,
            Long operationId,
            Clock clock
    ) {
        this(operations,scope,operationId,clock,null);
    }

    public PersistentSandboxProviderEffectRecorder(
            SandboxOperationRepository operations,
            SandboxRuntimeScope scope,
            Long operationId,
            Clock clock,
            SandboxNativeDispatchGuard nativeDispatchGuard
    ) {
        this(operations, scope, operationId, clock, nativeDispatchGuard, null);
    }

    public PersistentSandboxProviderEffectRecorder(SandboxOperationRepository operations, SandboxRuntimeScope scope,
            Long operationId, Clock clock, SandboxNativeDispatchGuard nativeDispatchGuard, SandboxInlineInputAdmission inlineInputs) {
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        if (operationId == null || operationId <= 0) {
            throw new IllegalArgumentException("operationId must be positive");
        }
        this.operationId = operationId;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.nativeDispatchGuard=nativeDispatchGuard;
        this.inlineInputs = inlineInputs;
    }

    @Override
    public SandboxProviderEffectState current() {
        return operations.findById(scope, operationId)
                .orElseThrow(() -> new IllegalStateException("sandbox operation not found"))
                .providerEffect();
    }

    @Override
    public SandboxProviderEffectState advance(
            long expectedVersion,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest
    ) {
        var operation=operations.findById(scope,operationId).orElseThrow(() -> new IllegalStateException("sandbox operation not found"));
        SandboxNativeDispatchGuard.requireOwned(nativeDispatchGuard,scope,operation,nextPhase);
        if (SandboxInlineInputOrigin.isManaged(operation.origin()) && nextPhase == SandboxProviderEffectPhase.DATA_PLANE_PENDING) {
            if (inlineInputs == null) throw SandboxInlineInputAdmission.denied();
            return inlineInputs.withinDispatch(scope, operation,
                    () -> advance(operation, expectedVersion, nextPhase, providerReferenceDigest));
        }
        return advance(operation, expectedVersion, nextPhase, providerReferenceDigest);
    }

    private SandboxProviderEffectState advance(SandboxOperation operation, long expectedVersion,
            SandboxProviderEffectPhase nextPhase, String providerReferenceDigest) {
        SandboxProviderEffectState current = operation.providerEffect();
        if (current.version() != expectedVersion) {
            throw new SandboxLeaseLostException("stale provider effect version");
        }
        SandboxProviderEffectState next = current.advance(nextPhase, providerReferenceDigest);
        if (!operations.advanceProviderEffect(
                scope,
                operationId,
                expectedVersion,
                current.phase(),
                next.phase(),
                next.providerReferenceDigest(),
                clock.instant()
        )) {
            throw new SandboxLeaseLostException("stale provider effect version");
        }
        return next;
    }
}
